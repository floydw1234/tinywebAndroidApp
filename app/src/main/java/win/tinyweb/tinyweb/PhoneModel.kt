package win.tinyweb.tinyweb

import android.app.Application
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.BoxBase
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSnapshot

/**
 * The phone: the top of the model tree, and the only thing that knows
 * there is more than one family (mirrors iOS `PhoneModel`).
 *
 *     PhoneModel      families on this phone, push, location
 *       AppViewModel    one family: identity, keys, its box, its house,
 *                       its calls
 *         AppViewModel    one of its neighborhoods: the same identity,
 *                         the neighborhood's own rooms
 *
 * Each family has its own [AppViewModel], made once and kept while the
 * family is on this phone. Switching changes which one is on screen; it
 * never empties or refills one, so a late answer can only land in the
 * family that asked for it.
 *
 * There is one per process, shared by every activity ([PhoneViewModel]):
 * this is the only in-memory copy of the family list and, with
 * [LocationPublisher]'s stamps merged in, the one that is saved.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneModel(
    val app: Application,
    private val store: FamilyStorage = FamilyStore(app),
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    /** Work that outlives any one family: goodbyes said as a family leaves. */
    val scope = CoroutineScope(SupervisorJob() + main)

    private val lock = Any()
    private val models = LinkedHashMap<String, AppViewModel>()
    private var activeId: String? = null

    /** Every family on this phone, in the order they were added. */
    @Volatile var families: List<Family> = emptyList()
        private set
    /** True while the saved families cannot be read: nothing may be sent or saved. */
    @Volatile var storeIsFatal = false
        private set

    private val _current = MutableStateFlow(AppViewModel(this, null))
    /** The family on screen; with no family on this phone, the start gate. */
    val current: StateFlow<AppViewModel> = _current.asStateFlow()

    private val _tellsParentsReadChats = MutableStateFlow(false)
    /**
     * Someone just joined as a fledgling where parents read a kid's chats,
     * and has not yet pressed OK on being told. The phone's, not the
     * family's: joining changes which family is on screen.
     */
    val tellsParentsReadChats: StateFlow<Boolean> = _tellsParentsReadChats.asStateFlow()
    fun tellParentsReadChats() { _tellsParentsReadChats.value = true }
    fun toldParentsReadChats() { _tellsParentsReadChats.value = false }

    fun newModelScope(): CoroutineScope =
        CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + main)

    fun family(id: String): Family? = families.firstOrNull { it.id == id }

    // ---- The saved families ----

    private fun open() {
        try {
            val saved = store.loadAll()
            val active = saved.getOrNull(store.activeIndex().coerceIn(0, maxOf(0, saved.lastIndex)))
            synchronized(lock) { families = saved; activeId = active?.id; storeIsFatal = false }
        } catch (e: FamilyStoreOpenException) {
            storeBecameFatal(e)
            return
        }
        show(activeId)
        applyLocationSharing()
        if (families.any { it.identity.enrolled }) PushRegistrar.registerCurrentToken(app)
    }

    /** Back on screen: asks the box again what this person may do. */
    fun refreshPermissions() { if (!storeIsFatal) _current.value.refreshPermissions() }

    /** Re-opens the store after a fatal open failure; failure stays blocked. */
    fun retryStoreOpen() = open()

    /**
     * The saved families could not be read: every family stops, whichever
     * one met the failure, location stops, and the screen blocks. Nothing
     * is sent or saved on an assumed identity.
     */
    fun storeBecameFatal(e: FamilyStoreOpenException) {
        Log.e("TinyWeb", "family store could not be opened; blocking: ${e.cause?.message ?: e.message}", e)
        // The blocked screen goes up in the same step that marks the store
        // unreadable: a second caller that finds it marked (a save on
        // another thread, say) returns only once the screen is blocked.
        val blocked = AppViewModel(this, null)
        blocked.blockOnUnreadableStore()
        val (stopping, before) = synchronized(lock) {
            if (storeIsFatal) null else {
                storeIsFatal = true
                families = emptyList(); activeId = null
                val before = _current.value
                _current.value = blocked
                models.values.toList().also { models.clear() } to before
            }
        } ?: run { blocked.retire(); return }
        stopping.forEach { it.retire() }
        unregisterWhileListener()
        try { app.stopService(Intent(app, LocationService::class.java)) } catch (err: Exception) { }
        if (before !in stopping) before.retire()
    }

    /**
     * Changes one family's record. One that has left the phone stays gone.
     * The change is made on a copy and kept only if it can be saved: one
     * that can't is refused, the record stays as it was in memory and on
     * disk, the person is told, and every later change still saves.
     */
    fun updateFamily(id: String, transform: (Family) -> Family) {
        val refusal = synchronized(lock) {
            val at = families.indexOfFirst { it.id == id }
            if (at < 0) return
            val changed = transform(families[at].deepCopy())
            familyEncodeRefusal(listOf(changed)) ?: run {
                families = families.toMutableList().also { it[at] = changed }
                null
            }
        }
        if (refusal != null) {
            Log.w("FamilyStore", "change refused; a family record field cannot be stored: ${refusal.message}")
            _current.value.showError(STORE_CHANGE_REFUSED_MESSAGE)
            return
        }
        familiesChanged()
        persist()
    }

    /** A system-verified pin rotation for [familyId]: update that one record. */
    fun persistVerifiedPin(familyId: String, newPin: String) {
        if (family(familyId)?.tlsCertSha256 == newPin) return
        updateFamily(familyId) { it.copy(tlsCertSha256 = newPin) }
    }

    /** The box at [from] is at [to] now and proved it there: every family on it, with its neighborhoods, goes along. */
    fun boxMoved(from: String, to: String, pin: String) {
        for (family in families.filter { BoxBase.box(it.identity.nodeBaseUrl).equals(from, ignoreCase = true) }) {
            Log.i("TinyWeb", "the family's box has a new address")
            family.neighborhoods.forEach {
                FamilyStateManifest.moveNeighborhoodDurableState(app, family.id, it.hoodBaseUrl, to + BoxBase.dataset(it.hoodBaseUrl))
            }
            updateFamily(family.id) { it.movedTo(to, pin) }
        }
        BoxMemory.keepOnly(app, families)
    }

    fun persist() {
        // Never write over a store that could not be opened: saving the
        // in-memory families would silently replace the unreadable record.
        if (storeIsFatal) return
        // The location service/publisher may have advanced a family's stamp
        // on disk; never clobber a newer stamp with the in-memory copy.
        val stored = try { store.loadAll() } catch (e: FamilyStoreOpenException) { storeBecameFatal(e); return } catch (e: FamilyCodecException) {
            // A queued-write failure at the barrier: abort the save, never overwrite.
            Log.w("FamilyStore", "save aborted; saved families could not be read: ${e.message}")
            return
        }
        val refusal = synchronized(lock) {
            families = families.map { f -> stored.firstOrNull { it.id == f.id }?.let { f.withNewerLocationState(it) } ?: f }
            // A record that can't be stored doesn't stop the others: its
            // last saved version is written in its place (none, if it was
            // never saved); this session keeps the one in memory.
            var first: FamilyCodecException? = null
            val savable = families.mapNotNull { f ->
                val bad = familyEncodeRefusal(listOf(f)) ?: return@mapNotNull f
                if (first == null) first = bad
                stored.firstOrNull { it.id == f.id }
            }
            try {
                store.enqueueSave(savable, maxOf(0, savable.indexOfFirst { it.id == activeId }))
                first
            } catch (e: FamilyCodecException) { e }
        }
        familiesChanged()
        if (refusal != null) {
            // Log the field detail, show plain words, never crash the caller.
            Log.w("FamilyStore", "save refused; a family record field cannot be stored: ${refusal.message}")
            _current.value.showError(STORE_UNSAVEABLE_MESSAGE)
        }
    }

    private fun familiesChanged() {
        val all = synchronized(lock) { models.values.toList() }
        all.forEach { it.familiesChanged() }
    }

    // ---- Dots: what is new, while the app is in front ----

    private val dotsWatch = DotsWatch(PrefsDotsMarks(app.getSharedPreferences(FamilyStateManifest.DOTS_PREFS, android.content.Context.MODE_PRIVATE)))
    private val checkGate = SingleFlight()
    private var dotsTicker: Job? = null
    private val _familiesWithNew = MutableStateFlow<Set<String>>(emptySet())
    /** Families (other than the one on screen) with something new this person has not opened yet. */
    val familiesWithNew: StateFlow<Set<String>> = _familiesWithNew.asStateFlow()

    /**
     * The app came to the front: reload the open family's dots now, then
     * check every family on a short, light timer until it goes to the back.
     * Nothing runs in the background.
     */
    fun appInFront() {
        _current.value.refreshDots("the app came to the front")
        dotsTicker?.cancel()
        dotsTicker = scope.launch {
            while (true) {
                checkForNew()
                kotlinx.coroutines.delay(DOTS_CHECK_EVERY_MS)
            }
        }
    }

    /** The app went to the back: the light check stops. */
    fun appInBack() { dotsTicker?.cancel(); dotsTicker = null }

    /** A notice push arrived (pushes can be late, missing or held for a digest; this is one more nudge). */
    fun pushArrived() {
        scope.launch {
            _current.value.refreshDots("a push arrived")
            checkForNew()
        }
    }

    /**
     * One small request per family: its notices for this person after the
     * phone's mark. New ones for the family on screen reload its dots; for
     * another family they light its dot in the family list. One check at a
     * time (one more queued), off the main thread.
     */
    fun checkForNew() {
        if (storeIsFatal || !checkGate.tryStart()) return
        scope.launch {
            try {
                do {
                    val onScreen = _current.value.familyId
                    // Models are made here, on the main thread; only the asking goes to IO.
                    val targets = families.filter { it.identity.enrolled }.map { fam ->
                        fam to synchronized(lock) { models.getOrPut(fam.id) { AppViewModel(this@PhoneModel, fam.id) } }
                    }
                    val outcomes = withContext(Dispatchers.IO) {
                        targets.mapNotNull { (fam, model) ->
                            val answer = try { model.askWhatIsNew(dotsWatch.after(fam.id)) } catch (e: Exception) {
                                Log.w("TinyWeb", "dots: could not ask a family box what is new: ${e.message}"); null
                            } ?: return@mapNotNull null
                            fam.id to dotsWatch.answered(fam.id, answer.notices.size, answer.latest, onScreen = fam.id == onScreen)
                        }
                    }
                    val onScreenModel = _current.value.takeIf { it.familyId == onScreen }
                    if (outcomes.any { it.first == onScreen && it.second == DotsWatch.Outcome.RELOAD_ON_SCREEN }) {
                        onScreenModel?.refreshDots("something new arrived")
                    } else {
                        onScreenModel?.checkPhotosQuietly()
                    }
                    publishFamiliesWithNew()
                } while (checkGate.runAgain())
            } finally {
                checkGate.finish()
            }
        }
    }

    private fun publishFamiliesWithNew() {
        val onScreen = _current.value.familyId
        onScreen?.let { dotsWatch.opened(it) }
        _familiesWithNew.value = dotsWatch.withNew(families.map { it.id }) - setOfNotNull(onScreen)
    }

    // ---- Which family is on screen ----

    /** Puts [id]'s own model on screen, making it on first use; with no family, the start gate. */
    private fun show(id: String?, notice: String? = null) {
        val before = _current.value
        val next = if (id == null) AppViewModel(this, null)
            else synchronized(lock) { models.getOrPut(id) { AppViewModel(this, id) } }
        _current.value = next
        // The start gate belongs to no family and is not kept.
        if (before.familyId == null) before.retire()
        if (notice != null) next.showNotice(notice)
        next.enterScreen()
        publishFamiliesWithNew()
    }

    /** Puts another family on screen. The one leaving ends its live call and lobby and keeps its data. */
    fun switchFamily(id: String) {
        if (id == activeId || family(id) == null) return
        // Leaving a group call is the group-call controller's one act:
        // it posts the left/ended note to the old family's box, then
        // tears down locally. It must start before the screen leaves,
        // because leaving the screen only tears down locally and the
        // box would never be told. A 1:1 call needs no such step here:
        // leaving the screen already ends it through its own machine,
        // which signals the box on this phone's scope.
        val leaving = _current.value
        if (leaving.state.value.inGroupCall) leaving.groupCalls.leaveGroupCall()
        leaving.leaveScreen()
        synchronized(lock) { activeId = id }
        persist()
        show(id)
    }

    /** A family this phone just founded, joined or recovered: save it and put it on screen. */
    suspend fun addFamily(fam: Family, notice: String? = null) = withContext(main) {
        _current.value.leaveScreen()
        val replaced = synchronized(lock) {
            // Recovering someone already here replaces their record, but on
            // the same box they are still in the same neighborhoods.
            val known = families.firstOrNull { it.id == fam.id && FamilyBoxScope.isSameBox(it, fam) }?.neighborhoods.orEmpty()
            families = families.filterNot { it.id == fam.id } +
                if (fam.neighborhoods.isEmpty()) fam.copy(neighborhoods = known) else fam
            activeId = fam.id
            models.remove(fam.id)
        }
        replaced?.retire()
        familiesChanged()
        persist()
        applyLocationSharing()
        if (fam.identity.enrolled) PushRegistrar.registerCurrentToken(app)
        show(fam.id, notice)
    }

    /**
     * Forgets one family on this phone: its record (keys and TLS pin
     * included), its model and everything else it stored. The box's side
     * of the enrollment is untouched. Forgetting one that is not on screen
     * changes nothing on the one that is.
     */
    fun forgetFamily(id: String) {
        val removed = family(id) ?: return
        PushRegistrar.unregister(app, listOf(removed))
        remove(id)
        FamilyStateManifest.eraseFamilyDurableState(app, id)
        FamilyStateManifest.deleteChatMediaFiles(app.cacheDir, id)
        BoxMemory.keepOnly(app, families)
    }

    /** "Start over" on a join nobody has approved yet: only that family goes. */
    fun abandonPendingFamily(pending: AppViewModel) {
        val record = pending.familyId?.let { family(it) } ?: return
        if (!record.identity.enrolled) remove(record.id)
    }

    private fun remove(id: String) {
        val wasOnScreen = id == activeId
        // Its goodbyes (hanging up, leaving the lobby) need its record.
        synchronized(lock) { models.remove(id) }?.retire()
        synchronized(lock) {
            val at = families.indexOfFirst { it.id == id }
            families = families.filterNot { it.id == id }
            if (wasOnScreen) activeId = (families.drop(at) + families).let { left ->
                left.firstOrNull { it.identity.enrolled } ?: left.firstOrNull()
            }?.id
        }
        familiesChanged()
        persist()
        applyLocationSharing()
        if (wasOnScreen) show(activeId)
    }

    /** Erases every family on this phone, readable or not. */
    fun resetAll() {
        PushRegistrar.unregister(app, families)
        ActiveCallRegistry.clear()
        val leaving = synchronized(lock) {
            models.values.toList().also { models.clear() }
        }
        leaving.forEach { it.retire() }
        synchronized(lock) { families = emptyList(); activeId = null; storeIsFatal = false }
        FamilyStateManifest.clearAllDurableState(app)
        FamilyStateManifest.clearAllTempFiles(app)
        store.clear()
        unregisterWhileListener()
        try { app.stopService(Intent(app, LocationService::class.java)) } catch (e: Exception) { }
        show(null)
    }

    // ---- Calls: any family can ring, one call at a time ----

    private val _callModel = MutableStateFlow<AppViewModel?>(null)
    /**
     * A family that is NOT on screen but has a live call. The call screen
     * shows this one's call; null when the call, if any, is the on-screen
     * family's own.
     */
    val callModel: StateFlow<AppViewModel?> = _callModel.asStateFlow()

    /** The call being shown, whichever family it belongs to. */
    val shownCall: Flow<CallSnapshot> = combine(_current, _callModel) { onScreen, calling -> calling ?: onScreen }
        .flatMapLatest { it.state }.map { it.call }

    /** True while a family other than [asking] is in a call. */
    fun hasCall(outside: AppViewModel): Boolean = everyModel().any { it !== outside && it.isInAnyCall }

    /** A call takes the microphone, so this phone leaves whichever family's lobby it is in. */
    suspend fun leaveLobbies(callLabel: String) = everyModel().forEach { it.lobby.leaveLobbyForCall(callLabel) }

    private fun everyModel(): List<AppViewModel> = synchronized(lock) { models.values.toList() }

    /**
     * A family's call began, moved on, or ended. One that is not on screen
     * listens to its box only while its call lasts.
     */
    internal fun callChanged(family: AppViewModel) {
        val inCall = family.state.value.call.phase != CallPhase.IDLE
        if (inCall && family !== _current.value) {
            if (_callModel.value === family) return
            _callModel.value = family
            family.calls.startCallPolling()
        } else if (!inCall && _callModel.value === family) {
            _callModel.value = null
            if (family !== _current.value) family.calls.stopCallPolling()
        }
    }

    /**
     * Opens the incoming call a wake notification was tapped for, in the
     * family it rang for: [familyId], on screen or not. The returned job
     * ends once the family's box has said whether the call still waits;
     * null when there was nothing to ask.
     */
    fun handleCallWake(callIdHex: String?, familyId: String?): Job? {
        if (callIdHex.isNullOrBlank()) return null
        val ringing = when {
            familyId == null || familyId == activeId -> _current.value
            family(familyId) == null -> {
                Log.i(PUSH_LOG_TAG, "push: the family this call was for is no longer on this phone")
                CallWakeNotifier.cancel(app, callIdHex); ActiveCallRegistry.clear(callIdHex)
                return null
            }
            else -> synchronized(lock) { models.getOrPut(familyId) { AppViewModel(this, familyId) } }
        }
        return ringing.calls.handleCallWake(callIdHex)
    }

    private var screensShown = 0

    /** True while one of the app's screens can be seen: not in the back, not behind the lock screen. */
    val isOnScreen: Boolean get() = screensShown > 0

    fun screenShown() { screensShown++ }

    fun screenHidden() { screensShown-- }

    /** The last activity is gone: everything stops, as it did with the screen's own model. */
    private fun shutDown() {
        val all = synchronized(lock) { models.values.toList() }
        all.forEach { it.retire() }
        _current.value.retire()
        unregisterWhileListener()
        scope.cancel()
    }

    // ---- Location: one GPS, each family its own choice ----

    private var whileListening = false
    private val whileListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            scope.launch {
                val published = withContext(Dispatchers.IO) {
                    LocationPublisher(app).onFix(
                        location.latitude, location.longitude,
                        if (location.hasAccuracy()) location.accuracy.toDouble() else 0.0,
                        setOf(LocationModes.WHILE_USING),
                    )
                }
                if (published.isEmpty()) return@launch
                synchronized(lock) {
                    families = families.map { f -> published.firstOrNull { it.id == f.id }?.let { f.withNewerLocationState(it) } ?: f }
                }
                familiesChanged()
                published.forEach { p -> synchronized(lock) { models[p.id] }?.location?.loadLocationsInternal() }
            }
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun hasFineLocation(): Boolean = ContextCompat.checkSelfPermission(
        app, android.Manifest.permission.ACCESS_FINE_LOCATION,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(): Boolean =
        Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(
            app, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Runs the GPS while any family is shared with, on screen or not:
     * "While using" here, "Always" in the foreground service. Which
     * family gets a fix is decided per family by [LocationPublisher].
     */
    fun applyLocationSharing() {
        if (storeIsFatal) return
        val whileUsing = families.any { it.identity.enrolled && it.locationMode == LocationModes.WHILE_USING }
        if (whileUsing && hasFineLocation()) registerWhileListener() else unregisterWhileListener()
        try { LocationService.sync(app) } catch (e: Exception) { }
    }

    @Suppress("MissingPermission") // Guarded by hasFineLocation() at the call site.
    private fun registerWhileListener() {
        if (whileListening) return
        val lm = app.getSystemService(LocationManager::class.java)
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, LocationService.MIN_TIME_MS, LocationService.MIN_DISTANCE_M, whileListener, Looper.getMainLooper())
                    whileListening = true
                }
            } catch (e: Exception) { }
        }
    }

    private fun unregisterWhileListener() {
        try { app.getSystemService(LocationManager::class.java)?.removeUpdates(whileListener) } catch (e: Exception) { }
        whileListening = false
    }

    @Suppress("MissingPermission")
    fun requestImmediateFix() {
        try {
            val lm = app.getSystemService(LocationManager::class.java)
            val last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null) whileListener.onLocationChanged(last)
        } catch (e: Exception) { }
    }

    // Last: opening starts things that everything above must exist for.
    init {
        // Decrypted videos and voice notes from an earlier run: whatever is
        // opened again is fetched and decrypted again.
        try { FamilyStateManifest.clearAllTempFiles(app) } catch (e: Exception) { Log.w("TinyWeb", "temporary files not cleared: ${e.message}") }
        open()
    }

    companion object {
        /** How often the light check runs while the app is in front. */
        const val DOTS_CHECK_EVERY_MS: Long = 20_000L

        private var shared: PhoneModel? = null

        /** The running app's phone, if the app is running (a push may arrive without one). */
        @Synchronized
        fun runningOrNull(): PhoneModel? = shared
        private var holders = 0

        @Synchronized
        fun acquire(app: Application): PhoneModel {
            holders++
            return shared ?: PhoneModel(app).also { shared = it }
        }

        @Synchronized
        fun release() {
            holders--
            if (holders == 0) { shared?.shutDown(); shared = null }
        }
    }
}

/**
 * An activity's hold on the one [PhoneModel]. The app screen and the
 * lock-screen call both use it, so neither has its own copy of the
 * families to poll with, ring with or save over the other's.
 */
class PhoneViewModel(app: Application) : AndroidViewModel(app) {
    val phone: PhoneModel = PhoneModel.acquire(app)
    override fun onCleared() = PhoneModel.release()
}
