package win.tinyweb.tinyweb

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.Identity
import win.tinyweb.wire.Lobby
import win.tinyweb.wire.LobbyPairing
import win.tinyweb.wire.LobbyRecords
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeLobbyOccupant
import win.tinyweb.wire.NodeLobbySignal
import win.tinyweb.wire.TurnIceServer

/**
 * The game-room voice lobby: presence on 177, signaling on 178,
 * audio mesh via [WebRtcCallEngine] — mirroring iOS `LobbySession`.
 * Never touches the 1:1 call machine, group-call notes, missed-call
 * notes, or wake pushes. The lobby bar's speaker route and mute
 * drive these engines.
 */
class LobbySession(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val clientProvider: () -> NodeClient,
    private val identityProvider: () -> Identity?,
    private val iceServersProvider: suspend () -> List<TurnIceServer>,
    private val audioRouteProvider: () -> CallAudioPolicy.LobbyAudioRoute,
    private val onError: (String) -> Unit,
    /** No longer in the lobby, though nobody asked to leave. */
    private val onDropped: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    var isJoined: Boolean = false
        private set
    var isMuted: Boolean = false
        private set
    /**
     * Counts each time this phone steps in or out (iOS `visit`). An
     * occupant list asked for during an earlier visit says nothing
     * about this one.
     */
    var visit: Int = 0
        private set
    private val standing = LobbyStanding()
    private val joinTimes = LobbyJoinTimes()
    private var isPolling = false
    /** The newest list that came in while a poll was under way, run next. */
    private var nextList: List<NodeLobbyOccupant>? = null

    private class Peer(
        val deviceHex: String,
        var engine: WebRtcCallEngine? = null,
        val pendingCandidates: MutableList<String> = mutableListOf(),
        var remoteSet: Boolean = false,
    )

    private val peers = mutableMapOf<String, Peer>()
    private val processedSignalKeys = LinkedHashSet<String>()
    private var heartbeatJob: Job? = null
    private var myDeviceHex: String = ""
    private var currentOccupants: List<NodeLobbyOccupant> = emptyList()
    private var iceServers: List<TurnIceServer> = emptyList()
    // Identity/client captured at join: leave always goes to the box
    // actually joined, even if the active family switched first
    // (FamilyStateManifest active-change clear).
    private var joinedIdentity: Identity? = null
    private var joinedClient: NodeClient? = null

    suspend fun join() {
        if (isJoined) return
        val identity = identityProvider() ?: throw IllegalStateException("Not ready to join the lobby.")
        val client = clientProvider()
        myDeviceHex = identity.deviceHex().lowercase()
        iceServers = iceServersProvider()
        visit += 1
        standing.reset()
        enter(client, identity)
        joinedIdentity = identity
        joinedClient = client
        isJoined = true
        isMuted = false
        startHeartbeatLoop()
        Log.i(CALL_LOG_TAG, "lobby: joined game-room lobby")
    }

    /**
     * Tells the box we are stepping in. Whatever signals it still holds
     * for this phone belong to an earlier visit, perhaps before the app
     * was closed: answering them would connect to nobody.
     */
    private suspend fun enter(client: NodeClient, identity: Identity) {
        val old = withContext(Dispatchers.IO) { client.getLobbySignals(identity) }
        val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_JOIN)
        withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
        processedSignalKeys.clear()
        old.takeLast(MAX_PROCESSED_SIGNAL_KEYS).forEach { processedSignalKeys.add(it.dedupeKey) }
        standing.heard(now())
    }

    suspend fun leave() {
        if (!isJoined) return
        isJoined = false
        visit += 1
        standing.reset()
        joinTimes.clear()
        heartbeatJob?.cancel(); heartbeatJob = null
        val identity = joinedIdentity
        val client = joinedClient
        joinedIdentity = null
        joinedClient = null
        if (identity != null && client != null) {
            try {
                val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_LEAVE)
                withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
            } catch (e: Exception) {
                Log.e(CALL_LOG_TAG, "lobby: leave record failed: ${e.message}", e)
                onError("Could not tell the lobby you left — check your connection.")
            }
        }
        // Mesh teardown runs even when the 177 leave failed above:
        // a failed leave must never strand local lobby peers.
        tearDownPeers()
        processedSignalKeys.clear()
        currentOccupants = emptyList()
        iceServers = emptyList()
        Log.i(CALL_LOG_TAG, "lobby: left game-room lobby")
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        // Non-terminal per peer: the engine logs track failures at its
        // owner, mute re-applies on the next toggle/engine start, and one
        // peer must not block muting the rest. No lobbyError for a toggle.
        peers.values.forEach { peer -> try { peer.engine?.setMuted(muted) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: setting mute=$muted failed peer=${peer.deviceHex}: ${e.message}", e) } }
    }

    fun setAudioRoute(route: CallAudioPolicy.LobbyAudioRoute) {
        // Non-terminal per peer, same ownership as setMuted above.
        peers.values.forEach { peer -> try { peer.engine?.setLobbyAudioRoute(route) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: setting audio route=$route failed peer=${peer.deviceHex}: ${e.message}", e) } }
    }

    /** Pull mesh sync + signals for the latest occupant list (iOS `poll`). Called on the 3 s game poll while joined. */
    suspend fun poll(occupants: List<NodeLobbyOccupant>, asked: Int = visit) {
        if (!isJoined || asked != visit) return
        if (isPolling) {
            // A poll is under way (it waits on the box part of the time). The
            // newer list is not dropped: it runs as soon as that one ends.
            nextList = occupants
            return
        }
        isPolling = true
        try {
            var list: List<NodeLobbyOccupant>? = occupants
            while (list != null && isJoined && visit == asked) {
                nextList = null
                pollOnce(list)
                list = nextList
            }
        } finally {
            isPolling = false
            nextList = null
        }
    }

    private suspend fun pollOnce(occupants: List<NodeLobbyOccupant>) {
        val myHex = myDeviceHex.lowercase()
        val listed = occupants.any { it.devicePubkey.equals(myHex, ignoreCase = true) }
        when (standing.listed(listed)) {
            LobbyStanding.Step.DROP -> { drop(DROPPED_MESSAGE); return }
            LobbyStanding.Step.COME_BACK -> { comeBack(); return }
            LobbyStanding.Step.STAY -> {}
        }
        currentOccupants = occupants
        val others = occupants
            .filter { !it.devicePubkey.equals(myHex, ignoreCase = true) }
            .distinctBy { it.devicePubkey.lowercase() }
            .take(Lobby.MAX_OCCUPANTS - 1)
        val wanted = others.map { it.devicePubkey.lowercase() }
        for (other in others) {
            val peerHex = other.devicePubkey.lowercase()
            // They stepped in again since we connected: their app
            // restarted, and the voice we hold reaches nobody.
            if (joinTimes.startOver(myHex, peerHex, other.action, other.ts, peers[peerHex]?.engine != null)) {
                Log.i(CALL_LOG_TAG, "lobby: $peerHex stepped in again; starting voice over")
                disconnect(peerHex)
            }
        }
        for (deviceHex in wanted) {
            if (peers[deviceHex]?.engine == null) connect(deviceHex, asAnswerer = false)
        }
        for (deviceHex in peers.keys.toList()) {
            if (deviceHex !in wanted) { disconnect(deviceHex); joinTimes.forget(deviceHex) }
        }
        ingestSignals()
    }

    /**
     * The box no longer lists us (the phone slept, or the box lost
     * touch), so everyone here has hung up on us. Step in once more;
     * if that doesn't take, say so (iOS `comeBack`).
     */
    private suspend fun comeBack() {
        val identity = joinedIdentity ?: return
        val client = joinedClient ?: return
        tearDownPeers()
        joinTimes.clear()
        visit += 1
        val mine = visit
        try {
            enter(client, identity)
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: could not step back into the lobby: ${e.message}", e)
            if (visit == mine) drop(DROPPED_MESSAGE)
            return
        }
        if (visit != mine) {
            // Left while the box was answering: the leave went out
            // before our join, so say goodbye once more.
            sayGoodbye(client, identity)
            return
        }
        Log.i(CALL_LOG_TAG, "lobby: stepped back into the game-room lobby")
    }

    /**
     * Out, and the person is told: the lobby never shows someone as in
     * it when the others can't hear them (iOS `drop`).
     */
    private fun drop(message: String) {
        if (!isJoined) return
        isJoined = false
        visit += 1
        heartbeatJob?.cancel(); heartbeatJob = null
        val identity = joinedIdentity
        val client = joinedClient
        joinedIdentity = null
        joinedClient = null
        tearDownPeers()
        joinTimes.clear()
        standing.reset()
        processedSignalKeys.clear()
        currentOccupants = emptyList()
        iceServers = emptyList()
        Log.e(CALL_LOG_TAG, "lobby: dropped from the game-room lobby")
        onDropped(message)
        if (identity != null && client != null) scope.launch { sayGoodbye(client, identity) }
    }

    /** A leave record after we are already out: a failure is logged, never shown over the reason we left. */
    private suspend fun sayGoodbye(client: NodeClient, identity: Identity) {
        try {
            val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_LEAVE)
            withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: goodbye leave record failed: ${e.message}", e)
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isJoined) {
                delay(Lobby.HEARTBEAT_INTERVAL_SECONDS * 1000L)
                if (!isJoined) break
                sendHeartbeat()
            }
        }
    }

    private suspend fun sendHeartbeat() {
        // To the box joined, as the one that joined.
        val identity = joinedIdentity ?: return
        val client = joinedClient ?: return
        val mine = visit
        try {
            val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_HEARTBEAT)
            withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
            if (visit == mine) standing.heard(now())
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: heartbeat failed: ${e.message}", e)
            if (visit != mine) return
            // Unheard for a whole presence lifetime: the box no longer
            // lists us, so the others have hung up.
            if (standing.heartbeatFailedDrops(now())) {
                drop(DROPPED_MESSAGE)
            } else {
                onError("Could not keep the lobby presence fresh — check your connection.")
            }
        }
    }

    private suspend fun ingestSignals() {
        val identity = joinedIdentity ?: return
        val client = joinedClient ?: return
        val signals = try {
            withContext(Dispatchers.IO) { client.getLobbySignals(identity) }
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: signals fetch failed: ${e.message}", e)
            onError("Could not fetch lobby voice signals — check your connection.")
            return
        }
        val fresh = signals.filter { it.dedupeKey !in processedSignalKeys }
        // Offers and answers first: the box orders one second's signals
        // by chance, and a candidate belongs to the offer beside it.
        val ordered = fresh.filter { it.kind != Lobby.KIND_ICE } + fresh.filter { it.kind == Lobby.KIND_ICE }
        for (signal in ordered) {
            if (!isJoined) return
            val key = signal.dedupeKey
            // Only someone's latest offer is still waiting for them.
            val replaced = signal.kind == Lobby.KIND_OFFER && fresh.lastOrNull {
                it.kind == Lobby.KIND_OFFER && it.fromDevicePubkey.equals(signal.fromDevicePubkey, ignoreCase = true)
            }?.dedupeKey != key
            if (!replaced && !handle(signal)) continue
            processedSignalKeys.add(key)
            while (processedSignalKeys.size > MAX_PROCESSED_SIGNAL_KEYS) {
                processedSignalKeys.remove(processedSignalKeys.first())
            }
        }
    }

    /** True when the signal is done with; false allows a re-delivery to retry it (iOS `handle`). */
    private suspend fun handle(signal: NodeLobbySignal): Boolean {
        val peerHex = signal.fromDevicePubkey.lowercase()
        return when (signal.kind) {
            Lobby.KIND_OFFER -> {
                if (signal.data.isEmpty()) return true
                // One offer per voice: another means they started over.
                if (peers[peerHex]?.remoteSet == true) disconnect(peerHex)
                // A shell holding early candidates has no engine yet.
                if (peers[peerHex]?.engine == null) connect(peerHex, asAnswerer = true)
                val peer = peers[peerHex] ?: return true
                try {
                    peer.engine?.setRemoteOfferAndAnswer(signal.data)
                    peer.remoteSet = true
                    true
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "lobby: answer failed: ${e.message}", e)
                    onError("Could not answer voice from someone in the lobby.")
                    false
                }
            }
            Lobby.KIND_ANSWER -> {
                if (signal.data.isEmpty()) return true
                val peer = peers[peerHex] ?: return true
                if (peer.remoteSet) {
                    // Already answered: they started over. So do we, and
                    // the next poll makes them a new offer.
                    disconnect(peerHex)
                    return true
                }
                try {
                    peer.engine?.setRemoteAnswer(signal.data)
                    peer.remoteSet = true
                    flushCandidates(peer)
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "lobby: remote answer failed: ${e.message}", e)
                    onError("Could not apply voice answer from someone in the lobby — they may be silent until it retries.")
                    // A dead voice is hung up so the next poll offers afresh.
                    disconnect(peerHex)
                }
                true
            }
            Lobby.KIND_ICE -> {
                if (signal.data.isEmpty()) return true
                val peer = peers[peerHex]
                val engine = peer?.engine
                if (engine != null && peer.remoteSet) {
                    // Non-terminal per candidate: the engine logs candidate
                    // failures at its owner and other candidates continue;
                    // marking the signal processed below is correct because
                    // re-delivery of this one candidate would fail the same
                    // way. Terminal ICE failure surfaces via onMediaFailed.
                    try { engine.addRemoteCandidate(signal.data) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: adding remote ICE candidate failed peer=$peerHex: ${e.message}", e) }
                } else if (peer != null) {
                    synchronized(peer.pendingCandidates) { peer.pendingCandidates.add(signal.data) }
                } else {
                    // Candidate arrived before its peer was connected: queue it on a fresh peer shell.
                    val fresh = Peer(peerHex)
                    synchronized(fresh.pendingCandidates) { fresh.pendingCandidates.add(signal.data) }
                    peers[peerHex] = fresh
                }
                true
            }
            else -> true
        }
    }

    private fun connect(deviceHex: String, asAnswerer: Boolean) {
        val peerHex = deviceHex.lowercase()
        val existing = peers[peerHex]
        if (existing?.engine != null) return
        val peer = existing ?: Peer(peerHex).also { peers[peerHex] = it }
        val engine = WebRtcCallEngine(appContext, object : WebRtcCallEngine.Listener {
            override fun onLocalDescription(sdp: String, isOffer: Boolean) {
                scope.launch { sendSignal(peerHex, if (isOffer) Lobby.KIND_OFFER else Lobby.KIND_ANSWER, sdp) }
                if (!isOffer) flushCandidates(peer)
            }
            override fun onLocalCandidate(payloadJson: String) {
                scope.launch { sendSignal(peerHex, Lobby.KIND_ICE, payloadJson) }
            }
            override fun onMediaConnected() {}
            // Non-terminal: DISCONNECTED is transient — the peer may recover
            // to CONNECTED, or escalate to FAILED, which lands in
            // onMediaFailed below as the terminal lobby event. Lobby has no
            // reconnect-grace owner, so this is logged, never silent.
            override fun onMediaDisconnected() {
                Log.w(CALL_LOG_TAG, "lobby: media disconnected (non-terminal, ICE DISCONNECTED may recover) peer=$peerHex")
            }
            // Terminal at the lobby owner: PeerConnectionState.FAILED (and
            // CLOSED) arrives here, not via onMediaFailure. Surface through
            // the existing lobby error and tear down via disconnect() — the
            // existing teardown owner — so poll() recreates the peer instead
            // of connect() early-returning on the dead engine forever.
            override fun onMediaFailed() {
                Log.e(CALL_LOG_TAG, "lobby: media failed (ICE FAILED) peer=$peerHex")
                onError("Lobby voice hit a problem — you may not hear everyone.")
                disconnect(peerHex)
            }
            override fun onMediaFailure(message: String) {
                Log.w(CALL_LOG_TAG, "lobby: media failure: $message")
                onError("Lobby voice hit a problem — you may not hear everyone.")
            }
        })
        peer.engine = engine
        try {
            engine.start(video = false, answering = asAnswerer, iceServers = iceServers, lobbyRoute = audioRouteProvider())
            engine.setMuted(isMuted)
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: engine start failed: ${e.message}", e)
            onError("Could not start voice with someone in the lobby.")
            peers.remove(peerHex)
            return
        }
        if (!asAnswerer && LobbyPairing.isOfferer(myDeviceHex, peerHex)) {
            try { engine.createOffer() } catch (e: Exception) {
                Log.e(CALL_LOG_TAG, "lobby: offer failed: ${e.message}", e)
                onError("Could not start voice with someone in the lobby.")
                disconnect(peerHex)
            }
        }
    }

    private fun disconnect(deviceHex: String) {
        val peer = peers.remove(deviceHex.lowercase()) ?: return
        // Teardown guard: the peer is already removed; a close failure is
        // logged and never blocks mesh sync. The engine logs per-step
        // close failures at its owner.
        try { peer.engine?.close() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: closing departing peer engine failed peer=${peer.deviceHex}: ${e.message}", e) }
    }

    private fun flushCandidates(peer: Peer) {
        val engine = peer.engine ?: return
        val queued = synchronized(peer.pendingCandidates) { peer.pendingCandidates.toList().also { peer.pendingCandidates.clear() } }
        // Non-terminal per candidate (see KIND_ICE handling): the engine
        // logs candidate failures at its owner; terminal failure surfaces
        // via onMediaFailure/onMediaFailed/onError, never from one queued candidate.
        queued.forEach { json -> try { engine.addRemoteCandidate(json) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: adding queued remote ICE candidate failed peer=${peer.deviceHex}: ${e.message}", e) } }
    }

    private suspend fun sendSignal(toDeviceHex: String, kind: String, data: String) {
        val identity = joinedIdentity ?: return
        val client = joinedClient ?: return
        val toMemberHex = currentOccupants.firstOrNull {
            it.devicePubkey.equals(toDeviceHex, ignoreCase = true)
        }?.memberPubkey?.takeIf { it.isNotEmpty() } ?: run {
            Log.e(CALL_LOG_TAG, "lobby: signal $kind skipped: unknown member for device $toDeviceHex")
            return
        }
        try {
            val envelope = LobbyRecords.buildSignalEnvelope(identity, toDeviceHex, toMemberHex, kind, data)
            withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: signal $kind submit failed: ${e.message}", e)
            onError("Voice signaling to the lobby failed — you may not hear everyone.")
        }
    }

    private fun tearDownPeers() {
        val all = peers.values.toList()
        peers.clear()
        // Teardown guard (see disconnect): every peer close is attempted
        // and failures are logged per peer; leave() must never strand peers.
        all.forEach { peer -> try { peer.engine?.close() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "lobby: closing peer engine on leave failed peer=${peer.deviceHex}: ${e.message}", e) } }
    }

    companion object {
        const val MAX_PROCESSED_SIGNAL_KEYS: Int = 512
        const val DROPPED_MESSAGE: String = "You dropped out of the voice lobby. Tap Join to go back in."
    }
}
