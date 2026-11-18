package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K27: SDP audio-section facts the call engine logs (and the answer path acts on). */
class K27CallSdpAudioTest {

    private val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"

    // iPhone-style offer: bundled audio+video, directions scoped per section.
    private fun iphoneOffer(audioDirection: String = "a=sendrecv", videoDirection: String = "a=sendrecv"): String = buildString {
        append("v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\ns=-\r\n")
        append("a=group:BUNDLE 0 1\r\n")
        append("m=audio 9 UDP/TLS/RTP/SAVPF 111 126\r\n")
        append("a=mid:0\r\n$audioDirection\r\n")
        append("a=fingerprint:sha-256 $fp\r\n")
        append("m=video 9 UDP/TLS/RTP/SAVPF 96\r\n")
        append("a=mid:1\r\n$videoDirection\r\n")
    }

    @Test fun audioSectionIsDetected() {
        assertTrue(CallFingerprint.sdpHasAudio(iphoneOffer()))
        assertFalse(CallFingerprint.sdpHasAudio("v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n"))
        assertFalse(CallFingerprint.sdpHasAudio(""))
    }

    @Test fun audioDirectionComesFromTheAudioSection() {
        assertEquals("sendrecv", CallFingerprint.sdpAudioDirection(iphoneOffer()))
        assertEquals("recvonly", CallFingerprint.sdpAudioDirection(iphoneOffer(audioDirection = "a=recvonly")))
        assertEquals("sendonly", CallFingerprint.sdpAudioDirection(iphoneOffer(audioDirection = "a=sendonly")))
        assertEquals("inactive", CallFingerprint.sdpAudioDirection(iphoneOffer(audioDirection = "a=inactive")))
    }

    @Test fun videoSectionDirectionDoesNotLeakIntoAudio() {
        // Audio section silent about direction, video section recvonly: audio stays unspecified.
        val sdp = iphoneOffer(audioDirection = "a=rtcp-mux", videoDirection = "a=recvonly")
        assertEquals("", CallFingerprint.sdpAudioDirection(sdp))
    }

    @Test fun missingAudioSectionHasNoDirection() {
        assertEquals("", CallFingerprint.sdpAudioDirection("v=0\r\nm=video 9 x\r\na=sendrecv\r\n"))
        assertEquals("", CallFingerprint.sdpAudioDirection(""))
    }
}
