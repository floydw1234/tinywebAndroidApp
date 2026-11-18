package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K25: fingerprint format interop — iPhone "SHA-256 AA:BB:..." vs Android "AA:BB:...". */
class K25CallFingerprintTest {

    private val fp = "1B:7D:EF:9A:2C:4D:6E:8F:A0:B1:C2:D3:E4:F5:06:17:28:39:4A:5B:6C:7D:8E:9F:A0:B1:C2:D3:E4:F5:06:17"
    private fun sdpWith(value: String): String =
        "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=fingerprint:sha-256 $value\r\n"

    @Test fun signedWithAlgorithmPrefixMatchesSdp() {
        val sdp = sdpWith(fp)
        assertTrue(CallFingerprint.matches("SHA-256 $fp", sdp))
        assertTrue(CallFingerprint.matches("sha-256 $fp", sdp))
        assertTrue(CallFingerprint.matches("SHA-256  $fp", sdp))
    }

    @Test fun signedHexOnlyMatchesSdp() {
        val sdp = sdpWith(fp)
        assertTrue(CallFingerprint.matches(fp, sdp))
        assertTrue(CallFingerprint.matches(fp.lowercase(), sdp))
    }

    @Test fun prefixedSignedMatchesPrefixedAndBareSdpForms() {
        // SDP extraction already yields hex only; both sides reduced to value.
        assertTrue(CallFingerprint.matches("SHA-256 $fp", sdpWith(fp)))
        assertTrue(CallFingerprint.matches(fp, sdpWith(fp)))
    }

    @Test fun mismatchedHexNeverMatches() {
        val sdp = sdpWith(fp)
        assertFalse(CallFingerprint.matches("SHA-256 00:11:22:33", sdp))
        assertFalse(CallFingerprint.matches("00:11:22:33", sdp))
    }

    @Test fun emptyOrBlankSignedNeverMatches() {
        val sdp = sdpWith(fp)
        assertFalse(CallFingerprint.matches("", sdp))
        assertFalse(CallFingerprint.matches("   ", sdp))
        assertFalse(CallFingerprint.matches("SHA-256 ", sdp))
    }

    @Test fun missingSdpFingerprintNeverMatches() {
        assertFalse(CallFingerprint.matches("SHA-256 $fp", "v=0\r\nm=audio 9 x\r\n"))
        assertFalse(CallFingerprint.matches(fp, "v=0\r\n"))
    }

    @Test fun hexOnlyNormalizationDropsPrefix() {
        assertEquals(fp, CallFingerprint.hexOnly("SHA-256 $fp"))
        assertEquals(fp, CallFingerprint.hexOnly("sha-256 $fp"))
        assertEquals(fp, CallFingerprint.hexOnly(fp))
        assertEquals("", CallFingerprint.hexOnly(""))
        assertEquals("", CallFingerprint.hexOnly("SHA-256 "))
    }

    // ---- send-time normalization + auto-decline logging ----

    private class Fake : CallStateMachine.Listener {
        data class Sent(val kind: String, val fp: String)
        val sent = mutableListOf<Sent>()
        var incoming = 0
        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
            sent.add(Sent(kind, mediaFingerprint))
        }
        override fun onIncomingCall(snapshot: CallSnapshot) { incoming++ }
        override fun onRemoteAnswer(sdp: String) {}
        override fun onRemoteCandidate(payloadJson: String) {}
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {}
        override fun onCallEnded(reason: String) {}
        override fun onSnapshot(snapshot: CallSnapshot) {}
    }

    private val me = Identity.generate("Me")
    private val peer = Identity.generate("Peer")
    private fun sdp(fpValue: String): String = sdpWith(fpValue)

    @Test fun outgoingInviteSendsHexOnlyFingerprint() {
        val fake = Fake(); val logs = mutableListOf<String>()
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake) { logs.add(it) }
        assertTrue(m.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, false, sdp(fp), "SHA-256 $fp", 3000))
        assertEquals(listOf(Fake.Sent("invite", fp)), fake.sent)
    }

    @Test fun prefixedInviteRingsInsteadOfAutoDeclining() {
        val fake = Fake(); val logs = mutableListOf<String>()
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake) { logs.add(it) }
        m.onSignal(
            CallSignal(ByteArray(16) { 3 }, "invite", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "SHA-256 $fp", sdp(fp), 2000),
            2000,
        )
        assertEquals(CallPhase.INCOMING, m.snapshot.phase)
        assertEquals(1, fake.incoming)
        assertTrue(fake.sent.isEmpty())
    }

    @Test fun fingerprintMismatchAutoDeclineIsLoggedWithPrefixes() {
        val fake = Fake(); val logs = mutableListOf<String>()
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake) { logs.add(it) }
        m.onSignal(
            CallSignal(ByteArray(16) { 3 }, "invite", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "SHA-256 00:11:22:33:44:55:66:77", sdp(fp), 2000),
            2000,
        )
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals(listOf("decline"), fake.sent.map { it.kind })
        assertEquals(1, logs.size)
        assertTrue(logs[0].contains("auto-declined invite"))
        assertTrue(logs[0].contains(Hex.encode(ByteArray(16) { 3 }).take(8)))
        assertTrue(logs[0].contains("signed=00112233"))
        assertTrue(logs[0].contains("sdp=1B7DEF9A"))
        assertFalse(logs[0].contains(fp))
    }

    @Test fun fingerprintMismatchOnAcceptIsLoggedAndEndsCall() {
        val fake = Fake(); val logs = mutableListOf<String>()
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake) { logs.add(it) }
        assertTrue(m.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, false, sdp(fp), fp, 3000))
        m.onSignal(
            CallSignal(ByteArray(16) { 9 }, "accept", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "00:DE:AD:BE:EF", sdp(fp), 3001),
            3001,
        )
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals("end", fake.sent.last().kind)
        assertTrue(logs.any { it.contains("ending call") && it.contains("signed=00DEADBE") && it.contains("sdp=1B7DEF9A") })
    }

    @Test fun envelopeBuildNormalizesFingerprintToHexOnly() {
        val env = Calls.buildCallSignalEnvelope(
            me,
            CallSignal(
                callId = ByteArray(16) { 7 }, kind = "invite",
                toMemberPubkey = peer.memberPubkey, toDevicePubkey = peer.devicePubkey,
                mediaFingerprint = "SHA-256 $fp", payload = sdp(fp), createdAt = 1700000100L,
            ),
        )
        val rec = CallSignal.parse(env.payloadCiphertext)
        assertEquals(fp, rec.mediaFingerprint)
        assertTrue(Calls.verifyCallSignal(rec))
    }
}
