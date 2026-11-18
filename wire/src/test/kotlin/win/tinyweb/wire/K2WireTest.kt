package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class K2WireTest {

    private fun lp(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return Digests.u32leBytes(b.size) + b
    }

    @Test fun reactionDigestIndependentVector() {
        val member = ByteArray(32) { 0x0A }; val device = ByteArray(32) { 0x0B }
        val r = MessageReaction("msg-1", "group-1", "❤️", false, 1700000100L, member, device)
        val expected = Crypto.sha256(
            "TWREACT\u0000".toByteArray(), lp("msg-1"), lp("group-1"), lp("❤️"),
            byteArrayOf(0), Digests.u64leBytes(1700000100L), member, device,
        )
        assertArrayEquals(expected, Digests.reactionDigest(r))
        // Removal flips exactly the removed byte.
        val removed = Crypto.sha256(
            "TWREACT\u0000".toByteArray(), lp("msg-1"), lp("group-1"), lp(""),
            byteArrayOf(1), Digests.u64leBytes(1700000100L), member, device,
        )
        assertArrayEquals(removed, Digests.reactionDigest(r.copy(emoji = "", removed = true)))
    }

    @Test fun reactionEnvelopeSignVerifyAndTamper() {
        val alice = Identity.generate("Alice")
        val env = Records.buildReactionEnvelope(alice, "g:abc:1", "ctx", "👍", false, 1700000100L)
        assertEquals(ContentTypes.MESSAGE_REACTION, env.header.contentType)
        assertEquals(163, env.header.contentType)
        val rec = MessageReaction.parse(env.payloadCiphertext)
        assertTrue(Records.verifyReaction(rec))
        assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
        val bad = rec.copy(emoji = "👎")
        assertFalse(Records.verifyReaction(bad))
        assertArrayEquals(rec.serialize(), MessageReaction.parse(rec.serialize()).serialize())
    }

    @Test fun eventDigestIndependentVector() {
        val member = ByteArray(32) { 0x01 }
        val e = CalendarEvent(ByteArray(16) { 0x02 }, "Dinner", "", "", 1700001000L, 1700004600L, "", false, "",
            member, member, ByteArray(32) { 0x03 }, 1700000000L, 1700000000L, false)
        val expected = Crypto.sha256(
            "TWEVENT\u0000".toByteArray(), e.eventId, lp("Dinner"), lp(""), lp(""),
            Digests.u64leBytes(1700001000L), Digests.u64leBytes(1700004600L), lp(""),
            byteArrayOf(0), lp(""), member, member, ByteArray(32) { 0x03 },
            Digests.u64leBytes(1700000000L), Digests.u64leBytes(1700000000L), byteArrayOf(0),
        )
        assertArrayEquals(expected, Digests.calendarEventDigest(e))
    }

    @Test fun eventEnvelopeSignVerifyAndRoundtrip() {
        val alice = Identity.generate("Alice")
        val ev = Records.newEvent(alice, "Picnic", 1700001000L, 1700004600L, 1700000000L)
        val env = Records.buildEventEnvelope(alice, ev)
        assertEquals(162, env.header.contentType)
        val rec = CalendarEvent.parse(env.payloadCiphertext)
        assertEquals("Picnic", rec.title); assertEquals(16, rec.eventId.size)
        assertTrue(Records.verifyEvent(rec))
        assertFalse(Records.verifyEvent(rec.copy(title = "Other")))
    }

    @Test fun payloadV2RoundtripAndV1Passthrough() {
        val enc = PayloadV2.encode("hi \"there\"\n", "g:abc:1")
        val p = PayloadV2.parse(enc)
        assertEquals("hi \"there\"\n", p.text); assertEquals("g:abc:1", p.replyTo)
        val v1 = PayloadV2.parse("plain text {not json}")
        assertEquals("plain text {not json}", v1.text); assertEquals(null, v1.replyTo)
        assertEquals("plain", PayloadV2.encode("plain", null))
    }

    @Test fun groupSessionShareDecryptWithReplyPayload() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val groupId = ByteArray(16) { 0x22 }
        val aliceSessions = GroupSessions(alice); val bobSessions = GroupSessions(bob)
        val (sender, root) = aliceSessions.createOwn(groupId)
        val shareEnv = Chat.buildShareEnvelope(alice, bob.memberPubkey, bob.devicePubkey, groupId, sender.sessionId, root, 1700000000L)
        assertEquals(Hex.encode(sender.sessionId), bobSessions.acceptShare(shareEnv))
        val payload = PayloadV2.encode("hello group", null)
        val msg = Chat.buildSessionMessage(alice, sender, listOf(alice.memberPubkey, bob.memberPubkey), payload, 1700000001L)
        assertEquals(payload, bobSessions.decrypt(msg))
        assertEquals(ThreadIds.itemId(msg), ThreadIds.itemId(TinyMessage.parse(msg.serialize())))
        assertTrue(ThreadIds.itemId(msg).startsWith("g:"))
    }
}
