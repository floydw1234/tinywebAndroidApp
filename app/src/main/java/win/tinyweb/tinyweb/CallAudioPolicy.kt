package win.tinyweb.tinyweb

/**
 * The decisions the call audio path makes, kept free of Android/WebRTC
 * objects so they can be pinned by unit tests (CallAudioPolicyTest).
 * [WebRtcCallEngine] applies them to the real AudioManager and tracks.
 */
object CallAudioPolicy {
    /** A call never starts muted; the Mute toggle is the only thing that mutes. */
    const val DEFAULT_MUTED: Boolean = false

    /** The person at the other end is always audible; mute is local-only. */
    const val REMOTE_AUDIO_ENABLED: Boolean = true
    const val REMOTE_AUDIO_VOLUME: Double = 1.0

    /** Video calls are watched away from the ear, so the speaker starts on. */
    fun speakerOnByDefault(isVideo: Boolean): Boolean = isVideo

    /** Where lobby audio can go. The lobby is a room, not a handset call. */
    enum class LobbyAudioRoute { SPEAKER, EARPIECE, BLUETOOTH }

    /** The lobby defaults to the speaker: the phone sits on the table while people play. */
    val LOBBY_DEFAULT_ROUTE: LobbyAudioRoute = LobbyAudioRoute.SPEAKER

    /** Plain label for a lobby route, as shown in the route selector. */
    fun lobbyRouteLabel(route: LobbyAudioRoute): String = when (route) {
        LobbyAudioRoute.SPEAKER -> "Speaker"
        LobbyAudioRoute.EARPIECE -> "Handset"
        LobbyAudioRoute.BLUETOOTH -> "Bluetooth"
    }

    /**
     * The AudioDeviceInfo type for a lobby route on Android 12 and later.
     * These values are the platform constants: earpiece 1, built-in
     * speaker 2, Bluetooth SCO 7; the engine resolves them against
     * AudioManager.availableCommunicationDevices.
     */
    fun lobbyCommunicationDeviceType(route: LobbyAudioRoute): Int = when (route) {
        LobbyAudioRoute.EARPIECE -> 1
        LobbyAudioRoute.SPEAKER -> 2
        LobbyAudioRoute.BLUETOOTH -> 7
    }

    /** Only the speaker route uses the speakerphone flag on older phones. */
    fun lobbyRouteUsesSpeakerphone(route: LobbyAudioRoute): Boolean =
        route == LobbyAudioRoute.SPEAKER

    /** The mute toggle flips the local track's enabled state, nothing else. */
    fun localAudioEnabled(muted: Boolean): Boolean = !muted

    enum class Route { COMMUNICATION_SPEAKER, COMMUNICATION_EARPIECE, LEGACY_SPEAKERPHONE_FLAG }

    /**
     * Android 12 (API 31) and later route call audio with
     * AudioManager.setCommunicationDevice(); the deprecated
     * isSpeakerphoneOn flag is only for older phones.
     */
    fun route(sdkInt: Int, speakerOn: Boolean): Route = when {
        sdkInt >= 31 && speakerOn -> Route.COMMUNICATION_SPEAKER
        sdkInt >= 31 -> Route.COMMUNICATION_EARPIECE
        else -> Route.LEGACY_SPEAKERPHONE_FLAG
    }

    /** When a call ends the phone goes back to the mode it had before it. */
    fun modeAfterCallEnds(previousMode: Int): Int = previousMode
}
