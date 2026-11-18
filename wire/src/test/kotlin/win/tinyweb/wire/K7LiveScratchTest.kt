package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * K7 live check against a SCRATCH node only (TW_LIVE_BASE_URL, e.g. port
 * 8017 with a temp data dir). Skipped unless the env var is set. Never
 * point at the live dev node. Signaling only (no media on this host):
 * enroll two scratch members (plus a third bystander), send an invite
 * from one to the other through the node, prove GET /calls/signals
 * delivers it only to the addressed member, and an accept (and a
 * candidate) flow back.
 */
class K7LiveScratchTest {

    private fun enroll(client: NodeClient, founder: Identity, name: String): Identity {
        val joiner = Identity.generate(name)
        val begin = client.enrollBegin(joiner)
        val pending = client.enrollPending(founder, begin.code)
        val certHash = pending.certHashHex!!
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        return joiner.copy(enrolled = true)
    }

    @Test
    fun inviteDeliveredOnlyToAddressedMemberAndAcceptFlowsBack() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val callee = enroll(client, founder, "Callee")
        val bystander = enroll(client, founder, "Bystander")
        val now = System.currentTimeMillis() / 1000

        val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        fun sdp(tag: String) = "v=0\r\no=- $tag 1 IN IP4 0.0.0.0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=fingerprint:sha-256 $fp\r\n"
        val callId = Crypto.randomBytes(16)
        val callIdHex = Hex.encode(callId)

        // Invite founder -> callee through the node.
        client.submitContent(founder, Calls.buildCallSignalEnvelope(founder, CallSignal(
            callId = callId, kind = Calls.KIND_INVITE,
            toMemberPubkey = callee.memberPubkey, toDevicePubkey = callee.devicePubkey,
            mediaFingerprint = fp, payload = sdp("1"), createdAt = now,
        )))

        // Only the addressed member receives it.
        val calleeSignals = client.callSignals(callee, 0).filter { it.callIdHex == callIdHex }
        assertEquals(1, calleeSignals.size)
        assertEquals("invite", calleeSignals[0].kind)
        assertEquals(founder.memberHex(), calleeSignals[0].fromMemberHex)
        assertEquals(founder.deviceHex(), calleeSignals[0].fromDeviceHex)
        assertEquals(fp, calleeSignals[0].mediaFingerprint)
        assertEquals(sdp("1"), calleeSignals[0].payload)
        assertTrue("caller must not receive their own invite", client.callSignals(founder, 0).none { it.callIdHex == callIdHex })
        assertTrue("bystander must not receive the invite", client.callSignals(bystander, 0).none { it.callIdHex == callIdHex })

        // Accept flows back callee -> founder, again only to the addressee.
        client.submitContent(callee, Calls.buildCallSignalEnvelope(callee, CallSignal(
            callId = callId, kind = Calls.KIND_ACCEPT,
            toMemberPubkey = founder.memberPubkey, toDevicePubkey = founder.devicePubkey,
            mediaFingerprint = fp, payload = sdp("2"), createdAt = now + 1,
        )))
        val founderSignals = client.callSignals(founder, 0).filter { it.callIdHex == callIdHex }
        assertEquals(1, founderSignals.size)
        assertEquals("accept", founderSignals[0].kind)
        assertEquals(callee.memberHex(), founderSignals[0].fromMemberHex)
        assertEquals(sdp("2"), founderSignals[0].payload)
        assertTrue("bystander must not receive the accept", client.callSignals(bystander, 0).none { it.callIdHex == callIdHex && it.kind == "accept" })

        // A candidate follows the same addressed-only relay.
        val candidateJson = CallIce.toJson("0", 0, "candidate:1 1 udp 2122260223 192.0.2.1 54321 typ host")
        client.submitContent(founder, Calls.buildCallSignalEnvelope(founder, CallSignal(
            callId = callId, kind = Calls.KIND_CANDIDATE,
            toMemberPubkey = callee.memberPubkey, toDevicePubkey = callee.devicePubkey,
            payload = candidateJson, createdAt = now + 2,
        )))
        val calleeAfter = client.callSignals(callee, now + 1).filter { it.callIdHex == callIdHex }
        assertEquals(1, calleeAfter.size)
        assertEquals("candidate", calleeAfter[0].kind)
        assertEquals(candidateJson, calleeAfter[0].payload)

        // since is exclusive: nothing newer than the last signal.
        assertTrue(client.callSignals(callee, now + 2).none { it.callIdHex == callIdHex })
    }
}
