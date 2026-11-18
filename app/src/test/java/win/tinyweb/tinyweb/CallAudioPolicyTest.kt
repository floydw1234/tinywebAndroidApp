package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K26: the decisions the call audio path must make, pinned without a phone. */
class CallAudioPolicyTest {

    @Test fun videoCallDefaultsToSpeakerOn() {
        assertTrue(CallAudioPolicy.speakerOnByDefault(isVideo = true))
    }

    @Test fun voiceCallDefaultsToSpeakerOff() {
        assertFalse(CallAudioPolicy.speakerOnByDefault(isVideo = false))
    }

    @Test fun callDoesNotStartMuted() {
        assertFalse(CallAudioPolicy.DEFAULT_MUTED)
        assertTrue(CallAudioPolicy.localAudioEnabled(muted = CallAudioPolicy.DEFAULT_MUTED))
    }

    @Test fun muteFlipsOnlyLocalTrackEnabled() {
        assertFalse(CallAudioPolicy.localAudioEnabled(muted = true))
        assertTrue(CallAudioPolicy.localAudioEnabled(muted = false))
        // Muting never touches the remote track: it stays enabled and audible.
        assertTrue(CallAudioPolicy.REMOTE_AUDIO_ENABLED)
        assertEquals(1.0, CallAudioPolicy.REMOTE_AUDIO_VOLUME, 0.0)
    }

    @Test fun modernAndroidRoutesViaCommunicationDevice() {
        assertEquals(CallAudioPolicy.Route.COMMUNICATION_SPEAKER, CallAudioPolicy.route(sdkInt = 31, speakerOn = true))
        assertEquals(CallAudioPolicy.Route.COMMUNICATION_EARPIECE, CallAudioPolicy.route(sdkInt = 35, speakerOn = false))
    }

    @Test fun olderAndroidRoutesViaLegacySpeakerFlag() {
        assertEquals(CallAudioPolicy.Route.LEGACY_SPEAKERPHONE_FLAG, CallAudioPolicy.route(sdkInt = 30, speakerOn = true))
        assertEquals(CallAudioPolicy.Route.LEGACY_SPEAKERPHONE_FLAG, CallAudioPolicy.route(sdkInt = 26, speakerOn = false))
    }

    @Test fun callEndRestoresTheModeThePhoneHadBefore() {
        // MODE_RINGTONE (1) and MODE_IN_CALL (2) stand in for "whatever was there".
        assertEquals(1, CallAudioPolicy.modeAfterCallEnds(previousMode = 1))
        assertEquals(2, CallAudioPolicy.modeAfterCallEnds(previousMode = 2))
        assertEquals(0, CallAudioPolicy.modeAfterCallEnds(previousMode = 0))
    }
}
