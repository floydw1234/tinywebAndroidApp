package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.CALL_LOG_TAG

/** The game room's standing voice lobby; it is not a call. */
class LobbyController internal constructor(private val host: FeatureHost, private val phone: CallsPhone, private val relay: RelayServers) {

    private val state: UiState get() = host.state.value

    private val lobbySession: LobbySession by lazy {
        LobbySession(
            appContext = host.app,
            scope = host.scope,
            clientProvider = { host.client() },
            identityProvider = { host.identity() },
            iceServersProvider = { relay.fetchRelayServers() },
            audioRouteProvider = { state.lobbyAudioRoute },
            onError = { message -> host.update { it.copy(lobbyError = message) } },
            // Out without asking: never shown as joined when the others can't hear us.
            onDropped = { message ->
                host.update { it.copy(inLobby = false, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE, lobbyError = message) }
            },
        )
    }

    /** Step into the standing voice lobby — not a call (iOS `joinGameRoomLobby`). */
    fun joinLobby() {
        if (state.inLobby) return
        if (state.inGroupCall) {
            host.update { it.copy(lobbyError = "Finish your group call before joining the voice lobby.") }
            return
        }
        if (phone.hasOneToOneCall) {
            host.update { it.copy(lobbyError = "Finish your current call before joining the voice lobby.") }
            return
        }
        val deviceHex = host.identity()?.deviceHex()?.lowercase() ?: ""
        val alreadyListed = state.lobbyOccupants.any { it.devicePubkey.equals(deviceHex, ignoreCase = true) }
        if (state.lobbyOccupants.size >= win.tinyweb.wire.Lobby.MAX_OCCUPANTS && !alreadyListed) {
            host.update { it.copy(lobbyError = "The voice lobby is full — it holds up to ${win.tinyweb.wire.Lobby.MAX_OCCUPANTS} people.") }
            return
        }
        host.update { it.copy(lobbyError = null) }
        host.scope.launch {
            try {
                lobbySession.join()
                host.update { it.copy(inLobby = true, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
                markLobbyJoinedOnce()
                refreshLobbyPresence()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "lobby join failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(lobbyError = HumanError.forThrowable(e)) }
            }
        }
    }

    /**
     * Auto-leave the lobby for a call (DECIDED Dec 10, 2026, and
     * Dec 20 for group calls):
     * when a call starts while lobby-joined, leave first with no
     * prompt, then proceed exactly as before. A failed 177 leave
     * is logged and never blocks the call.
     */
    internal suspend fun leaveLobbyForCall(callLabel: String) {
        if (!state.inLobby) return
        try {
            lobbySession.leave()
            android.util.Log.i(CALL_LOG_TAG, "lobby: auto-left game-room lobby for $callLabel call")
        } catch (e: Exception) {
            android.util.Log.e(CALL_LOG_TAG, "lobby: auto-leave for $callLabel call failed, proceeding with call: ${e.message}", e)
        } finally {
            host.update { it.copy(inLobby = false, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
        }
    }

    /** Leave the voice lobby: posts the 177 leave record and tears down the mesh. */
    fun leaveLobby() {
        host.scope.launch {
            // Teardown guard: leaving must reset lobby UI state even if
            // leave() throws past its own record-failure handling. The
            // failure is logged; LobbySession surfaces record failures via
            // lobbyError at its owner before any throw escapes.
            try { lobbySession.leave() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: leave failed: ${e.message}", e) }
            host.update { it.copy(inLobby = false, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
            refreshLobbyPresence()
        }
    }

    fun setLobbyMuted(muted: Boolean) {
        host.update { it.copy(lobbyMuted = muted) }
        // Non-terminal: LobbySession logs per-peer failures at its owner;
        // mute re-applies on the next toggle. This guard never surfaces a
        // second lobby error for a toggle.
        try { lobbySession.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: setting mute=$muted failed: ${e.message}", e) }
    }

    /** Who is in the game-room voice lobby right now; drives the occupant line and, while joined, the mesh. */
    fun refreshLobbyPresence() {
        host.scope.launch {
            try { refreshLobbyPresenceSuspending() } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e) }
        }
    }

    internal suspend fun refreshLobbyPresenceSuspending() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        // The visit this list is asked for: one from before stepping out
        // and back in says nothing about now.
        val visit = lobbySession.visit
        try {
            val occupants = withContext(Dispatchers.IO) { host.client().getLobbyPresence(id) }
            host.update { it.copy(lobbyOccupants = occupants) }
            if (state.inLobby) lobbySession.poll(occupants, visit)
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) {
            android.util.Log.w(CALL_LOG_TAG, "lobby presence fetch failed: ${e.message}")
            if (state.inLobby) host.update { it.copy(lobbyError = HumanError.forThrowable(e)) }
        }
    }

    /** Change where lobby audio plays; applies to every live lobby engine at once. */
    fun setLobbyAudioRoute(route: CallAudioPolicy.LobbyAudioRoute) {
        host.update { it.copy(lobbyAudioRoute = route) }
        // Non-terminal: route re-applies on the next change/engine start;
        // LobbySession logs per-peer failures at its owner.
        try { lobbySession.setAudioRoute(route) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: setting audio route=$route failed: ${e.message}", e) }
    }

    /**
     * The lobby explanation hides once a join actually lands
     * (iOS `hasJoinedLobbyOnce`, set only after a join succeeds):
     * remembered per family on this device.
     */
    private fun markLobbyJoinedOnce() {
        if (host.family()?.hasJoinedLobbyOnce == true) return
        host.updateFamily { it.copy(hasJoinedLobbyOnce = true) }
    }

    /** This family goes off screen. */
    internal fun stop() {
        if (lobbySession.isJoined) {
            // Said on the phone's own time: this family may be on its way out.
            phone.scope.launch { try { lobbySession.leave() } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "lobby: leave failed: ${e.message}") } }
        }
    }
}
