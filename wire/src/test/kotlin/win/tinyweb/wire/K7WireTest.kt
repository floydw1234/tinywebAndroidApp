package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class K7WireTest {

    private fun lp(md: MessageDigest, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array())
        md.update(b)
    }
    private fun u64(md: MessageDigest, v: Long) =
        md.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())

    private fun independentTwcall(s: CallSignal): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWCALL\u0000".toByteArray(Charsets.UTF_8))
        md.update(s.callId); lp(md, s.kind)
        md.update(s.fromMemberPubkey); md.update(s.fromDevicePubkey)
        md.update(s.toMemberPubkey); md.update(s.toDevicePubkey)
        lp(md, s.mediaFingerprint); lp(md, s.payload); u64(md, s.createdAt)
        return md.digest()
    }

    private val katFp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private val katPayload = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\na=fingerprint:sha-256 $katFp\r\n"
    private fun katSignal() = CallSignal(
        callId = ByteArray(16) { 7 }, kind = "invite",
        fromMemberPubkey = ByteArray(32) { 0x11 }, fromDevicePubkey = ByteArray(32) { 0x22 },
        toMemberPubkey = ByteArray(32) { 0x33 }, toDevicePubkey = ByteArray(32) { 0x44 },
        mediaFingerprint = katFp, payload = katPayload, createdAt = 1700000100L,
    )

    /** Hand-computed (independent SHA-256 over the spec layout, outside this codebase) and pinned as hex. */
    @Test fun twcallDigestKnownAnswerByteForByte() {
        assertEquals(
            "086ca7f482fe2f46125372cc9e6b2e05f6b038342b97179d8e515d9b69a614b3",
            Hex.encode(Digests.callSignalDigest(katSignal())),
        )
        assertArrayEquals(independentTwcall(katSignal()), Digests.callSignalDigest(katSignal()))
        // Every field is covered: changing any one changes the digest.
        val base = Digests.callSignalDigest(katSignal())
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(kind = "accept"))))
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(mediaFingerprint = "AA:BB"))))
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(payload = "v=0 x"))))
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(createdAt = 1700000101L))))
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(callId = ByteArray(16) { 8 }))))
        assertFalse(base.contentEquals(Digests.callSignalDigest(katSignal().copy(toDevicePubkey = ByteArray(32) { 0x45 }))))
    }

    @Test fun callSignalEnvelopeRoundTripAllKindsAndSignatureContract() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        assertEquals(168, ContentTypes.CALL_SIGNAL)
        val cases = listOf(
            "invite" to "v=0 offer", "accept" to "v=0 answer", "decline" to "",
            "end" to "", "candidate" to "{\"candidate\":\"candidate:1 1 udp 1 192.0.2.1 9 typ host\"}",
        )
        for ((kind, payload) in cases) {
            val env = Calls.buildCallSignalEnvelope(alice, CallSignal(
                callId = ByteArray(16) { 7 }, kind = kind,
                toMemberPubkey = bob.memberPubkey, toDevicePubkey = bob.devicePubkey,
                mediaFingerprint = if (kind == "invite" || kind == "accept") katFp else "",
                payload = payload, createdAt = 1700000100L,
            ))
            assertEquals(ContentTypes.CALL_SIGNAL, env.header.contentType)
            assertEquals(1700000100L, env.header.timestamp) // header ts = created_at
            assertArrayEquals(ByteArray(24), env.payloadNonce)
            assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
            assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
            assertTrue(env.header.recipientsPubkey.isEmpty()); assertTrue(env.header.groupId.isEmpty())
            assertTrue(env.keywraps.isEmpty())
            val rec = CallSignal.parse(env.payloadCiphertext)
            assertEquals(kind, rec.kind); assertEquals(payload, rec.payload)
            assertArrayEquals(alice.memberPubkey, rec.fromMemberPubkey)
            assertArrayEquals(alice.devicePubkey, rec.fromDevicePubkey)
            assertArrayEquals(bob.memberPubkey, rec.toMemberPubkey)
            assertTrue(Calls.verifyCallSignal(rec))
            assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
            assertArrayEquals(rec.serialize(), CallSignal.parse(Envelope.parse(env.serialize()).payloadCiphertext).serialize())
            assertFalse(Calls.verifyCallSignal(rec.copy(payload = payload + "x")))
            assertFalse(Calls.verifyCallSignal(rec.copy(signature = ByteArray(64) { 1 })))
        }
        // Empty invite payload is refused client-side (the node refuses it too).
        try {
            Calls.buildCallSignalEnvelope(alice, CallSignal(ByteArray(16) { 1 }, "invite", toMemberPubkey = bob.memberPubkey, toDevicePubkey = bob.devicePubkey, createdAt = 1))
            throw AssertionError("empty invite must be refused")
        } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("invite")) }
    }

    @Test fun callSignalRecordRoundTripPreservesBytes() {
        val rec = katSignal().copy(signature = ByteArray(64) { 5 })
        val back = CallSignal.parse(rec.serialize())
        assertArrayEquals(rec.serialize(), back.serialize())
        assertEquals(katFp, back.mediaFingerprint); assertEquals(katPayload, back.payload)
    }

    // ---- Fingerprint decision logic ----

    private fun sdp(fp: String, video: Boolean = true): String = buildString {
        append("v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\ns=-\r\n")
        append("m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n")
        if (video) append("m=video 9 UDP/TLS/RTP/SAVPF 96\r\n")
        append("a=fingerprint:sha-256 $fp\r\n")
    }

    @Test fun fingerprintMatchMismatchDecisions() {
        val good = sdp(katFp)
        assertEquals(katFp, CallFingerprint.extractFromSdp(good))
        assertTrue(CallFingerprint.matches(katFp, good))
        assertTrue(CallFingerprint.matches(katFp.lowercase(), good)) // case-insensitive value
        assertFalse(CallFingerprint.matches("00:11:22", good))
        assertFalse(CallFingerprint.matches("", good)) // empty signed never matches
        assertFalse(CallFingerprint.matches(katFp, "v=0\r\nm=audio 9 x\r\n")) // no fingerprint line
        assertNull(CallFingerprint.extractFromSdp("v=0\r\n"))
        assertTrue(CallFingerprint.sdpHasVideo(good))
        assertFalse(CallFingerprint.sdpHasVideo(sdp(katFp, video = false)))
    }

    @Test fun iceCandidateJsonRoundTrip() {
        val json = CallIce.toJson("0", 0, "candidate:1 1 udp 2122260223 192.0.2.1 54321 typ host")
        val parsed = CallIce.parse(json)!!
        assertEquals("0", parsed.sdpMid); assertEquals(0, parsed.sdpMLineIndex)
        assertEquals("candidate:1 1 udp 2122260223 192.0.2.1 54321 typ host", parsed.candidate)
        val tricky = CallIce.toJson(null, 1, "candidate:\"quoted\" \\ path")
        assertEquals("candidate:\"quoted\" \\ path", CallIce.parse(tricky)!!.candidate)
        assertNull(CallIce.parse("{\"candidate\":\"\"}"))
        assertNull(CallIce.parse("{}"))
    }

    // ---- State machine with a fake signaling transport ----

    private class Fake : CallStateMachine.Listener {
        data class Sent(val kind: String, val callIdHex: String, val toMemberHex: String, val fp: String, val payload: String)
        val sent = mutableListOf<Sent>()
        val missed = mutableListOf<String>()
        val answers = mutableListOf<String>()
        val candidates = mutableListOf<String>()
        val ended = mutableListOf<String>()
        var incoming = 0
        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
            sent.add(Sent(kind, Hex.encode(callId), Hex.encode(toMember), mediaFingerprint, payload))
        }
        override fun onIncomingCall(snapshot: CallSnapshot) { incoming++ }
        override fun onRemoteAnswer(sdp: String) { answers.add(sdp) }
        override fun onRemoteCandidate(payloadJson: String) { candidates.add(payloadJson) }
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) { missed.add(peerMemberHex) }
        override fun onCallEnded(reason: String) { ended.add(reason) }
        override fun onSnapshot(snapshot: CallSnapshot) {}
    }

    private val me = Identity.generate("Me")
    private val peer = Identity.generate("Peer")
    private val other = Identity.generate("Other")
    private fun machine(fake: Fake) = CallStateMachine(me.memberPubkey, me.devicePubkey, fake)
    private fun inviteFrom(from: Identity, callByte: Int, fp: String, sdpText: String, created: Long, toMember: ByteArray = me.memberPubkey, toDevice: ByteArray = me.devicePubkey) =
        CallSignal(ByteArray(16) { callByte.toByte() }, "invite", from.memberPubkey, from.devicePubkey, toMember, toDevice, fp, sdpText, created)

    @Test fun outgoingHappyPathAcceptConnectEnd() {
        val fake = Fake(); val m = machine(fake)
        val offer = sdp(katFp)
        assertTrue(m.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, true, offer, katFp, 1000))
        assertEquals(CallPhase.OUTGOING, m.snapshot.phase)
        assertEquals(listOf("invite"), fake.sent.map { it.kind })
        assertFalse(m.startOutgoing(ByteArray(16) { 10 }, peer.memberPubkey, peer.devicePubkey, false, offer, katFp, 1001)) // busy locally
        val answer = sdp(katFp)
        m.onSignal(CallSignal(ByteArray(16) { 9 }, "accept", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, katFp, answer, 1002), 1002)
        assertEquals(CallPhase.CONNECTING, m.snapshot.phase)
        assertEquals(listOf(answer), fake.answers)
        m.onLocalCandidate("{\"candidate\":\"c1\"}")
        assertEquals("candidate", fake.sent.last().kind)
        m.onMediaConnected(1003)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        m.onSignal(CallSignal(ByteArray(16) { 9 }, "end", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "", 1004), 1004)
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals(listOf("remote-ended"), fake.ended)
    }

    @Test fun incomingAcceptThenRemoteEnd() {
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000)
        assertEquals(CallPhase.INCOMING, m.snapshot.phase); assertEquals(1, fake.incoming); assertTrue(m.snapshot.isVideo)
        // Candidate arriving before accept is queued, then flushed.
        m.onSignal(CallSignal(ByteArray(16) { 3 }, "candidate", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "{\"candidate\":\"early\"}", 2001), 2001)
        assertTrue(fake.candidates.isEmpty())
        assertTrue(m.acceptIncoming(sdp(katFp), katFp, 2002))
        assertEquals(CallPhase.CONNECTING, m.snapshot.phase)
        assertEquals(listOf("accept"), fake.sent.map { it.kind }.filter { it == "accept" })
        assertEquals(listOf("{\"candidate\":\"early\"}"), fake.candidates)
        m.endCall()
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals("end", fake.sent.last().kind)
    }

    @Test fun busyInviteGetsDeclineAndCurrentCallSurvives() {
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000)
        // A second person's invite while ringing: declined, first call still rings.
        m.onSignal(inviteFrom(other, 4, katFp, sdp(katFp), 2001), 2001)
        assertEquals(CallPhase.INCOMING, m.snapshot.phase)
        assertEquals(Hex.encode(peer.memberPubkey), m.snapshot.peerMemberHex)
        val decline = fake.sent.single()
        assertEquals("decline", decline.kind); assertEquals(Hex.encode(other.memberPubkey), decline.toMemberHex)
        // A duplicate of the ringing invite is not declined again.
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2002), 2002)
        assertEquals(1, fake.sent.size)
    }

    @Test fun staleInviteCountsMissedAndNeverRings() {
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000 + 31)
        assertEquals(CallPhase.IDLE, m.snapshot.phase); assertEquals(0, fake.incoming)
        assertEquals(listOf(Hex.encode(peer.memberPubkey)), fake.missed)
        assertTrue(fake.sent.isEmpty())
        // Just inside the window it still rings.
        val fake2 = Fake(); val m2 = machine(fake2)
        m2.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000 + 30)
        assertEquals(CallPhase.INCOMING, m2.snapshot.phase)
        // Past the retention horizon it is ignored entirely (not even missed).
        val fake3 = Fake(); val m3 = machine(fake3)
        m3.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000 + 3601)
        assertEquals(CallPhase.IDLE, m3.snapshot.phase); assertTrue(fake3.missed.isEmpty()); assertTrue(fake3.sent.isEmpty())
    }

    @Test fun wronglyAddressedAndSelfSignalsIgnored() {
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000, toMember = other.memberPubkey, toDevice = other.devicePubkey), 2000)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000, toDevice = other.devicePubkey), 2000)
        m.onSignal(inviteFrom(me, 3, katFp, sdp(katFp), 2000), 2000) // our own signal echoed back
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000).copy(kind = "ring"), 2000) // unknown kind
        assertEquals(CallPhase.IDLE, m.snapshot.phase); assertEquals(0, fake.incoming); assertTrue(fake.sent.isEmpty())
    }

    @Test fun fingerprintMismatchAutoDeclinesInviteAndEndsOnAccept() {
        // Invite whose signed fingerprint does not match its SDP: auto-decline, no ring, no missed.
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, "00:DE:AD", sdp(katFp), 2000), 2000)
        assertEquals(CallPhase.IDLE, m.snapshot.phase); assertEquals(0, fake.incoming); assertTrue(fake.missed.isEmpty())
        assertEquals(listOf("decline"), fake.sent.map { it.kind })
        // Accept with a mismatch on an outgoing call: send end and drop the call.
        val fake2 = Fake(); val m2 = machine(fake2)
        assertTrue(m2.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, false, sdp(katFp, false), katFp, 3000))
        m2.onSignal(CallSignal(ByteArray(16) { 9 }, "accept", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "00:DE:AD", sdp(katFp, false), 3001), 3001)
        assertEquals(CallPhase.IDLE, m2.snapshot.phase)
        assertEquals(listOf("fingerprint-mismatch"), fake2.ended)
        assertEquals("end", fake2.sent.last().kind)
        assertTrue(fake2.answers.isEmpty())
    }

    @Test fun ringingTimeoutMissedAndCallerEndWhileRingingMissed() {
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000)
        m.tick(2030); assertEquals(CallPhase.INCOMING, m.snapshot.phase)
        m.tick(2031)
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals(listOf(Hex.encode(peer.memberPubkey)), fake.missed)

        val fake2 = Fake(); val m2 = machine(fake2)
        m2.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000)
        m2.onSignal(CallSignal(ByteArray(16) { 3 }, "end", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "", 2010), 2010)
        assertEquals(CallPhase.IDLE, m2.snapshot.phase)
        assertEquals(listOf(Hex.encode(peer.memberPubkey)), fake2.missed)
        assertTrue(fake2.ended.isEmpty()) // missed is not an "ended" call
    }

    @Test fun declineFlowsAndOutgoingTimeout() {
        // Callee declines.
        val fake = Fake(); val m = machine(fake)
        m.onSignal(inviteFrom(peer, 3, katFp, sdp(katFp), 2000), 2000)
        m.declineIncoming()
        assertEquals(CallPhase.IDLE, m.snapshot.phase); assertEquals("decline", fake.sent.last().kind)
        // Caller sees the decline.
        val fake2 = Fake(); val m2 = machine(fake2)
        assertTrue(m2.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, true, sdp(katFp), katFp, 3000))
        m2.onSignal(CallSignal(ByteArray(16) { 9 }, "decline", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "", 3005), 3005)
        assertEquals(CallPhase.IDLE, m2.snapshot.phase); assertEquals(listOf("declined"), fake2.ended)
        // No answer within the ring window: caller sends end.
        val fake3 = Fake(); val m3 = machine(fake3)
        assertTrue(m3.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, true, sdp(katFp), katFp, 3000))
        m3.tick(3031)
        assertEquals(CallPhase.IDLE, m3.snapshot.phase); assertEquals("end", fake3.sent.last().kind)
        assertEquals(listOf("no-answer"), fake3.ended)
    }

    @Test fun candidateRoutingIgnoresWrongCall() {
        val fake = Fake(); val m = machine(fake)
        assertTrue(m.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, false, sdp(katFp, false), katFp, 3000))
        m.onSignal(CallSignal(ByteArray(16) { 8 }, "candidate", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "{\"candidate\":\"wrong\"}", 3001), 3001)
        assertTrue(fake.candidates.isEmpty())
        m.onSignal(CallSignal(ByteArray(16) { 9 }, "candidate", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, "", "{\"candidate\":\"right\"}", 3001), 3001)
        assertEquals(listOf("{\"candidate\":\"right\"}"), fake.candidates)
    }

    @Test fun callSignalsJsonParsingKeepsSdpBytes() {
        // Serde escapes CR/LF in the payload; parsing must restore the SDP text exactly.
        val json = """{"signals":[{"call_id":"07070707070707070707070707070707","kind":"invite","from_member_pubkey":"aabb","from_device_pubkey":"ccdd","media_fingerprint":"AA:BB","payload":"v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\na=fingerprint:sha-256 AA:BB\r\n","created_at":1700000100}],"count":1}"""
        val objs = NodeClient.extractJsonObjects(json, "signals")
        assertEquals(1, objs.size)
        assertEquals("v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\na=fingerprint:sha-256 AA:BB\r\n", NodeClient.extractJsonString(objs[0], "payload"))
        assertEquals("invite", NodeClient.extractJsonString(objs[0], "kind"))
        assertEquals(1700000100L, NodeClient.extractJsonLong(objs[0], "created_at"))
    }
}
