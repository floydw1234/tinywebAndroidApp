package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.Hex
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.CallFingerprint
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSignal
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.Calls
import win.tinyweb.wire.TurnIceServer
import win.tinyweb.wire.GroupCallJoinCheck
import win.tinyweb.wire.GroupCallMesh
import win.tinyweb.wire.GroupCallNote
import win.tinyweb.wire.GroupCallRoster
import win.tinyweb.wire.GroupCalls
import win.tinyweb.wire.joinCheck

/** Voice calls in a group's room: who is in, and a line to each of them. */
class GroupCallsController internal constructor(private val host: FeatureHost, private val phone: CallsPhone, private val relay: RelayServers) {

    private val state: UiState get() = host.state.value

    private val groupRosters = mutableMapOf<String, GroupCallRoster>()

    private val groupCallNotesSeen = mutableSetOf<String>()

    private var myGroupCallGroupHex: String? = null

    private val groupPairs = mutableMapOf<String, GroupPair>()

    private val groupPairPeerByCallId = mutableMapOf<String, String>()

    private val groupPairIds = mutableSetOf<String>()

    private val groupPairEndedPeers = mutableSetOf<String>()

    private var groupCallRelayServers: List<TurnIceServer> = emptyList()

    /** Group/lobby mesh pairs are always voice-only; 1:1 calls may still use video. */
    private val groupPairIsVideo: Boolean = false

    private class GroupPair(
        val peerMemberHex: String,
        var peerDeviceHex: String,
        val machine: CallStateMachine,
        var engine: WebRtcCallEngine? = null,
        val pendingCandidates: MutableList<String> = mutableListOf(),
    )

    private fun rosterFor(groupIdHex: String): GroupCallRoster =
        groupRosters.getOrPut(groupIdHex.lowercase()) { GroupCallRoster(groupIdHex.lowercase()) }

    /** Live group call for [group] (for the room banner), or null. */
    fun groupCallLiveFor(group: NodeGroup): GroupCallLiveUi? =
        state.groupCallLiveByGroup[group.groupIdHex.lowercase()]

    private fun publishGroupCallUi() {
        val live = mutableMapOf<String, GroupCallLiveUi>()
        val summaries = mutableMapOf<String, String>()
        for ((groupHex, roster) in groupRosters) {
            if (roster.isLive) {
                live[groupHex] = GroupCallLiveUi(
                    groupHex, roster.groupCallIdHex, roster.participants.toList(), roster.starterMemberHex,
                    roster.participants.size >= GroupCalls.MAX_PARTICIPANTS,
                )
            }
            roster.summaryLine()?.let { summaries[groupHex] = it }
        }
        host.update { it.copy(groupCallLiveByGroup = live, groupCallSummaries = summaries) }
        updateGroupCallTiles()
    }

    private fun updateGroupCallTiles() {
        val meHex = host.identity()?.memberHex()?.lowercase()
        if (!state.inGroupCall || meHex == null) {
            if (state.groupCallTiles.isNotEmpty()) host.update { it.copy(groupCallTiles = emptyList()) }
            return
        }
        val roster = myGroupCallGroupHex?.let { groupRosters[it.lowercase()] }
        val names = state.members.associate { it.pubkeyHex.lowercase() to it.username }
        val tiles = mutableListOf(GroupCallTileUi(meHex, "You", true, CallPhase.IN_CALL.name, false))
        val others = (roster?.participants ?: emptySet()).filter { it != meHex }.sorted()
        for (peer in others) {
            val pair = groupPairs[peer]
            tiles.add(
                GroupCallTileUi(
                    peer, names[peer] ?: "Family member", false,
                    pair?.machine?.snapshot?.phase?.name ?: "CONNECTING",
                    pair?.machine?.snapshot?.reconnecting ?: false,
                ),
            )
        }
        host.update { it.copy(groupCallTiles = tiles) }
    }

    private suspend fun postGroupCallNote(groupIdHex: String, kind: String, groupCallId: ByteArray, participantCount: Long = 0, durationSeconds: Long = 0, media: String = ""): GroupCallNote? {
        val id = host.signedIn()
        val now = System.currentTimeMillis() / 1000
        val envelope = GroupCalls.buildNoteEnvelope(
            id,
            GroupCallNote(Hex.decode(groupIdHex), groupCallId, kind, createdAt = now, participantCount = participantCount, durationSeconds = durationSeconds, media = media),
        )
        val record = GroupCallNote.parse(envelope.payloadCiphertext)
        withContext(Dispatchers.IO) { host.client().submitContent(id, envelope) }
        groupCallNotesSeen.add(noteKey(record))
        rosterFor(groupIdHex).apply(record)
        publishGroupCallUi()
        return record
    }

    private fun noteKey(note: GroupCallNote): String =
        "${Hex.encode(note.groupCallId)}|${note.kind}|${Hex.encode(note.actorMemberPubkey)}|${note.createdAt}"

    /** Fetch and replay group-call notes for every known group; drives banners, summaries and the mesh. */
    fun refreshGroupCallNotes() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            try {
                val fetched = withContext(Dispatchers.IO) {
                    host.client().contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_CALL_NOTE, 200)
                }
                var changed = false
                val fresh = mutableListOf<GroupCallNote>()
                for (row in fetched) {
                    val note = try { GroupCallNote.parse(row.envelope.payloadCiphertext) } catch (e: Exception) { continue }
                    if (!GroupCalls.verifyNote(note)) continue
                    if (!groupCallNotesSeen.add(noteKey(note))) continue
                    fresh.add(note)
                    changed = true
                }
                if (fresh.isNotEmpty()) {
                    val byGroup = fresh.groupBy { Hex.encode(it.groupId).lowercase() }
                    for ((groupHex, notes) in byGroup) {
                        val roster = rosterFor(groupHex)
                        GroupCalls.sortNotes(notes).forEach { roster.apply(it) }
                    }
                }
                if (changed) publishGroupCallUi()
                // The starter ending the call (or the last leave) ends it for me too.
                followRoster()
            } catch (e: Exception) { /* next poll retries; banners are best-effort while open */ }
        }
    }

    /** Ends my part in a call that is over; otherwise connects me to whoever is in it now. */
    internal fun followRoster() {
        val myGroup = myGroupCallGroupHex
        if (state.inGroupCall && myGroup != null) {
            val roster = groupRosters[myGroup.lowercase()]
            if (roster != null && (roster.ended || !roster.isLive)) teardownGroupCallLocal()
            else if (roster != null) reconcileGroupMesh()
        }
    }

    internal fun tick(now: Long) {
        groupPairs.values.forEach { pair -> try { pair.machine.tick(now) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: pair tick failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    /** This family goes off screen. */
    internal fun stop() {
        teardownGroupCallLocal(); groupRosters.clear(); groupCallNotesSeen.clear(); groupPairIds.clear()
    }

    /** Start a group call in [group]: posts the started note (the roster anchor), then waits in the grid. */
    fun startGroupCall(group: NodeGroup) {
        if (!phone.canCall) return
        if (state.inGroupCall) { host.update { it.copy(groupCallError = "You are already in a group call.") }; return }
        if (phone.hasOneToOneCall) {
            host.update { it.copy(groupCallError = "Finish your current call before starting a group call.") }; return
        }
        val roster = rosterFor(group.groupIdHex)
        if (roster.isLive) { joinGroupCall(group); return }
        host.update { it.copy(groupCallError = null) }
        host.request(
            failing = { e ->
                android.util.Log.e(CALL_LOG_TAG, "group call start failed: ${HumanError.detail(e)}", e); host.update { it.copy(groupCallError = HumanError.forThrowable(e)) }
            },
        ) { id ->
            groupCallRelayServers = relay.fetchRelayServers()
            val callId = GroupCalls.newGroupCallId()
            postGroupCallNote(group.groupIdHex, GroupCalls.KIND_STARTED, callId, media = GroupCalls.MEDIA_VOICE)
            // The lobby lets go of the sound before the call takes it.
            phone.leaveLobbies("group")
            myGroupCallGroupHex = group.groupIdHex.lowercase()
            groupPairEndedPeers.clear()
            host.update { it.copy(inGroupCall = true, groupCallGroupIdHex = group.groupIdHex.lowercase(), callSpeakerOn = true, callCameraOn = false, groupCallMinimized = false) }
            publishGroupCallUi()
            reconcileGroupMesh()
        }
    }

    /** Join the live group call in [group]; at the 6-person cap this explains plainly instead. */
    fun joinGroupCall(group: NodeGroup) {
        if (state.inGroupCall) return
        if (phone.hasOneToOneCall) {
            host.update { it.copy(groupCallError = "Finish your current call before joining a group call.") }; return
        }
        host.update { it.copy(groupCallError = null) }
        host.request(
            failing = { e ->
                android.util.Log.e(CALL_LOG_TAG, "group call join failed: ${HumanError.detail(e)}", e); host.update { it.copy(groupCallError = HumanError.forThrowable(e)) }
            },
        ) { id ->
            // Non-terminal: notes refresh retries on the call poll; joining proceeds on the roster read below.
            try { refreshGroupCallNotesSuspending() } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "group call: refreshing call notes on join failed, will retry on poll: ${e.message}") }
            val roster = rosterFor(group.groupIdHex)
            when (roster.joinCheck(id.memberHex())) {
                GroupCallJoinCheck.FULL -> { host.update { it.copy(groupCallError = GroupCalls.FULL_MESSAGE) }; return@request }
                GroupCallJoinCheck.ENDED -> { host.update { it.copy(groupCallError = "That group call has ended.") }; return@request }
                GroupCallJoinCheck.NOT_LIVE -> { host.update { it.copy(groupCallError = "That group call is no longer going on.") }; return@request }
                GroupCallJoinCheck.JOINABLE ->
                    postGroupCallNote(group.groupIdHex, GroupCalls.KIND_JOINED, Hex.decode(roster.groupCallIdHex))
                GroupCallJoinCheck.ALREADY_IN -> Unit
            }
            groupCallRelayServers = relay.fetchRelayServers()
            // The lobby lets go of the sound before the call takes it.
            phone.leaveLobbies("group")
            myGroupCallGroupHex = group.groupIdHex.lowercase()
            groupPairEndedPeers.clear()
            host.update { it.copy(inGroupCall = true, groupCallGroupIdHex = group.groupIdHex.lowercase(), callSpeakerOn = true, callCameraOn = false, groupCallMinimized = false) }
            publishGroupCallUi()
            reconcileGroupMesh()
        }
    }

    internal suspend fun refreshGroupCallNotesSuspending() {
        val id = host.identity() ?: return
        val fetched = withContext(Dispatchers.IO) {
            host.client().contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_CALL_NOTE, 200)
        }
        val fresh = mutableListOf<GroupCallNote>()
        for (row in fetched) {
            val note = try { GroupCallNote.parse(row.envelope.payloadCiphertext) } catch (e: Exception) { continue }
            if (!GroupCalls.verifyNote(note)) continue
            if (!groupCallNotesSeen.add(noteKey(note))) continue
            fresh.add(note)
        }
        for ((groupHex, notes) in fresh.groupBy { Hex.encode(it.groupId).lowercase() }) {
            val roster = rosterFor(groupHex)
            GroupCalls.sortNotes(notes).forEach { roster.apply(it) }
        }
        if (fresh.isNotEmpty()) publishGroupCallUi()
    }

    /**
     * Leave the group call. The starter leaving ends the call for
     * everyone (posts `ended`); anyone else posts `left`, and the last
     * person out also posts `ended` so the room keeps the summary.
     */
    fun leaveGroupCall() {
        val groupHex: String? = myGroupCallGroupHex
        if (groupHex == null) {
            teardownGroupCallLocal()
            return
        }
        val roster = groupRosters[groupHex]
        val meHex = host.identity()?.memberHex()?.lowercase()
        host.scope.launch {
            try {
                if (roster != null && meHex != null && roster.groupCallIdHex.isNotEmpty()) {
                    val callId = Hex.decode(roster.groupCallIdHex)
                    val now = System.currentTimeMillis() / 1000
                    val duration = roster.endedNoteDuration(now)
                    when {
                        roster.starterMemberHex == meHex ->
                            postGroupCallNote(groupHex, GroupCalls.KIND_ENDED, callId, roster.peakParticipants.toLong(), duration)
                        roster.participants.size <= 1 -> {
                            postGroupCallNote(groupHex, GroupCalls.KIND_LEFT, callId)
                            postGroupCallNote(groupHex, GroupCalls.KIND_ENDED, callId, roster.peakParticipants.toLong(), duration)
                        }
                        else -> postGroupCallNote(groupHex, GroupCalls.KIND_LEFT, callId)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w(CALL_LOG_TAG, "group call leave note failed: ${e.message}")
            } finally {
                teardownGroupCallLocal()
            }
        }
    }

    internal fun teardownGroupCallLocal() {
        val pairs = groupPairs.values.toList()
        groupPairs.clear()
        groupPairPeerByCallId.clear()
        for (pair in pairs) {
            // Teardown guards: leaving must end every pair locally even if
            // one machine/engine throws; failures are logged per pair.
            try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending pair on leave failed peer=${pair.peerMemberHex}: ${e.message}", e) }
            try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing pair engine on leave failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        }
        myGroupCallGroupHex = null
        groupPairEndedPeers.clear()
        groupCallRelayServers = emptyList()
        host.update { it.copy(inGroupCall = false, groupCallGroupIdHex = "", groupCallTiles = emptyList(), callMuted = false, callCameraOn = true, groupCallMinimized = false) }
        publishGroupCallUi()
    }

    /** Connect/disconnect pair machines so my pairs match the roster: joining connects to everyone in the call. */
    private fun reconcileGroupMesh() {
        val me = host.identity() ?: return
        if (!state.inGroupCall) return
        val groupHex = myGroupCallGroupHex ?: return
        val roster = groupRosters[groupHex] ?: return
        if (!roster.isLive || !roster.participants.contains(me.memberHex().lowercase())) return
        val desired = GroupCallMesh.desiredPairs(me.memberHex(), roster.groupCallIdHex, roster.participants)
            .filter { it.peerMemberHex !in groupPairEndedPeers }
        // Every desired pair id is a known group pair: never let it ring the 1:1 machine.
        for (plan in desired) groupPairIds.add(plan.pairCallIdHex.lowercase())
        val diff = GroupCallMesh.diff(desired, groupPairs.keys)
        for (peerHex in diff.toDisconnect) disconnectGroupPair(peerHex)
        for (plan in diff.toConnect) connectGroupPair(groupHex, plan)
        updateGroupCallTiles()
    }

    /**
     * The one group-pair terminal-failure surface: the pair machine (session
     * owner) ends via [CallStateMachine.endCall] — its `onCallEnded` removes
     * the pair and closes the engine — and the UI renders [UiState.groupCallError].
     * Engine async `onMediaFailure` and synchronous remote-SDP throws both
     * route here; no pair call site invents its own error state.
     */
    private fun failGroupPair(pair: GroupPair, message: String) {
        android.util.Log.w(CALL_LOG_TAG, "group call media failure: $message")
        host.update { it.copy(groupCallError = message) }
        // The pair machine stays the owner of ending: endCall on an active
        // pair publishes IDLE and fires onCallEnded (pair removal + engine
        // close). A throw here is logged, not swallowed — the pair tile
        // refresh still runs so the UI never spins on a stale pair.
        try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending failed pair failed peer=${pair.peerMemberHex}: ${e.message}", e); updateGroupCallTiles() }
        if (groupPairs[pair.peerMemberHex] === pair) {
            // endCall on an active pair fires onCallEnded (removal above).
            // An INCOMING pair declines without onCallEnded and a
            // never-activated pair has nothing to end, so both still sit in
            // the map here: remove them through the same teardown owner
            // (disconnectGroupPair) and record the peer as ended so mesh
            // reconcile does not spin reconnecting a dead engine.
            groupPairEndedPeers.add(pair.peerMemberHex)
            disconnectGroupPair(pair.peerMemberHex)
        }
    }

    private fun disconnectGroupPair(peerHex: String) {
        val pair = groupPairs.remove(peerHex.lowercase()) ?: return
        groupPairPeerByCallId.entries.removeAll { it.value == peerHex.lowercase() }
        // Teardown guards: ending/closing a departing pair must never block
        // mesh reconcile; the engine logs per-step close failures itself.
        try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending departing pair failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing departing pair engine failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        updateGroupCallTiles()
    }

    private fun connectGroupPair(groupHex: String, plan: GroupCallMesh.PairPlan) {
        val me = host.identity() ?: return
        if (groupPairs.containsKey(plan.peerMemberHex)) return
        val machine = CallStateMachine(me.memberPubkey, me.devicePubkey, object : CallStateMachine.Listener {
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
                        android.util.Log.w(CALL_LOG_TAG, "group signal $kind failed: ${e.message}")
                    }
                }
            }
            override fun onIncomingCall(snapshot: CallSnapshot) {
                // Group calls never ring: a pair invite while I am in the
                // group call is answered straight away.
                val pair = groupPairs[plan.peerMemberHex] ?: return
                answerGroupPair(pair, snapshot.remoteSdp)
            }
            override fun onRemoteAnswer(sdp: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                try { pair.engine?.setRemoteAnswer(sdp) } catch (e: Exception) {
                    // Terminal SDP failure (synchronous throw): same single
                    // owner surface as engine onMediaFailure — failGroupPair.
                    android.util.Log.e(CALL_LOG_TAG, "group call: applying remote answer failed peer=${plan.peerMemberHex}: ${e.message}", e)
                    failGroupPair(pair, "Could not apply the other phone's call setup. Try again.")
                    return
                }
                flushGroupPairCandidates(pair)
            }
            override fun onRemoteCandidate(payloadJson: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                val engine = pair.engine
                if (engine == null) synchronized(pair.pendingCandidates) { pair.pendingCandidates.add(payloadJson) }
                // Non-terminal per candidate (see 1:1 onRemoteCandidate):
                // the engine logs candidate failures at its owner.
                else try { engine.addRemoteCandidate(payloadJson) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: adding remote ICE candidate failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {
                // No missed-call notes for group calls: the room summary is the record.
            }
            override fun onCallEnded(reason: String) {
                val pair = groupPairs.remove(plan.peerMemberHex) ?: return
                groupPairEndedPeers.add(plan.peerMemberHex)
                groupPairPeerByCallId.entries.removeAll { it.value == plan.peerMemberHex }
                // Teardown guard: the pair is already removed above; a close
                // failure is logged and never blocks tile refresh.
                try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing ended pair engine failed peer=${plan.peerMemberHex}: ${e.message}", e) }
                updateGroupCallTiles()
            }
            override fun onRequestRestart() {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                // Non-terminal per attempt (see 1:1 onRequestRestart): the
                // pair machine owns bounded restart retries and ending.
                try { pair.engine?.createRestartOffer() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: create restart offer failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onRemoteRestart(sdp: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                // Non-terminal per attempt for a synchronous throw (see 1:1
                // onRemoteRestart): async failures surface via failGroupPair.
                try { pair.engine?.setRemoteOfferAndAnswer(sdp) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: applying restart offer failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onSnapshot(snapshot: CallSnapshot) { updateGroupCallTiles() }
        }, logger = { msg -> android.util.Log.i(CALL_LOG_TAG, msg) })
        val pair = GroupPair(plan.peerMemberHex, "", machine)
        groupPairs[plan.peerMemberHex] = pair
        groupPairPeerByCallId[plan.pairCallIdHex.lowercase()] = plan.peerMemberHex
        updateGroupCallTiles()
        host.scope.launch {
            try {
                val deviceHex = withContext(Dispatchers.IO) {
                    host.client().groupShareRecipients(me, groupHex).devices
                        .firstOrNull { it.first.equals(plan.peerMemberHex, ignoreCase = true) }?.second
                }
                if (deviceHex == null) {
                    android.util.Log.w(CALL_LOG_TAG, "group call: no phone found for a participant; pair not started")
                    return@launch
                }
                pair.peerDeviceHex = deviceHex
                if (plan.iInitiate) {
                    val engine = newGroupPairEngine(pair) { sdp, isOffer ->
                        if (!isOffer) return@newGroupPairEngine
                        val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                        if (fp.isEmpty()) return@newGroupPairEngine
                        if (pair.machine.snapshot.phase == CallPhase.IDLE) {
                            pair.machine.startOutgoing(Hex.decode(plan.pairCallIdHex), Hex.decode(plan.peerMemberHex), Hex.decode(deviceHex), groupPairIsVideo, sdp, fp, System.currentTimeMillis() / 1000)
                        } else {
                            pair.machine.sendRestartOffer(sdp, fp, System.currentTimeMillis() / 1000)
                        }
                    }
                    pair.engine = engine
                    withContext(Dispatchers.Main) { engine.start(groupPairIsVideo, answering = false, iceServers = groupCallRelayServers) }
                    applyGroupCallToggles(pair)
                    engine.createOffer()
                }
                // Non-initiators wait for the pair invite and auto-answer it.
            } catch (e: Exception) {
                // Terminal pair setup failure: surface through the one
                // group-pair owner (failGroupPair) instead of stranding a
                // registered pair on a dead engine that reconcile never retries.
                android.util.Log.e(CALL_LOG_TAG, "group call: pair connect failed peer=${plan.peerMemberHex}: ${e.message}", e)
                failGroupPair(pair, "Could not start voice with someone in the group call.")
            }
        }
    }

    private fun answerGroupPair(pair: GroupPair, remoteSdp: String) {
        if (pair.engine != null || remoteSdp.isEmpty()) return
        host.scope.launch {
            try {
                val engine = newGroupPairEngine(pair) { sdp, isOffer ->
                    if (isOffer) return@newGroupPairEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) return@newGroupPairEngine
                    if (pair.machine.snapshot.phase == CallPhase.INCOMING) {
                        pair.machine.acceptIncoming(sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        pair.machine.sendRestartAnswer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                    flushGroupPairCandidates(pair)
                }
                pair.engine = engine
                withContext(Dispatchers.Main) { engine.start(groupPairIsVideo, answering = true, iceServers = groupCallRelayServers) }
                applyGroupCallToggles(pair)
                engine.setRemoteOfferAndAnswer(remoteSdp)
            } catch (e: Exception) {
                // Terminal pair answer failure: same single owner surface
                // (failGroupPair) — the ringing pair ends/declines and the
                // error renders instead of the pair spinning in INCOMING.
                android.util.Log.e(CALL_LOG_TAG, "group call: pair answer failed peer=${pair.peerMemberHex}: ${e.message}", e)
                failGroupPair(pair, "Could not answer voice with someone in the group call.")
            }
        }
    }

    private fun newGroupPairEngine(pair: GroupPair, onLocal: (sdp: String, isOffer: Boolean) -> Unit): WebRtcCallEngine {
        // Teardown guard: replacing a pair engine must not fail because the
        // old engine's close threw; the engine logs per-step failures.
        try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing replaced pair engine failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        val engine = WebRtcCallEngine(host.app, object : WebRtcCallEngine.Listener {
            override fun onLocalDescription(sdp: String, isOffer: Boolean) = onLocal(sdp, isOffer)
            override fun onLocalCandidate(payloadJson: String) { pair.machine.onLocalCandidate(payloadJson) }
            override fun onMediaConnected() { pair.machine.onMediaConnected(System.currentTimeMillis() / 1000) }
            override fun onMediaDisconnected() { pair.machine.onMediaDisconnected(System.currentTimeMillis() / 1000) }
            override fun onMediaFailed() { pair.machine.onMediaFailed(System.currentTimeMillis() / 1000) }
            override fun onMediaFailure(message: String) {
                failGroupPair(pair, message)
            }
        })
        pair.engine = engine
        return engine
    }

    private fun flushGroupPairCandidates(pair: GroupPair) {
        val engine = pair.engine ?: return
        val queued = synchronized(pair.pendingCandidates) { pair.pendingCandidates.toList().also { pair.pendingCandidates.clear() } }
        // Non-terminal per candidate (see 1:1 onRemoteCandidate): the engine
        // logs candidate failures at the peer-connection owner.
        queued.forEach { try { engine.addRemoteCandidate(it) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: adding queued remote ICE candidate failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    private fun applyGroupCallToggles(pair: GroupPair) {
        // Non-terminal: mute is re-applied on every toggle and engine start;
        // the engine logs track failures at its owner.
        try { pair.engine?.setMuted(state.callMuted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: applying mute to pair failed peer=${pair.peerMemberHex}: ${e.message}", e) }
    }

    /** Route one polled signal row to a group pair. True when it was a group-call signal. */
    internal fun routeGroupSignalRow(row: win.tinyweb.wire.CallSignalRow, nowSeconds: Long): Boolean {
        val callHex = row.callIdHex.lowercase()
        val peerHex = groupPairPeerByCallId[callHex]
        if (peerHex != null) {
            groupPairs[peerHex]?.machine?.onSignalRow(row, nowSeconds)
            return true
        }
        if (callHex !in groupPairIds) return false
        // First signal for a pair not yet built (for example the initiator's
        // invite landed before my roster poll): build the pair, then feed it.
        if (!state.inGroupCall) return true
        val groupHex = myGroupCallGroupHex ?: return true
        val roster = groupRosters[groupHex] ?: return true
        val meHex = host.identity()?.memberHex() ?: return true
        val plan = GroupCallMesh.desiredPairs(meHex, roster.groupCallIdHex, roster.participants)
            .firstOrNull { it.pairCallIdHex.equals(callHex, ignoreCase = true) } ?: return true
        connectGroupPair(groupHex, plan)
        groupPairs[plan.peerMemberHex]?.let { pair ->
            if (pair.peerDeviceHex.isEmpty()) pair.peerDeviceHex = row.fromDeviceHex
            pair.machine.onSignalRow(row, nowSeconds)
        }
        return true
    }

    /** Mute for the group call: flips my audio track on every pair; remote audio is never degraded. */
    fun setGroupCallMuted(muted: Boolean) {
        host.update { it.copy(callMuted = muted) }
        // Non-terminal per pair: engines log track failures at their owner;
        // one pair must not block muting the rest.
        groupPairs.values.forEach { pair -> try { pair.engine?.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: setting mute=$muted failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    fun setGroupCallCameraOn(on: Boolean) {
        host.update { it.copy(callCameraOn = on) }
        // Non-terminal per pair, same ownership as setGroupCallMuted above.
        groupPairs.values.forEach { pair -> try { pair.engine?.setCameraOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: setting camera on=$on failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    fun bindGroupCallRemoteRenderer(memberHex: String, renderer: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal: a failed attach leaves that tile audio-only; the UI
        // rebinds when the pair engine appears.
        try { groupPairs[memberHex.lowercase()]?.engine?.setRemoteRenderer(renderer) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: binding remote renderer failed peer=${memberHex.lowercase()}: ${e.message}", e) }
    }

    fun bindGroupCallLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer?) {
        // One local preview, bound to the first pair engine that has local video.
        // Non-terminal: a failed attach loses only the preview; rebinds retry.
        try { groupPairs.values.firstOrNull()?.engine?.setLocalRenderer(renderer) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: binding local renderer failed: ${e.message}", e) }
    }

    fun groupCallEglContext(): org.webrtc.EglBase.Context? =
        groupPairs.values.firstOrNull { it.engine != null }?.engine?.eglContext

    fun clearGroupCallError() = host.update { it.copy(groupCallError = null) }

    fun setGroupCallMinimized(minimized: Boolean) = host.update { it.copy(groupCallMinimized = minimized) }
}
