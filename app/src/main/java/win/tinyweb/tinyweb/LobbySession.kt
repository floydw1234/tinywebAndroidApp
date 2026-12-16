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
) {
    var isJoined: Boolean = false
        private set
    var isMuted: Boolean = false
        private set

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
        val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_JOIN)
        withContext(Dispatchers.IO) { client.submitContent(identity, envelope) }
        joinedIdentity = identity
        joinedClient = client
        isJoined = true
        isMuted = false
        startHeartbeatLoop()
        Log.i(CALL_LOG_TAG, "lobby: joined game-room lobby")
    }

    suspend fun leave() {
        if (!isJoined) return
        isJoined = false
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
    suspend fun poll(occupants: List<NodeLobbyOccupant>) {
        if (!isJoined) return
        currentOccupants = occupants
        val myHex = myDeviceHex.lowercase()
        val wanted = occupants
            .map { it.devicePubkey.lowercase() }
            .filter { it != myHex }
            .distinct()
            .take(Lobby.MAX_OCCUPANTS - 1)
        for (deviceHex in wanted) {
            if (!peers.containsKey(deviceHex)) connect(deviceHex, asAnswerer = false)
        }
        for (deviceHex in peers.keys.toList()) {
            if (deviceHex !in wanted) disconnect(deviceHex)
        }
        ingestSignals()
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
        val identity = identityProvider() ?: return
        try {
            val envelope = LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_HEARTBEAT)
            withContext(Dispatchers.IO) { clientProvider().submitContent(identity, envelope) }
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: heartbeat failed: ${e.message}", e)
            onError("Could not keep the lobby presence fresh — check your connection.")
        }
    }

    private suspend fun ingestSignals() {
        val identity = identityProvider() ?: return
        val signals = try {
            withContext(Dispatchers.IO) { clientProvider().getLobbySignals(identity) }
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "lobby: signals fetch failed: ${e.message}", e)
            onError("Could not fetch lobby voice signals — check your connection.")
            return
        }
        for (signal in signals) {
            val key = signal.dedupeKey
            if (key in processedSignalKeys) continue
            if (!handle(signal)) continue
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
                if (!peers.containsKey(peerHex)) connect(peerHex, asAnswerer = true)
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
                try {
                    peer.engine?.setRemoteAnswer(signal.data)
                    peer.remoteSet = true
                    flushCandidates(peer)
                    true
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "lobby: remote answer failed: ${e.message}", e)
                    onError("Could not apply voice answer from someone in the lobby — they may be silent until it retries.")
                    false
                }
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
        val identity = identityProvider() ?: return
        val toMemberHex = currentOccupants.firstOrNull {
            it.devicePubkey.equals(toDeviceHex, ignoreCase = true)
        }?.memberPubkey?.takeIf { it.isNotEmpty() } ?: run {
            Log.e(CALL_LOG_TAG, "lobby: signal $kind skipped: unknown member for device $toDeviceHex")
            return
        }
        try {
            val envelope = LobbyRecords.buildSignalEnvelope(identity, toDeviceHex, toMemberHex, kind, data)
            withContext(Dispatchers.IO) { clientProvider().submitContent(identity, envelope) }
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
    }
}
