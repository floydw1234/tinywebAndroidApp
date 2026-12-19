package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.NodeUser

/** The film shelf, and watching together on the living-room TV. */
class WatchController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    fun loadWatch() {
        if (state.isClanSpace()) return
        val id = host.identity() ?: return; if (!id.enrolled) return
        host.scope.launch {
            try {
                val c = host.client()
                val items = withContext(Dispatchers.IO) { c.watchItems(id) }
                val progress = withContext(Dispatchers.IO) { c.watchProgress(id) }
                host.update {
                    it.copy(
                        watchItems = items,
                        watchProgress = progress.associateBy { p -> p.itemIdHex.lowercase() },
                        watchWarning = null,
                    )
                }
                // Runtimes may have just become known: re-arm standing-by auto-off.
                state.tvState?.let { reconcileTvAutoOff(it) }
                // Fetch posters lazily into the in-memory cache.
                for (item in items) {
                    val posterHex = item.posterBlobHex.lowercase()
                    if (posterHex.isEmpty() || state.posters.containsKey(posterHex)) continue
                    try {
                        val bytes = withContext(Dispatchers.IO) { c.getBlob(id, posterHex) }
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                        host.update { it.copy(posters = it.posters + (posterHex to bmp)) }
                    } catch (e: Exception) { /* poster is decorative; the title tile covers it */ }
                }
            } catch (e: Exception) {
                // Library-load failures may warn (progress-save failures stay quiet).
                android.util.Log.e("TinyWebWatch", "watch: library load failed: ${HumanError.detail(e)}", e); host.update { it.copy(watchWarning = HumanError.forThrowable(e)) }
            }
        }
    }

    /**
     * THE one progress-save path (type 167): every 15 s while playing,
     * on pause, and on stop/close. Mirrors iOS saveWatchProgress: sign
     * with the shared monotonic stamper, mirror the row locally at
     * once, and submit through POST /content/submit. A failure is
     * never silent: it is logged and shown on the shelf (watchWarning),
     * and the next periodic/pause/stop save retries with a newer stamp.
     */
    fun saveWatchProgress(item: win.tinyweb.wire.WatchItem, positionSeconds: Long, playerDurationSeconds: Long = 0L) {
        val id = host.identity() ?: return
        val position = positionSeconds.coerceAtLeast(0L)
        val watched = win.tinyweb.wire.WatchMath.isWatched(position, item.runtimeSeconds, playerDurationSeconds)
        val stamp = nextWatchStamp()
        host.update { s ->
            val key = item.itemIdHex.lowercase()
            val prev = s.watchProgress[key]
            if (prev != null && stamp <= prev.updatedAt) s
            else s.copy(watchProgress = s.watchProgress + (key to win.tinyweb.wire.WatchProgressRow(key, id.memberHex(), position, watched, stamp)))
        }
        host.scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    host.client().submitWatchProgress(id, win.tinyweb.wire.Watch.buildWatchProgressEnvelope(id, Hex.decode(item.itemIdHex), position, watched, stamp))
                }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebWatch", "watch: progress save failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(watchWarning = "Your watching progress could not be saved: ${HumanError.forThrowable(e)}") }
            }
        }
    }

    /** Save progress for the item now on the TV, when there is one. */
    private fun saveCurrentTvProgress(positionSeconds: Long) {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        val item = state.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) } ?: return
        saveWatchProgress(item, positionSeconds, item.runtimeSeconds)
    }

    /**
     * Delete one shelf item (DELETE /watch/items/:id). The box says who
     * may; its refusal is shown on the shelf, never swallowed.
     */
    fun deleteWatchItem(item: win.tinyweb.wire.WatchItem) {
        val stamp = maxOf(nextWatchStamp(), item.updatedAt + 1)
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebWatch", "watch: item delete failed: ${HumanError.detail(e)}", e)
                val plain = when {
                    e is NodeHttpException && e.statusCode == 404 ->
                        "\"${item.title}\" is already gone from the shelf."
                    else -> HumanError.forThrowable(e)
                }
                host.update { it.copy(watchWarning = plain) }
            },
        ) { id ->
            withContext(Dispatchers.IO) {
                host.client().deleteWatchItem(id, item.itemIdHex, win.tinyweb.wire.Watch.buildWatchItemTombstone(id, item, stamp))
            }
            host.update { s ->
                s.copy(
                    watchItems = s.watchItems.filterNot { it.itemIdHex.equals(item.itemIdHex, ignoreCase = true) },
                    watchProgress = s.watchProgress - item.itemIdHex.lowercase(),
                    watchWarning = null,
                )
            }
            loadWatch()
        }
    }

    fun clearWatchAdd() = host.update { it.copy(watchAdd = WatchAddState()) }

    /**
     * Add a picked video to the shelf (types 165 then 166): MP4 with
     * H.264 video and AAC sound goes up as-is; anything else is
     * refused in plain words before anything is uploaded. The media
     * blob is announced (library, no wraps) and uploaded first,
     * because the box refuses an item whose media it does not hold;
     * a poster frame goes up the same way. The item is submitted
     * last, so the shelf never names bytes the box does not have.
     */
    fun addVideo(uri: android.net.Uri, title: String, kind: String, showTitle: String, season: Int, episode: Int) {
        val ctx = host.app
        host.update { it.copy(watchAdd = WatchAddState(phase = "copying", percent = 0, message = "Looking at the video…")) }
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebWatch", "watch: item add failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "That video could not be added: ${HumanError.forThrowable(e)} Nothing was put on the shelf.")) }
            },
        ) { id ->
            val picked = withContext(Dispatchers.IO) { WatchAdd.probe(ctx, uri) }
            val (decision, why) = win.tinyweb.wire.WatchFormats.decide(picked.probe)
            if (decision == win.tinyweb.wire.FormatDecision.REFUSE) {
                host.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = why)) }
                return@request
            }
            if (decision == win.tinyweb.wire.FormatDecision.CONVERT) {
                host.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "That video is not yet MP4 with H.264 video and AAC sound, so it cannot go on the shelf from this phone. Convert it to MP4 on a computer first, then add it here. Nothing was uploaded.")) }
                return@request
            }
            val cleanKind = if (kind == "episode") "episode" else "movie"
            if (cleanKind == "episode" && showTitle.isBlank()) {
                host.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "Give the show a name first, so this episode lands on the right shelf.")) }
                return@request
            }
            val workDir = java.io.File(ctx.cacheDir, "watch-add").apply { mkdirs() }
            val mediaFile = java.io.File(workDir, "picked.mp4")
            WatchAdd.copyToFile(ctx, uri, mediaFile) { sent, total ->
                val pct = if (total > 0) (sent * 100 / total).toInt() else 0
                host.update { it.copy(watchAdd = WatchAddState(phase = "copying", percent = pct, message = "Copying the video… $pct%")) }
            }
            val posterJpeg = withContext(Dispatchers.IO) { WatchAdd.grabPosterJpeg(ctx, uri) }
            val c = host.client()
            val now = System.currentTimeMillis() / 1000
            val mediaBytes = withContext(Dispatchers.IO) { mediaFile.readBytes() }
            val mediaBlobId = win.tinyweb.wire.Crypto.sha256(mediaBytes)
            val mediaHex = Hex.encode(mediaBlobId)
            withContext(Dispatchers.IO) {
                c.submitContent(id, win.tinyweb.wire.Watch.buildLibraryBlobEnvelope(id, mediaBlobId, mediaBytes.size.toLong(), "video", mediaFile.name, now, now))
            }
            host.update { it.copy(watchAdd = WatchAddState(phase = "uploading", percent = 0, message = "Uploading… 0%")) }
            withContext(Dispatchers.IO) {
                c.putBlob(id, mediaHex, mediaBytes) { sent, total ->
                    val pct = if (total > 0) (sent * 100 / total).toInt() else 100
                    host.update { s -> s.copy(watchAdd = WatchAddState(phase = "uploading", percent = pct, message = "Uploading… $pct%")) }
                }
            }
            var posterBlobId = ByteArray(0)
            if (posterJpeg != null) {
                posterBlobId = win.tinyweb.wire.Crypto.sha256(posterJpeg)
                val posterHex = Hex.encode(posterBlobId)
                withContext(Dispatchers.IO) {
                    c.submitContent(id, win.tinyweb.wire.Watch.buildLibraryBlobEnvelope(id, posterBlobId, posterJpeg.size.toLong(), "photo", "poster.jpg", now, now))
                    c.putBlob(id, posterHex, posterJpeg)
                }
            }
            val cleanTitle = title.trim().ifEmpty { picked.displayName.substringBeforeLast('.').ifEmpty { "Untitled video" } }
            val item = win.tinyweb.wire.WatchLibraryItem(
                itemId = win.tinyweb.wire.Crypto.randomBytes(16),
                title = cleanTitle,
                kind = cleanKind,
                showTitle = if (cleanKind == "episode") showTitle.trim() else "",
                season = if (cleanKind == "episode") season else 0,
                episode = if (cleanKind == "episode") episode else 0,
                runtimeSeconds = picked.runtimeSeconds,
                mediaBlobId = mediaBlobId,
                posterBlobId = posterBlobId,
                format = win.tinyweb.wire.WatchFormats.TARGET_FORMAT,
                createdAt = now, updatedAt = maxOf(now, nextWatchStamp()),
            )
            withContext(Dispatchers.IO) { c.submitWatchItem(id, win.tinyweb.wire.Watch.buildWatchItemEnvelope(id, item)) }
            try { mediaFile.delete() } catch (e: Exception) { }
            host.update { it.copy(watchAdd = WatchAddState(phase = "done", percent = 100, message = "\"$cleanTitle\" is on the shelf.")) }
            loadWatch()
        }
    }

    /**
     * THE shared monotonic stamper for every watch publish: TV state,
     * couch seats, couch chat and solo progress all draw strictly
     * increasing stamps from the per-family persisted counter, so a
     * stale or same-clock publish is never produced locally.
     */
    fun nextWatchStamp(): Long {
        val fam = host.family() ?: return System.currentTimeMillis() / 1000
        val stamper = win.tinyweb.wire.MonotonicStamper(fam.watchStamp)
        val stamp = stamper.next(System.currentTimeMillis() / 1000)
        host.updateFamily { it.copy(watchStamp = stamp) }
        return stamp
    }

    private var tvPollJob: kotlinx.coroutines.Job? = null

    private var tvAutoOffJob: kotlinx.coroutines.Job? = null

    private var tvAutoOffKey: String? = null

    private var lastSeatHeartbeatAt: Long = 0L

    fun startTvPolling() {
        if (state.storeFatalMessage != null) return
        if (!host.isOnScreen) return
        if (tvPollJob?.isActive == true) return
        tvPollJob = host.scope.launch {
            while (true) {
                try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                kotlinx.coroutines.delay(3000)
            }
        }
    }

    fun stopTvPolling() { tvPollJob?.cancel(); tvPollJob = null }

    fun loadTv() { if (state.isClanSpace()) return; host.scope.launch { try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { android.util.Log.e("TinyWebTV", "tv: load failed: ${HumanError.detail(e)}", e); host.update { it.copy(tvRefusal = HumanError.forThrowable(e)) } } } }

    private suspend fun loadTvInternal() {
        val id = host.identity() ?: return; if (!id.enrolled) return
        val c = host.client()
        val tv = c.watchTv(id)
        val seats = if (tv.isOn) try { c.watchCouch(id) } catch (e: Exception) { emptyList() } else emptyList()
        val chat = if (tv.isOn && tv.sessionIdHex.isNotEmpty()) try { c.watchChat(id, tv.sessionIdHex, 0L) } catch (e: Exception) { emptyList() } else emptyList()
        val wasOn = state.tvState?.isOn == true
        host.update {
            it.copy(
                tvState = tv, couchSeats = seats, couchChat = chat,
                tvSeated = if (tv.isOn) seats.any { s -> s.memberHex.equals(id.memberHex(), ignoreCase = true) } else false,
            )
        }
        reconcileTvAutoOff(tv)
        if (!tv.isOn && wasOn) host.update { it.copy(tvPlayerItem = null, tvPlayerUrl = null) }
        // While the TV player is open, an item change means a new stream.
        if (state.screen == Screen.TV_PLAYER && tv.isOn) {
            val current = state.tvPlayerItem
            if (current == null || !current.itemIdHex.equals(tv.itemIdHex, ignoreCase = true)) {
                val item = state.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) }
                if (item != null) {
                    try {
                        val (token, _) = c.streamToken(id, item.mediaBlobHex)
                        host.update { it.copy(tvPlayerItem = item, tvPlayerUrl = c.blobStreamUrl(item.mediaBlobHex, token)) }
                    } catch (e: Exception) { /* next poll retries */ }
                }
            }
        }
        // Seat heartbeat (~30 s) while seated and the TV view/player is open.
        val nowSec = System.currentTimeMillis() / 1000
        if (tv.isOn && state.tvSeated && nowSec - lastSeatHeartbeatAt >= 30) {
            lastSeatHeartbeatAt = nowSec
            try { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), true) } catch (e: Exception) { }
        }
    }

    internal fun cancelTvAutoOff() {
        tvAutoOffJob?.cancel(); tvAutoOffJob = null; tvAutoOffKey = null
    }

    /**
     * Standing-by auto-off, re-evaluated on every TV state load. When
     * the playing TV's live position has reached the item's runtime,
     * the remote holder's app turns the TV off at endTime + 60 s (right
     * away when first observed after that deadline). The cancellable
     * timer is keyed to (session + updated_at + item), so any new state
     * whose live position is back under the runtime — seek back,
     * replay, item change, manual off — cancels or re-arms it.
     * Followers never publish; they derive standing by for display.
     * The timer outlives leaving the Living Room screen; only a family
     * switch or reset cancels it outside a TV state change.
     */
    private fun reconcileTvAutoOff(tv: win.tinyweb.wire.TvStateRow) {
        // Only the family being watched turns its own TV off.
        if (!host.isOnScreen) return
        if (!tv.isOn) { cancelTvAutoOff(); return }
        val id = host.identity()
        if (id == null) { cancelTvAutoOff(); return }
        val runtime = state.watchItems.firstOrNull {
            it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true)
        }?.runtimeSeconds ?: 0L
        val nowSec = System.currentTimeMillis() / 1000
        if (!win.tinyweb.wire.TvMath.isStandingBy(tv, runtime, nowSec)) { cancelTvAutoOff(); return }
        if (!win.tinyweb.wire.TvMath.isRemoteHolder(tv, id.memberHex(), id.deviceHex())) { cancelTvAutoOff(); return }
        val deadline = win.tinyweb.wire.TvMath.autoOffDeadlineSeconds(tv, runtime)
        if (deadline == null) { cancelTvAutoOff(); return }
        val key = "${tv.sessionIdHex}:${tv.updatedAt}:${tv.itemIdHex}"
        if (tvAutoOffJob?.isActive == true && tvAutoOffKey == key) return // already counting to this deadline
        cancelTvAutoOff()
        tvAutoOffKey = key
        tvAutoOffJob = host.scope.launch {
            val waitMs = (deadline - System.currentTimeMillis() / 1000).coerceAtLeast(0L) * 1000
            if (waitMs > 0) kotlinx.coroutines.delay(waitMs)
            // Deadline reached (or already past on first observation):
            // publish only if the same state is still standing by.
            val cur = state.tvState ?: return@launch
            if ("${cur.sessionIdHex}:${cur.updatedAt}:${cur.itemIdHex}" != key) return@launch
            val actor = host.identity() ?: return@launch
            val curRuntime = state.watchItems.firstOrNull {
                it.itemIdHex.equals(cur.itemIdHex, ignoreCase = true)
            }?.runtimeSeconds ?: 0L
            if (!win.tinyweb.wire.TvMath.isStandingBy(cur, curRuntime, System.currentTimeMillis() / 1000)) return@launch
            if (!win.tinyweb.wire.TvMath.isRemoteHolder(cur, actor.memberHex(), actor.deviceHex())) return@launch
            try { turnOffTvInternal() } catch (e: Exception) {
                android.util.Log.e("TinyWebTV", "tv: auto-off failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(tvRefusal = HumanError.forThrowable(e)) }
            }
        }
    }

    /** Publish through submitContentRaw so a 403 refusal is surfaced in plain words, never silently dropped. */
    private suspend fun publishTvEnvelope(id: Identity, envelope: win.tinyweb.wire.Envelope): Boolean {
        val (code, body) = host.client().submitContentRaw(id, envelope)
        if (code == 202 || code == 200) { host.update { it.copy(tvRefusal = null) }; return true }
        android.util.Log.w("TinyWebTV", "tv: publish refused: ${HumanError.detail(code, body)}")
        host.update { it.copy(tvRefusal = plainTvRefusal(code, body)) }
        return false
    }

    /**
     * Every couch/TV tap publish runs through here: a failure in the
     * publish (bad session hex, stamper/persist, signing, transport)
     * is logged and shown in plain words on the TV card, never left
     * to escape the coroutine and kill the app, and never swallowed.
     */
    private fun launchTvAction(always: () -> Unit = {}, block: suspend (Identity) -> Unit) = host.request(
        failing = { e ->
            android.util.Log.e("TinyWebTV", "tv: action failed: ${HumanError.detail(e)}", e)
            host.update { it.copy(tvRefusal = HumanError.forThrowable(e)) }
        },
        always = always,
        work = block,
    )

    private fun plainTvRefusal(code: Int, body: String): String {
        val reason = HumanError.safeServerReason(body) ?: ""
        return when {
            reason.contains("remote holder", ignoreCase = true) ->
                "Only the person holding the remote (or a parent) can control the TV right now. Ask for the remote below."
            reason.contains("stale", ignoreCase = true) ->
                "That change arrived too late — the TV has already moved on. We have refreshed what is on; try again."
            reason.contains("not enrolled", ignoreCase = true) || reason.contains("not registered", ignoreCase = true) ->
                "That person's phone is not part of this family box, so the remote cannot go to them."
            else -> HumanError.forHttp(code, body)
        }
    }

    /** One-shot player notice (mirrors iOS tvNotice); the player clears it after showing it. */
    fun showTvNotice(text: String) { host.update { it.copy(tvNotice = text) } }

    fun clearTvNotice() { host.update { it.copy(tvNotice = null) } }

    /**
     * Where the TV should start [item] for the acting member: their
     * saved resume position when a valid one exists, via the Watch
     * data layer's helper over the loaded progress rows — no second
     * resume rule (see WatchMath.resumePositionSeconds).
     */
    fun tvStartPositionSeconds(item: win.tinyweb.wire.WatchItem): Long =
        win.tinyweb.wire.WatchMath.resumePositionSeconds(
            state.watchProgress[item.itemIdHex.lowercase()], item.runtimeSeconds,
        )

    fun turnOnTv(item: win.tinyweb.wire.WatchItem) {
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(item.itemIdHex), status = "playing", positionSeconds = tvStartPositionSeconds(item), stampedAt = stamp,
                sessionId = win.tinyweb.wire.Crypto.randomBytes(16), updatedAt = stamp,
                playbackRate = 0.0,
            )
            val ok = withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            if (ok) { sitOnCouch(); openTvPlayer() }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder (or parent) play/pause toggle at the player's current position. Pausing also saves progress (167). */
    fun tvPlayPause(currentPositionSeconds: Long) {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        if (tv.status == "playing") saveCurrentTvProgress(currentPositionSeconds)
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            val nowSec = System.currentTimeMillis() / 1000
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSec)
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex),
                status = if (tv.status == "playing") "paused" else "playing",
                positionSeconds = if (tv.status == "playing") currentPositionSeconds else live,
                stampedAt = stamp, remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp,
                playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder (or parent) seek to an absolute live position. */
    fun tvSeekTo(positionSeconds: Long) {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status,
                positionSeconds = positionSeconds.coerceAtLeast(0L), stampedAt = stamp,
                remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp,
                playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder-only: set shared playback speed (TvState field 12). */
    fun tvSetPlaybackRate(rate: Double) {
        val tv = state.tvState ?: return
        if (!tv.isOn) return
        val effective = win.tinyweb.wire.TvMath.playbackRateEffective(rate)
        if (effective == win.tinyweb.wire.TvMath.playbackRateEffective(tv.playbackRate)) return
        if (!win.tinyweb.wire.TvMath.isValidPlaybackRate(rate)) return
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            val nowSec = System.currentTimeMillis() / 1000
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSec)
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status, positionSeconds = live, stampedAt = stamp,
                remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp, playbackRate = effective,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun turnOffTv() { launchTvAction { turnOffTvInternal() } }

    /**
     * The one TV-off publish (manual and standing-by auto-off share it):
     * leave the couch, then publish "off" keeping the current remote
     * keys, stamped from the shared monotonic watch stamper. A server
     * refusal is surfaced in plain words by publishTvEnvelope.
     */
    private suspend fun turnOffTvInternal() {
        val id = host.signedIn(); val tv = state.tvState ?: return; if (!tv.isOn) return
        // Stopping saves progress (167) at the live position before the TV goes off.
        saveCurrentTvProgress(win.tinyweb.wire.TvMath.livePositionSeconds(tv, System.currentTimeMillis() / 1000))
        // Leave the couch first so the seat does not linger into the next session.
        try { withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), false) } } catch (e: Exception) { }
        val stamp = nextWatchStamp()
        val state = win.tinyweb.wire.TvState(
            status = "off", positionSeconds = 0, stampedAt = stamp,
            remoteMemberPubkey = Hex.decode(tv.remoteMemberHex.ifEmpty { id.memberHex() }),
            remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex.ifEmpty { id.deviceHex() }),
            sessionId = ByteArray(0), updatedAt = stamp,
        )
        val ok = withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
        if (ok) host.update { it.copy(tvSeated = false, couchSeats = emptyList(), couchChat = emptyList(), tvPlayerItem = null, tvPlayerUrl = null, screen = if (it.screen == Screen.TV_PLAYER) Screen.LIVING_ROOM else it.screen) }
        try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
    }

    /** Pass the remote to another member; their device is resolved via the bulletin group. */
    fun passRemoteTo(member: NodeUser) = moveRemote { id ->
        val deviceHex = withContext(Dispatchers.IO) {
            val bulletin = state.bulletin ?: return@withContext null
            try { host.client().groupShareRecipients(id, bulletin.groupIdHex).devices.firstOrNull { it.first.equals(member.pubkeyHex, ignoreCase = true) }?.second } catch (e: Exception) { null }
        }
        if (deviceHex == null) {
            host.update { it.copy(tvRefusal = "We could not find ${member.username}'s phone in this family, so the remote cannot go to them yet.") }
        }
        deviceHex?.let { Hex.decode(member.pubkeyHex) to Hex.decode(it) }
    }

    /** Take the remote from whoever has it, onto this phone and not another of this person's. */
    fun takeRemote() = moveRemote { id -> id.memberPubkey to id.devicePubkey }

    /** Puts the remote with the member and device [holder] names, leaving what is playing alone; null moves nothing. */
    private fun moveRemote(holder: suspend (Identity) -> Pair<ByteArray, ByteArray>?) {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSeconds())
            val (member, device) = holder(id) ?: return@launchTvAction
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status, positionSeconds = live, stampedAt = stamp,
                remoteMemberPubkey = member, remoteDevicePubkey = device,
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp, playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    private suspend fun publishSeatInternal(id: Identity, sessionId: ByteArray, seated: Boolean): Boolean {
        if (sessionId.size != 16) return false
        val stamp = nextWatchStamp()
        return publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchSeatEnvelope(id, sessionId, seated, stamp))
    }

    fun sitOnCouch() {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        lastSeatHeartbeatAt = System.currentTimeMillis() / 1000
        launchTvAction { id ->
            val ok = withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), true) }
            if (ok) host.update { it.copy(tvSeated = true) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun leaveCouch() {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        launchTvAction { id ->
            val ok = withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), false) }
            if (ok) host.update { it.copy(tvSeated = false) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun sendCouchChat(text: String, onSent: () -> Unit = {}) {
        val trimmed = text.trim(); if (trimmed.isEmpty()) return
        if (trimmed.length > win.tinyweb.wire.Tv.MAX_CHAT_CHARS) {
            host.update { it.copy(tvRefusal = "Couch chat lines are at most ${win.tinyweb.wire.Tv.MAX_CHAT_CHARS} characters — that one is ${trimmed.length}.") }
            return
        }
        val tv = state.tvState ?: return; if (!tv.isOn) return
        if (state.couchChatSending) return
        host.update { it.copy(couchChatSending = true) }
        launchTvAction(always = { host.update { it.copy(couchChatSending = false) } }) { id ->
            val stamp = nextWatchStamp()
            val sent = withContext(Dispatchers.IO) {
                publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchChatEnvelope(id, Hex.decode(tv.sessionIdHex), win.tinyweb.wire.Crypto.randomBytes(16), win.tinyweb.wire.Tv.KIND_TEXT, trimmed, stamp))
            }
            if (sent) onSent()
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Ask-for-remote is a couch chat line of kind remote_request. */
    fun askForRemote() {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        launchTvAction { id ->
            val stamp = nextWatchStamp()
            withContext(Dispatchers.IO) {
                publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchChatEnvelope(id, Hex.decode(tv.sessionIdHex), win.tinyweb.wire.Crypto.randomBytes(16), win.tinyweb.wire.Tv.KIND_REMOTE_REQUEST, "Can I have the remote?", stamp))
            }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun openTvPlayer() {
        val tv = state.tvState ?: return; if (!tv.isOn) return
        val item = state.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) }
        if (item == null) { host.update { it.copy(tvRefusal = "That video is no longer on the shelf, so it cannot be joined here.") }; return }
        host.update { it.copy(screen = Screen.TV_PLAYER, tvPlayerItem = item, tvPlayerUrl = null) }
        startTvPolling()
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebTV", "tv: join failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(tvRefusal = HumanError.forThrowable(e), screen = Screen.LIVING_ROOM, tvPlayerItem = null) }
            },
        ) { id ->
            val (token, _) = withContext(Dispatchers.IO) { host.client().streamToken(id, item.mediaBlobHex) }
            host.update { it.copy(tvPlayerUrl = host.client().blobStreamUrl(item.mediaBlobHex, token)) }
        }
    }

    fun closeTvPlayer() {
        host.update { it.copy(screen = Screen.LIVING_ROOM, tvPlayerItem = null, tvPlayerUrl = null) }
    }
}
