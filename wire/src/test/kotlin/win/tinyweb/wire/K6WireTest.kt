package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class K6WireTest {

    private fun lp(md: MessageDigest, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array())
        md.update(b)
    }
    private fun u64(md: MessageDigest, v: Long) =
        md.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())

    private fun f64(md: MessageDigest, v: Double) =
        md.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v).array())

    private fun independentTwtv(s: TvState): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWTV\u0000".toByteArray(Charsets.UTF_8))
        md.update(s.itemId); lp(md, s.status); u64(md, s.positionSeconds); u64(md, s.stampedAt)
        md.update(s.remoteMemberPubkey); md.update(s.remoteDevicePubkey); md.update(s.sessionId)
        u64(md, s.updatedAt); md.update(s.actorMemberPubkey); md.update(s.actorDevicePubkey)
        f64(md, TvMath.playbackRateEffective(s.playbackRate))
        return md.digest()
    }
    private fun independentTwseat(s: CouchSeat): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWSEAT\u0000".toByteArray(Charsets.UTF_8))
        md.update(s.sessionId); md.update(byteArrayOf(if (s.seated) 1 else 0)); u64(md, s.updatedAt)
        md.update(s.actorMemberPubkey); md.update(s.actorDevicePubkey)
        return md.digest()
    }
    private fun independentTwchat(c: CouchChat): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWCHAT\u0000".toByteArray(Charsets.UTF_8))
        md.update(c.sessionId); md.update(c.messageId); lp(md, c.kind); lp(md, c.text)
        u64(md, c.createdAt); md.update(c.actorMemberPubkey); md.update(c.actorDevicePubkey)
        return md.digest()
    }

    private fun sampleTv(): TvState = TvState(
        itemId = ByteArray(16) { 7 }, status = "playing", positionSeconds = 42, stampedAt = 1700000000L,
        remoteMemberPubkey = ByteArray(32) { 0x0A }, remoteDevicePubkey = ByteArray(32) { 0x0B },
        sessionId = ByteArray(16) { 9 }, updatedAt = 1700000100L,
        actorMemberPubkey = ByteArray(32) { 0x0A }, actorDevicePubkey = ByteArray(32) { 0x0B },
    )

    @Test fun twtvDigestKnownAnswer() {
        val s = sampleTv()
        assertArrayEquals(independentTwtv(s), Digests.tvStateDigest(s))
        // Off shape: empty item/session hashed as-is (zero bytes).
        val off = TvState(status = "off", remoteMemberPubkey = ByteArray(32) { 1 }, remoteDevicePubkey = ByteArray(32) { 2 },
            updatedAt = 5, actorMemberPubkey = ByteArray(32) { 1 }, actorDevicePubkey = ByteArray(32) { 2 })
        assertArrayEquals(independentTwtv(off), Digests.tvStateDigest(off))
        assertFalse(Digests.tvStateDigest(s).contentEquals(Digests.tvStateDigest(s.copy(status = "paused"))))
        assertFalse(Digests.tvStateDigest(s).contentEquals(Digests.tvStateDigest(s.copy(positionSeconds = 43))))
        assertFalse(Digests.tvStateDigest(s).contentEquals(Digests.tvStateDigest(s.copy(updatedAt = 1700000101L))))
        assertFalse(Digests.tvStateDigest(s).contentEquals(Digests.tvStateDigest(s.copy(remoteMemberPubkey = ByteArray(32) { 0x0C }))))
        assertArrayEquals(Digests.tvStateDigest(s), Digests.tvStateDigest(s.copy(playbackRate = 0.0)))
        assertFalse(Digests.tvStateDigest(s).contentEquals(Digests.tvStateDigest(s.copy(playbackRate = 1.5))))
    }

    @Test fun playbackRateProtoRoundTripAndEnvelope() {
        val alice = Identity.generate("Alice")
        val fast = sampleTv().copy(playbackRate = 1.5)
        val env = Tv.buildTvStateEnvelope(alice, fast)
        val rec = TvState.parse(env.payloadCiphertext)
        assertEquals(1.5, rec.playbackRate, 0.0)
        assertTrue(Tv.verifyTvState(rec))
        val defaultEnv = Tv.buildTvStateEnvelope(alice, sampleTv())
        val defaultRec = TvState.parse(defaultEnv.payloadCiphertext)
        assertEquals(0.0, defaultRec.playbackRate, 0.0)
        assertTrue(Tv.verifyTvState(defaultRec))
        try {
            Tv.buildTvStateEnvelope(alice, sampleTv().copy(playbackRate = 0.1))
            throw AssertionError("out-of-range rate must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("playback_rate"))
        }
    }

    @Test fun playbackRateEffectiveLivePositionAndJson() {
        assertEquals(1.0, TvMath.playbackRateEffective(0.0), 0.0)
        assertEquals(1.5, TvMath.playbackRateEffective(1.5), 0.0)
        assertTrue(TvMath.isValidPlaybackRate(0.0))
        assertTrue(TvMath.isValidPlaybackRate(4.0))
        assertFalse(TvMath.isValidPlaybackRate(0.1))
        assertEquals(Tv.PLAYBACK_RATES, listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0))
        val row = TvStateRow("aa", "playing", 100, 1000, "mm", "dd", "ss", 1000, "mm", "dd", playbackRate = 2.0)
        assertEquals(160L, TvMath.livePositionSeconds(row, 1030))
        val json = """{"item_id":"aa","status":"playing","position_seconds":100,"playback_rate":1.5,"stamped_at":1000,"remote_member_pubkey":"mm","remote_device_pubkey":"dd","session_id":"ss","updated_at":1001,"actor_member_pubkey":"mm","actor_device_pubkey":"dd"}"""
        assertEquals(1.5, NodeClient.parseTvStateRow(json).playbackRate, 0.0)
        val noRate = """{"item_id":"","status":"off","position_seconds":0,"stamped_at":0,"remote_member_pubkey":"","remote_device_pubkey":"","session_id":"","updated_at":0,"actor_member_pubkey":"","actor_device_pubkey":""}"""
        assertEquals(1.0, NodeClient.parseTvStateRow(noRate).playbackRate, 0.0)
    }

    @Test fun twseatDigestKnownAnswer() {
        val seat = CouchSeat(ByteArray(16) { 9 }, true, 1700000200L, ByteArray(32) { 0x0A }, ByteArray(32) { 0x0B })
        assertArrayEquals(independentTwseat(seat), Digests.couchSeatDigest(seat))
        val left = seat.copy(seated = false)
        assertArrayEquals(independentTwseat(left), Digests.couchSeatDigest(left))
        assertFalse(Digests.couchSeatDigest(seat).contentEquals(Digests.couchSeatDigest(left)))
        assertFalse(Digests.couchSeatDigest(seat).contentEquals(Digests.couchSeatDigest(seat.copy(updatedAt = 1700000201L))))
    }

    @Test fun twchatDigestKnownAnswer() {
        val chat = CouchChat(ByteArray(16) { 9 }, ByteArray(16) { 3 }, "text", "hello couch", 1700000300L, ByteArray(32) { 0x0A }, ByteArray(32) { 0x0B })
        assertArrayEquals(independentTwchat(chat), Digests.couchChatDigest(chat))
        val req = chat.copy(kind = "remote_request", text = "")
        assertArrayEquals(independentTwchat(req), Digests.couchChatDigest(req))
        assertFalse(Digests.couchChatDigest(chat).contentEquals(Digests.couchChatDigest(chat.copy(text = "hello couch!"))))
        assertFalse(Digests.couchChatDigest(chat).contentEquals(Digests.couchChatDigest(chat.copy(kind = "remote_request"))))
    }

    @Test fun tvStateEnvelopeRoundTripAndSignatureContract() {
        val alice = Identity.generate("Alice")
        assertEquals(169, ContentTypes.TV_STATE)
        val env = Tv.buildTvStateEnvelope(alice, sampleTv().copy(remoteMemberPubkey = ByteArray(0), remoteDevicePubkey = ByteArray(0), actorMemberPubkey = ByteArray(0), actorDevicePubkey = ByteArray(0)))
        assertEquals(ContentTypes.TV_STATE, env.header.contentType)
        assertEquals(1700000100L, env.header.timestamp)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(env.keywraps.isEmpty())
        val rec = TvState.parse(env.payloadCiphertext)
        assertEquals("playing", rec.status); assertEquals(42L, rec.positionSeconds)
        assertArrayEquals(alice.memberPubkey, rec.remoteMemberPubkey)
        assertArrayEquals(alice.devicePubkey, rec.remoteDevicePubkey)
        assertTrue(Tv.verifyTvState(rec))
        assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
        assertArrayEquals(rec.serialize(), TvState.parse(Envelope.parse(env.serialize()).payloadCiphertext).serialize())
        assertFalse(Tv.verifyTvState(rec.copy(status = "paused")))
        assertFalse(Tv.verifyTvState(rec.copy(signature = ByteArray(64) { 1 })))
    }

    @Test fun couchSeatEnvelopeRoundTrip() {
        val alice = Identity.generate("Alice")
        assertEquals(170, ContentTypes.COUCH_SEAT)
        val env = Tv.buildCouchSeatEnvelope(alice, ByteArray(16) { 9 }, true, 1700000200L)
        assertEquals(ContentTypes.COUCH_SEAT, env.header.contentType)
        assertEquals(1700000200L, env.header.timestamp)
        assertTrue(env.keywraps.isEmpty())
        val rec = CouchSeat.parse(env.payloadCiphertext)
        assertTrue(rec.seated); assertArrayEquals(alice.memberPubkey, rec.actorMemberPubkey)
        assertTrue(Tv.verifyCouchSeat(rec))
        assertFalse(Tv.verifyCouchSeat(rec.copy(seated = false)))
    }

    @Test fun couchChatEnvelopeRoundTripAndCap() {
        val alice = Identity.generate("Alice")
        assertEquals(171, ContentTypes.COUCH_CHAT)
        val env = Tv.buildCouchChatEnvelope(alice, ByteArray(16) { 9 }, ByteArray(16) { 3 }, "remote_request", "remote please", 1700000300L)
        assertEquals(ContentTypes.COUCH_CHAT, env.header.contentType)
        assertEquals(1700000300L, env.header.timestamp) // header ts = created_at, not a version clock
        val rec = CouchChat.parse(env.payloadCiphertext)
        assertEquals("remote_request", rec.kind); assertEquals("remote please", rec.text)
        assertTrue(Tv.verifyCouchChat(rec))
        assertFalse(Tv.verifyCouchChat(rec.copy(text = "forged")))
        // 500 chars ok, 501 refused client-side.
        Tv.buildCouchChatEnvelope(alice, ByteArray(16) { 9 }, ByteArray(16) { 4 }, "text", "x".repeat(500), 1700000301L)
        try {
            Tv.buildCouchChatEnvelope(alice, ByteArray(16) { 9 }, ByteArray(16) { 5 }, "text", "x".repeat(501), 1700000302L)
            throw AssertionError("501-char line must be refused")
        } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("500")) }
    }

    @Test fun recordRoundTripsPreserveBytes() {
        val tv = sampleTv().copy(signature = ByteArray(64) { 5 })
        assertArrayEquals(tv.serialize(), TvState.parse(tv.serialize()).serialize())
        val seat = CouchSeat(ByteArray(16) { 1 }, false, 99, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(64) { 4 })
        assertArrayEquals(seat.serialize(), CouchSeat.parse(seat.serialize()).serialize())
        val chat = CouchChat(ByteArray(16) { 1 }, ByteArray(16) { 2 }, "text", "héllo 🛋", 99, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(64) { 4 })
        val back = CouchChat.parse(chat.serialize())
        assertArrayEquals(chat.serialize(), back.serialize()); assertEquals("héllo 🛋", back.text)
    }

    @Test fun livePositionMath() {
        fun row(status: String, pos: Long, stamped: Long) = TvStateRow("aa", status, pos, stamped, "mm", "dd", "ss", stamped, "mm", "dd")
        assertEquals(42L, TvMath.livePositionSeconds(row("paused", 42, 1000), 5000))
        assertEquals(42L, TvMath.livePositionSeconds(row("off", 42, 1000), 5000))
        assertEquals(102L, TvMath.livePositionSeconds(row("playing", 42, 1000), 1060))
        assertEquals(42L, TvMath.livePositionSeconds(row("playing", 42, 1000), 1000))
        // Clock skew: a stamp in the future never rewinds the position.
        assertEquals(42L, TvMath.livePositionSeconds(row("playing", 42, 2000), 1000))
    }

    @Test fun authorityAndDriftMath() {
        val on = TvStateRow("aa", "playing", 10, 100, "AAAA", "BBBB", "ss", 100, "AAAA", "BBBB")
        assertTrue(TvMath.isRemoteHolder(on, "aaaa", "bbbb"))
        assertFalse(TvMath.isRemoteHolder(on, "aaaa", "cccc")) // device must match exactly
        assertFalse(TvMath.isRemoteHolder(on, "cccc", "bbbb"))
        assertTrue(TvMath.canControl(on, "AAAA", "BBBB"))
        assertFalse(TvMath.canControl(on, "CCCC", "DDDD"))
        assertTrue(TvMath.canControl(on, "CCCC", "DDDD", isParent = true))
        val off = TvStateRow("", "off", 0, 0, "", "", "", 0, "", "")
        assertTrue(TvMath.canControl(off, "CCCC", "DDDD")) // anyone enrolled may turn on
        assertEquals(2L, TvMath.DRIFT_THRESHOLD_SECONDS)
        assertFalse(TvMath.shouldResync(100, 102))
        assertTrue(TvMath.shouldResync(100, 103))
        assertTrue(TvMath.shouldResync(103, 100))
        assertFalse(TvMath.shouldResync(100, 100))
    }

    @Test fun monotonicStamperStrictlyIncreases() {
        val s = MonotonicStamper(100)
        assertEquals(101L, s.next(50))   // wall clock behind: last+1 wins
        assertEquals(102L, s.next(50))
        assertEquals(1000L, s.next(1000)) // wall clock ahead: now wins
        assertEquals(1001L, s.next(1000)) // same second again: still increases
        val restored = MonotonicStamper(s.lastUsed)
        assertEquals(1002L, restored.next(10))
    }

    @Test fun tvJsonParsing() {
        val tvJson = """{"item_id":"aabb","status":"playing","position_seconds":42,"stamped_at":1700000000,"remote_member_pubkey":"eeff","remote_device_pubkey":"0011","session_id":"2233","updated_at":1700000100,"actor_member_pubkey":"eeff","actor_device_pubkey":"0011"}"""
        assertEquals("playing", NodeClient.extractJsonString(tvJson, "status"))
        assertEquals(42L, NodeClient.extractJsonLong(tvJson, "position_seconds"))
        val couchJson = """{"seats":[{"member_pubkey":"eeff","updated_at":1700000200}],"count":1}"""
        val seats = NodeClient.extractJsonObjects(couchJson, "seats")
        assertEquals(1, seats.size); assertEquals("eeff", NodeClient.extractJsonString(seats[0], "member_pubkey"))
        val chatJson = """{"lines":[{"message_id":"aabb","member_pubkey":"eeff","kind":"remote_request","text":"remote please","created_at":1700000300}],"count":1}"""
        val lines = NodeClient.extractJsonObjects(chatJson, "lines")
        assertEquals(1, lines.size); assertEquals("remote_request", NodeClient.extractJsonString(lines[0], "kind"))
        // Alphabetical key order (serde) puts "kind":"text" before the "text"
        // key: the value "text" must not be mistaken for the text field.
        val alpha = """{"created_at":1700000300,"kind":"text","member_pubkey":"eeff","message_id":"aabb","text":"hello couch"}"""
        assertEquals("hello couch", NodeClient.extractJsonString(alpha, "text"))
        assertEquals("text", NodeClient.extractJsonString(alpha, "kind"))
    }
}
