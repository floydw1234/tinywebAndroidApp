package win.tinyweb.tinyweb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Hex
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.CallFingerprint
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSignal
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.CallStatsTracker
import win.tinyweb.wire.Calls

/** What calls need from the phone, which has one microphone for all its families. */
internal interface CallsPhone {
    /** Lasts as long as the app: hanging up must reach the other side even when this family is leaving. */
    val scope: CoroutineScope
    /** Neighborhoods have no calls. */
    val canCall: Boolean
    /** This family has a one-to-one call ringing or going on. */
    val hasOneToOneCall: Boolean
    fun hasCallElsewhere(): Boolean
    /** This family is off screen and the call screen shows its call. */
    fun showsThisCall(): Boolean
    /** One of the app's screens can be seen. */
    fun isOnScreen(): Boolean
    /** This family's call began, moved on or ended. */
    fun callChanged()
    /** Leaves whichever family's lobby this phone is in. */
    suspend fun leaveLobbies(callLabel: String)
    fun loadHouse()
}

/** One-to-one calls: ringing, talking and hanging up, and the poll that hears the box's call signals. */
class CallsController internal constructor(private val host: FeatureHost, private val phone: CallsPhone, private val relay: RelayServers, private val missed: MissedCallsController, private val groupCalls: GroupCallsController) {

    private val state: UiState get() = host.state.value

    private var callMachine: CallStateMachine? = null

    private var callEngine: WebRtcCallEngine? = null

    private var callPollJob: kotlinx.coroutines.Job? = null

    /** The call [ActiveCallRegistry] names on this family's behalf. */
    private var presentedCallIdHex: String? = null

    /** The call a screen was opened for ([handleCallWake]): its notification has done its work. */
    private var openedCallIdHex: String? = null

    private var callSince: Long = 0L

    private var pendingCandidates: MutableList<String> = mutableListOf()

    private var callStatsTracker: CallStatsTracker? = null

    private var callStatsJob: kotlinx.coroutines.Job? = null

    private var callStatsPosted: Boolean = false

    private var lastCallEndedReason: String = "ended"

    private fun ensureCallMachine(): CallStateMachine? {
        callMachine?.let { return it }
        val id = host.identity() ?: return null
        var outgoingRingingCall: Pair<String, String>? = null
        val machine = CallStateMachine(id.memberPubkey, id.devicePubkey, object : CallStateMachine.Listener {
            override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
                val actor = host.identity() ?: return
                val now = System.currentTimeMillis() / 1000
                // On the phone's own time: hanging up must still reach the
                // other side when this family is leaving the phone.
                phone.scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            host.client().submitContent(actor, Calls.buildCallSignalEnvelope(actor, CallSignal(
                                callId = callId, kind = kind,
                                toMemberPubkey = toMember, toDevicePubkey = toDevice,
                                mediaFingerprint = mediaFingerprint, payload = payload, createdAt = now,
                            )))
                        }
                    } catch (e: Exception) {
                        android.util.Log.w(CALL_LOG_TAG, "signal $kind failed: ${e.message}")
                        if (kind == Calls.KIND_INVITE) host.update { it.copy(callError = HumanError.forThrowable(e)) }
                    }
                }
            }
            override fun onIncomingCall(snapshot: CallSnapshot) { /* snapshot already published below */ }
            override fun onRemoteAnswer(sdp: String) {
                try { callEngine?.setRemoteAnswer(sdp) } catch (e: Exception) {
                    // Terminal SDP failure (synchronous throw before the
                    // engine's async observer): same single owner surface as
                    // engine onMediaFailure — failOneToOneCall below.
                    android.util.Log.e(CALL_LOG_TAG, "call: applying remote answer failed: ${e.message}", e)
                    failOneToOneCall("Could not apply the other phone's call setup. Try again.")
                    return
                }
                flushPendingCandidates()
            }
            override fun onRemoteCandidate(payloadJson: String) {
                val engine = callEngine
                if (engine == null) synchronized(pendingCandidates) { pendingCandidates.add(payloadJson) }
                // Non-terminal: a single candidate failure is logged by the
                // engine (its owner); this guard only catches a throw
                // escaping the engine. Terminal ICE failure ends/restarts
                // via onMediaFailed, never from one candidate.
                else try { engine.addRemoteCandidate(payloadJson) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: adding remote ICE candidate failed: ${e.message}", e) }
            }
            override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {
                missed.markMissedCall(peerMemberHex, isVideo)
            }
            override fun onCallEnded(reason: String) {
                lastCallEndedReason = reason
                finishCallStats(reason)
                closeCallEngine()
                // An outgoing call that never connected offers a
                // voice note for their room (mirrors the iPhone).
                val ringing = outgoingRingingCall; outgoingRingingCall = null
                if (ringing != null && (reason == "no-answer" || reason == "declined" || reason == "remote-ended")) {
                    host.update { it.copy(voiceNoteOffer = VoiceNoteOffer(ringing.first, ringing.second)) }
                }
            }
            override fun onRequestRestart() {
                // Hang-up is independent: an idle/closed call never restarts.
                val m = callMachine ?: return
                if (m.snapshot.phase == CallPhase.IDLE) return
                android.util.Log.i(CALL_LOG_TAG, "reconnecting: requesting ICE restart offer attempt=${m.snapshot.restartAttempts}")
                // Non-terminal per attempt: the call machine owns bounded
                // restart retries (MAX_RESTART_ATTEMPTS, then it ends the
                // call as connection-lost). Failing the call here would
                // break that owner; the failed attempt is logged instead.
                try { callEngine?.createRestartOffer() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "reconnecting: create restart offer failed: ${e.message}", e) }
            }
            override fun onRemoteRestart(sdp: String) {
                android.util.Log.i(CALL_LOG_TAG, "reconnecting: remote restart offer received, applying and answering")
                // Non-terminal per attempt for a synchronous throw here:
                // async SDP failures inside the engine surface via
                // onMediaFailure/failOneToOneCall, and the machine's
                // reconnect grace bounds retries before ending the call.
                try { callEngine?.setRemoteOfferAndAnswer(sdp) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "reconnecting: applying restart offer failed: ${e.message}", e) }
            }
            override fun onSnapshot(snapshot: CallSnapshot) {
                host.update { it.copy(call = snapshot) }
                if (snapshot.phase != CallPhase.IDLE && snapshot.callIdHex.isNotEmpty()) ensureCallStatsTracker(snapshot)
                if (snapshot.phase == CallPhase.OUTGOING) outgoingRingingCall = snapshot.callIdHex to snapshot.peerMemberHex
                if (snapshot.phase == CallPhase.IN_CALL) { outgoingRingingCall = null; startCallStatsPolling() }
                if (snapshot.phase == CallPhase.IDLE) {
                    stopCallStatsPolling()
                    // Stats are posted from onCallEnded, which fires right
                    // after this snapshot with the real ended_reason (the
                    // machine publishes IDLE before calling it). Missed /
                    // declined ringing calls have no onCallEnded and post
                    // nothing; their tracker is replaced by the next call.
                    host.update { it.copy(callQualityLabel = "", callPath = "") }
                }
                // K24 no-double-ring + notification dismissal: whichever
                // path (foreground polling or push) presented the call,
                // the registry names it once, and the wake notification
                // goes away as soon as the call is answered or ends.
                // Only this family's own call: another family may be ringing.
                if (snapshot.phase == CallPhase.IDLE) {
                    presentedCallIdHex?.let {
                        CallWakeNotifier.cancel(host.app, it)
                        ActiveCallRegistry.clear(it)
                        ActiveCallRegistry.markOver(it, System.currentTimeMillis() / 1000)
                    }
                    presentedCallIdHex = null
                } else {
                    if (snapshot.phase == CallPhase.INCOMING && snapshot.callIdHex != presentedCallIdHex) ringIfNoScreenShows(snapshot.callIdHex)
                    presentedCallIdHex = snapshot.callIdHex
                    ActiveCallRegistry.markActive(snapshot.callIdHex)
                    if (snapshot.phase != CallPhase.INCOMING) CallWakeNotifier.cancel(host.app, snapshot.callIdHex)
                }
                phone.callChanged()
                if (snapshot.phase == CallPhase.IDLE) closeCallEngine()
            }
        }, logger = { msg -> android.util.Log.i(CALL_LOG_TAG, msg) })
        callMachine = machine
        return machine
    }

    /**
     * The poll can hear a call before its push does, and the push then
     * leaves it to the app. With the app in the back or the phone locked no
     * screen shows it, so the call notification rings here instead.
     */
    private fun ringIfNoScreenShows(callIdHex: String) {
        if (phone.isOnScreen() || callIdHex.equals(openedCallIdHex, ignoreCase = true)) return
        if (callIdHex.equals(ActiveCallRegistry.activeCall(System.currentTimeMillis() / 1000), ignoreCase = true)) return
        val familyId = host.family()?.id ?: return
        try { CallWakeNotifier.showIncomingCall(host.app, callIdHex, familyId) } catch (e: Exception) {
            android.util.Log.w(PUSH_LOG_TAG, "push: could not raise a call the poll heard: ${e.message}")
        }
    }

    private fun ensureCallStatsTracker(snapshot: CallSnapshot) {
        val existing = callStatsTracker
        if (existing != null && existing.callIdHex.equals(snapshot.callIdHex, ignoreCase = true)) return
        val role = when (snapshot.phase) {
            CallPhase.OUTGOING -> "caller"
            CallPhase.INCOMING -> "callee"
            else -> if (callMachine?.isOriginalCaller == true) "caller" else "callee"
        }
        callStatsTracker = CallStatsTracker(snapshot.callIdHex, role, System.currentTimeMillis() / 1000)
        callStatsPosted = false
        lastCallEndedReason = "ended"
    }

    private fun startCallStatsPolling() {
        if (callStatsJob?.isActive == true) return
        callStatsJob = host.scope.launch {
            while (true) {
                val engine = callEngine
                val machine = callMachine
                if (engine == null || machine == null || machine.snapshot.phase == CallPhase.IDLE) break
                try {
                    engine.requestStats { sample ->
                        callStatsTracker?.addSample(sample)
                        host.update { it.copy(callQualityLabel = sample.label.text, callPath = sample.path) }
                    }
                } catch (e: Exception) {
                    android.util.Log.e(CALL_LOG_TAG, "stats: sampling failed: ${e.message}", e)
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    private fun stopCallStatsPolling() {
        callStatsJob?.cancel()
        callStatsJob = null
    }

    /** Best-effort end-of-call stats post; failure never affects the call or hang-up. */
    private fun finishCallStats(reason: String) {
        val tracker = callStatsTracker ?: return
        if (callStatsPosted) return
        callStatsPosted = true
        stopCallStatsPolling()
        val id = host.identity()
        val summary = tracker.summary(reason, System.currentTimeMillis() / 1000, id?.deviceHex() ?: "")
        callStatsTracker = null
        android.util.Log.i(CALL_LOG_TAG, summary.logLine())
        if (id == null) return
        host.scope.launch {
            try {
                withContext(Dispatchers.IO) { host.client().postCallStats(id, summary) }
            } catch (e: Exception) {
                android.util.Log.w(CALL_LOG_TAG, "stats: posting call stats failed (best-effort): ${e.message}")
            }
        }
    }

    /**
     * The one 1:1 terminal-failure surface: the session owner (call machine)
     * ends the call and the UI renders [UiState.callError]. Every terminal
     * ICE/SDP failure — engine async `onMediaFailure` or a synchronous throw
     * applying remote SDP — routes here; no call site invents its own error
     * state or string beyond the message the engine already chose.
     */
    private fun failOneToOneCall(message: String) {
        host.update { it.copy(callError = message) }
        callMachine?.endCall()
    }

    private fun flushPendingCandidates() {
        val engine = callEngine ?: return
        val queued = synchronized(pendingCandidates) { pendingCandidates.toList().also { pendingCandidates.clear() } }
        // Non-terminal per candidate (see onRemoteCandidate): the engine
        // logs candidate failures at the peer-connection owner.
        queued.forEach { try { engine.addRemoteCandidate(it) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: adding queued remote ICE candidate failed: ${e.message}", e) } }
    }

    internal fun closeCallEngine() {
        stopCallStatsPolling()
        val engine = callEngine
        callEngine = null
        if (engine != null) {
            // Teardown must never block hang-up; the engine logs each
            // per-step close failure itself. This guard only catches a
            // throw escaping close() wholesale.
            try { engine.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: closing call engine failed: ${e.message}", e) }
        }
        host.update { it.copy(callMuted = false, callCameraOn = true, callSpeakerOn = false) }
    }

    /** Bind the overlay's renderers to the live engine (called by the call UI). */
    fun bindCallLocalRenderer(local: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal: a failed attach leaves audio-only video; the UI
        // rebinds when either side appears, and the engine logs sink
        // removal failures at its owner.
        try { callEngine?.setLocalRenderer(local) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: binding local renderer failed: ${e.message}", e) }
    }

    fun bindCallRemoteRenderer(remote: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal, same ownership as bindCallLocalRenderer above.
        try { callEngine?.setRemoteRenderer(remote) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: binding remote renderer failed: ${e.message}", e) }
    }

    fun callEngineEglContext(): org.webrtc.EglBase.Context? = callEngine?.eglContext

    private fun newCallEngine(onLocal: (sdp: String, isOffer: Boolean) -> Unit): WebRtcCallEngine {
        closeCallEngine()
        val engine = WebRtcCallEngine(host.app, object : WebRtcCallEngine.Listener {
            override fun onLocalDescription(sdp: String, isOffer: Boolean) = onLocal(sdp, isOffer)
            override fun onLocalCandidate(payloadJson: String) { callMachine?.onLocalCandidate(payloadJson) }
            override fun onMediaConnected() { callMachine?.onMediaConnected(System.currentTimeMillis() / 1000) }
            override fun onMediaDisconnected() {
                // DISCONNECTED shows Reconnecting; the call is not ended.
                callMachine?.onMediaDisconnected(System.currentTimeMillis() / 1000)
            }
            override fun onMediaFailed() {
                callMachine?.onMediaFailed(System.currentTimeMillis() / 1000)
            }
            override fun onMediaFailure(message: String) {
                failOneToOneCall(message)
            }
        })
        callEngine = engine
        return engine
    }

    /**
     * Start a voice/video call to [member]. Their phone is resolved
     * through the bulletin group's share recipients (same lookup as
     * passing the TV remote). Permissions are requested by the UI
     * before this is called.
     */
    fun startCall(member: NodeUser, video: Boolean) {
        if (!phone.canCall) return
        val id = host.identity()
        if (id == null) { host.update { it.copy(callError = HumanError.NOT_CONNECTED) }; return }
        val machine = ensureCallMachine() ?: return
        if (machine.snapshot.phase != CallPhase.IDLE) { host.update { it.copy(callError = "You are already in a call.") }; return }
        host.update { it.copy(callError = null) }
        missed.dismissMissed(member.pubkeyHex)
        host.scope.launch {
            try {
                val deviceHex = withContext(Dispatchers.IO) {
                    val client = host.client()
                    callDeviceHexForBulletinMember(client, id, member.pubkeyHex, state.bulletin?.groupIdHex) {
                        bulletinGroup(client.groups(id))?.groupIdHex
                    }
                }
                if (deviceHex == null) {
                    host.update { it.copy(callError = "We could not find ${member.username}'s phone in this family, so the call cannot go through yet. Ask them to open TinyWeb, then try again.") }
                    return@launch
                }
                phone.leaveLobbies("outgoing")
                val relayServers = relay.fetchRelayServers()
                val engine = newCallEngine { sdp, isOffer ->
                    if (!isOffer) return@newCallEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) { host.update { it.copy(callError = "This phone could not set up a safe call connection.") }; return@newCallEngine }
                    if (machine.snapshot.phase == CallPhase.IDLE) {
                        machine.startOutgoing(Calls.newCallId(), Hex.decode(member.pubkeyHex), Hex.decode(deviceHex), video, sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        machine.sendRestartOffer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                }
                android.util.Log.i(CALL_LOG_TAG, "audio: starting outgoing call video=$video (engine will set MODE_IN_COMMUNICATION, hold focus, route speaker=${video})")
                withContext(Dispatchers.Main) { engine.start(video, answering = false, iceServers = relayServers) }
                host.update { it.copy(callSpeakerOn = video) }
                engine.createOffer()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "call start failed: ${HumanError.detail(e)}", e); host.update { it.copy(callError = HumanError.forThrowable(e)) }
                closeCallEngine()
            }
        }
    }

    /** Accept the ringing call; the answer SDP carries our signed fingerprint like the invite did. */
    fun acceptCall() {
        val machine = ensureCallMachine() ?: return
        val snapshot = machine.snapshot
        if (snapshot.phase != CallPhase.INCOMING) return
        host.update { it.copy(callError = null) }
        host.scope.launch {
            try {
                phone.leaveLobbies("incoming")
                val relayServers = relay.fetchRelayServers()
                val engine = newCallEngine { sdp, isOffer ->
                    if (isOffer) return@newCallEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) { host.update { it.copy(callError = "This phone could not set up a safe call connection.") }; return@newCallEngine }
                    if (machine.snapshot.phase == CallPhase.INCOMING) {
                        machine.acceptIncoming(sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        machine.sendRestartAnswer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                    flushPendingCandidates()
                }
                android.util.Log.i(CALL_LOG_TAG, "audio: answering incoming call video=${snapshot.isVideo} (engine will set MODE_IN_COMMUNICATION, hold focus, route speaker=${snapshot.isVideo}, enable local audio track)")
                withContext(Dispatchers.Main) { engine.start(snapshot.isVideo, answering = true, iceServers = relayServers) }
                host.update { it.copy(callSpeakerOn = snapshot.isVideo) }
                engine.setRemoteOfferAndAnswer(snapshot.remoteSdp)
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "call answer failed: ${HumanError.detail(e)}", e); host.update { it.copy(callError = HumanError.forThrowable(e)) }
                closeCallEngine()
            }
        }
    }

    fun declineCall() { ensureCallMachine()?.declineIncoming() }

    fun endCall() { callMachine?.endCall(); closeCallEngine() }

    fun setCallMuted(muted: Boolean) {
        host.update { it.copy(callMuted = muted) }
        try { callEngine?.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio: view-model mute=$muted failed: ${e.message}", e) }
    }

    fun setCallCameraOn(on: Boolean) {
        host.update { it.copy(callCameraOn = on) }
        try { callEngine?.setCameraOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio/video: view-model camera on=$on failed: ${e.message}", e) }
    }

    fun setCallSpeakerOn(on: Boolean) {
        host.update { it.copy(callSpeakerOn = on) }
        try { callEngine?.setSpeakerOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio: view-model speaker on=$on failed: ${e.message}", e) }
    }

    fun clearCallError() = host.update { it.copy(callError = null) }

    fun callPeerName(): String {
        val hex = state.call.peerMemberHex.lowercase()
        return state.members.firstOrNull { it.pubkeyHex.lowercase() == hex }?.username ?: "Family member"
    }

    /** Poll GET /calls/signals while the app is open (about every 2 s) and drive ring timeouts. */
    fun startCallPolling() {
        if (state.storeFatalMessage != null) return
        // Off screen, a family listens only while it has a call of its own.
        if (!host.isOnScreen && !phone.showsThisCall()) return
        if (callPollJob?.isActive == true) return
        val id = host.identity() ?: return
        if (!id.enrolled) return
        ensureCallMachine()
        if (callSince == 0L) callSince = System.currentTimeMillis() / 1000
        callPollJob = host.scope.launch {
            while (true) {
                // One call at a time: whoever rings here meanwhile is
                // picked up when the other family's call is over.
                if (phone.hasCallElsewhere()) { kotlinx.coroutines.delay(2000); continue }
                try {
                    val rows = withContext(Dispatchers.IO) { host.client().callSignals(id, callSince) }
                    // The blocking fetch outlives cancellation: a poll
                    // stopped while fetching (family left the screen) must
                    // feed nothing, or it re-rings a call just ended.
                    if (!isActive) break
                    val machine = ensureCallMachine()
                    if (machine != null) {
                        val now = System.currentTimeMillis() / 1000
                        for (row in rows) {
                            // Group pair signals go to their pair machine only:
                            // they must never ring (or be missed-noted) as 1:1 calls.
                            if (!groupCalls.routeGroupSignalRow(row, now)) machine.onSignalRow(row, now)
                            if (row.createdAt > callSince) callSince = row.createdAt
                        }
                        machine.tick(now)
                        // Non-terminal: a throwing pair tick must not kill the
                        // shared call poll; the next tick retries the machine.
                        groupCalls.tick(now)
                    }
                    // Non-terminal: group-call notes refresh retries on the next poll tick.
                    try { groupCalls.refreshGroupCallNotesSuspending() } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "group call: refreshing call notes failed, will retry on next poll: ${e.message}") }
                    groupCalls.followRoster()
                } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { /* next tick retries; calls are best-effort while open */ }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    fun stopCallPolling() { callPollJob?.cancel(); callPollJob = null }

    /**
     * K24: the full-screen wake intent opened the app for [callIdHex].
     * Fetch the box's signals for this device and feed them to the same
     * call state machine the foreground polling drives, so the existing
     * incoming-call UI rings — once. If that call is already being
     * shown (foreground polling beat the push), do not ring it again;
     * if another call is active, leave it alone. The returned job ends
     * once the box has answered; null when there was nothing to ask.
     */
    fun handleCallWake(callIdHex: String?): kotlinx.coroutines.Job? {
        if (callIdHex.isNullOrBlank()) return null
        val id = host.identity() ?: return null
        if (!id.enrolled) return null
        val machine = ensureCallMachine() ?: return null
        // The in-app UI is taking over presentation from the notification.
        openedCallIdHex = callIdHex
        CallWakeNotifier.cancel(host.app, callIdHex)
        val current = machine.snapshot
        if (phone.hasCallElsewhere()) {
            android.util.Log.i(PUSH_LOG_TAG, "push: wake opened the app during another family's call; leaving it alone")
            ActiveCallRegistry.clear(callIdHex)
            return null
        }
        if (current.phase != CallPhase.IDLE) {
            if (!current.callIdHex.equals(callIdHex, ignoreCase = true)) {
                android.util.Log.i(PUSH_LOG_TAG, "push: wake opened the app during a different call; leaving it alone")
            }
            return null
        }
        return host.scope.launch {
            try {
                // Full list without the poll cursor (see TinyWebMessagingService).
                val rows = withContext(Dispatchers.IO) { host.client().callSignals(id, 0L) }
                android.util.Log.i(
                    PUSH_LOG_TAG,
                    "push: wake open check saw ${rows.size} signal(s), ${rows.count { it.kind == Calls.KIND_INVITE }} invite(s) for call=${callIdHex.take(8)}",
                )
                val m = ensureCallMachine() ?: return@launch
                // The fetch outlives a stop: if the machine this wake
                // opened for was ended and replaced meanwhile (family
                // left the screen), this stale wake rings nothing.
                if (m !== machine) return@launch
                if (m.snapshot.phase != CallPhase.IDLE || phone.hasCallElsewhere()) return@launch
                // K31: never replay the box's full signal history into
                // the state machine here. An earlier invite in that
                // history can claim the machine first, and the machine
                // then busy-declines the very call this screen was
                // opened for — tapping the notification hung up the
                // caller. Feed only this call's own live invite (plus
                // its candidates); when it is no longer waiting, show
                // nothing and send nothing.
                val feed = CallWake.wakeOpenRows(rows, callIdHex, System.currentTimeMillis() / 1000)
                if (feed.isEmpty()) {
                    android.util.Log.i(
                        PUSH_LOG_TAG,
                        "push: wake open check found no live invite for call=${callIdHex.take(8)}; showing nothing and sending nothing",
                    )
                    ActiveCallRegistry.clear(callIdHex)
                    return@launch
                }
                // A family that has not been on screen listens from here,
                // so a hang-up that has already been sent is not missed.
                if (callSince == 0L) callSince = rows.maxOf { it.createdAt }
                // Its people's names, for the call screen.
                if (state.members.isEmpty()) phone.loadHouse()
                android.util.Log.i(
                    PUSH_LOG_TAG,
                    "push: wake open check handing call=${callIdHex.take(8)} to the incoming-call screen",
                )
                for (row in feed) m.onSignalRow(row, System.currentTimeMillis() / 1000)
                m.tick(System.currentTimeMillis() / 1000)
            } catch (e: Exception) {
                android.util.Log.w(PUSH_LOG_TAG, "push: wake could not load the waiting call: ${e.message}")
            }
        }
    }

    /** A call is ringing or going on. */
    internal val isBusy: Boolean get() = callMachine?.snapshot?.phase.let { it != null && it != CallPhase.IDLE }

    /** This family goes off screen. */
    internal fun stop() {
        callMachine?.endCall(); callMachine = null; callSince = 0L; closeCallEngine()
    }
}
