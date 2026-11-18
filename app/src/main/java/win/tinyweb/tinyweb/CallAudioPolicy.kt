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
