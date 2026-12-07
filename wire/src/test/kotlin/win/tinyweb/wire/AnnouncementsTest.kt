package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * House announcements (content type 179): payload and envelope
 * contract, `GET /announcements` decoding, merge and banner
 * helpers. Mirrors the iPhone's AnnouncementTests case for case.
 */
class AnnouncementsTest {

    private val aliceHex = "aa".repeat(32)
    private val bobHex = "bb".repeat(32)

    private fun assertDecodeFails(bytes: ByteArray) {
        try {
            Announcements.decodePayload(bytes)
            fail("expected decode to reject: ${String(bytes, Charsets.UTF_8).take(60)}")
        } catch (e: IllegalArgumentException) {
            // rejected as required
        }
    }

    private fun assertDecodeFails(text: String) = assertDecodeFails(text.toByteArray(Charsets.UTF_8))

    @Test fun payloadEncodingIsExactlySingleFieldJson() {
        val data = Announcements.encodePayload("Dinner at 5:30")
        assertEquals("""{"text":"Dinner at 5:30"}""", String(data, Charsets.UTF_8))
        assertArrayEquals("""{"text":"Dinner at 5:30"}""".toByteArray(Charsets.UTF_8), data)
        val decoded = Announcements.decodePayload(data)
        assertEquals("Dinner at 5:30", decoded.text)
    }

    @Test fun payloadEncodingEscapesQuotesAndNewlines() {
        val data = Announcements.encodePayload("Say \"hi\"\nnow")
        assertEquals("""{"text":"Say \"hi\"\nnow"}""", String(data, Charsets.UTF_8))
        assertEquals("Say \"hi\"\nnow", Announcements.decodePayload(data).text)
    }

    @Test fun decodeRejectsExtraField() {
        assertDecodeFails("""{"text":"hi","extra":"x"}""")
        assertDecodeFails("""{"extra":"x","text":"hi"}""")
    }

    @Test fun decodeRejectsMissingOrNonStringText() {
        assertDecodeFails("""{"other":"hi"}""")
        assertDecodeFails("""{}""")
        assertDecodeFails("""{"text":42}""")
        assertDecodeFails("""{"text":null}""")
    }

    @Test fun decodeRejectsNotAnObject() {
        assertDecodeFails("""["text"]""")
        assertDecodeFails(""""hi"""")
        assertDecodeFails("""42""")
        assertDecodeFails("")
    }

    @Test fun decodeRejectsEmptyText() {
        assertDecodeFails("""{"text":""}""")
    }

    @Test fun decodeRejectsOver4096Utf8BytesCountingBytesNotChars() {
        // 2049 two-byte characters = 4098 UTF-8 bytes, under 4096 chars.
        val tooLong = "é".repeat(2049)
        assertTrue(tooLong.length < 4096)
        assertTrue(tooLong.toByteArray(Charsets.UTF_8).size > 4096)
        assertDecodeFails(Announcements.encodePayload(tooLong))
        // Exactly 4096 bytes (2048 two-byte chars) is accepted.
        val exact = "é".repeat(2048)
        assertEquals(4096, exact.toByteArray(Charsets.UTF_8).size)
        assertEquals(exact, Announcements.decodePayload(Announcements.encodePayload(exact)).text)
    }

    @Test fun envelopeBuildsWithType179DeviceSenderAndZeroNonce() {
        val alice = Identity.generate("Alice")
        val env = Announcements.buildEnvelope(alice, "Homework at seven.", 1_700_000_100L)
        assertEquals(ContentTypes.ANNOUNCEMENT, env.header.contentType)
        assertEquals(179, ContentTypes.ANNOUNCEMENT)
        assertEquals(1, env.header.version)
        assertEquals(1, env.header.schemaVersion)
        assertEquals(1_700_000_100L, env.header.timestamp)
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(env.keywraps.isEmpty())
        assertEquals("""{"text":"Homework at seven."}""", String(env.payloadCiphertext, Charsets.UTF_8))
        assertTrue(Announcements.verifyEnvelope(env))
        assertEquals("Homework at seven.", Announcements.payloadInEnvelope(env).text)
        val reparsed = Envelope.parse(env.serialize())
        assertTrue(Announcements.verifyEnvelope(reparsed))
        assertEquals("Homework at seven.", Announcements.payloadInEnvelope(reparsed).text)
    }

    @Test fun verifyEnvelopeFailsOnTamperedPayloadOrSignature() {
        val alice = Identity.generate("Alice")
        val env = Announcements.buildEnvelope(alice, "Dinner", 1_700_000_100L)
        val tamperedPayload = Envelope(
            env.header, env.payloadNonce, env.ephemeralPubkey,
            Announcements.encodePayload("Forged"), env.keywraps, env.signature,
        )
        assertFalse(Announcements.verifyEnvelope(tamperedPayload))
        val badSig = env.signature.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val tamperedSig = Envelope(env.header, env.payloadNonce, env.ephemeralPubkey, env.payloadCiphertext, env.keywraps, badSig)
        assertFalse(Announcements.verifyEnvelope(tamperedSig))
        assertNull(Announcements.nodeAnnouncement(tamperedPayload))
        assertNull(Announcements.nodeAnnouncement(tamperedSig))
    }

    @Test fun nodeAnnouncementExtractsTextCreatedAtAndDevice() {
        val alice = Identity.generate("Alice")
        val env = Announcements.buildEnvelope(alice, "Dinner at 5:30", 1_700_000_200L)
        val node = Announcements.nodeAnnouncement(env)
        assertTrue(node != null)
        assertEquals("Dinner at 5:30", node!!.text)
        assertEquals(1_700_000_200L, node.createdAt)
        assertEquals(alice.deviceHex(), node.devicePubkey)
        // The envelope carries no member pubkey.
        assertEquals("", node.memberPubkey)
        assertEquals("", node.announcementId)
        assertEquals("|1700000200|Dinner at 5:30", node.id)
        // Serialized-bytes form round-trips the same way.
        assertEquals(node, Announcements.nodeAnnouncement(env.serialize()))
    }

    @Test fun nodeAnnouncementRejectsWrongContentType() {
        val alice = Identity.generate("Alice")
        val header = EnvelopeHeader(1, ContentTypes.CHORE_DEFINITION, 1, 1_700_000_100L, alice.devicePubkey, emptyList(), ByteArray(0))
        val payload = Announcements.encodePayload("Not an announcement")
        val sig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), alice.deviceSecret)
        val env = Envelope(header, ByteArray(24), alice.devicePubkey, payload, emptyList(), sig)
        assertTrue(Announcements.verifyEnvelope(env))
        assertNull(Announcements.nodeAnnouncement(env))
        assertNull(Announcements.nodeAnnouncement(env.serialize()))
    }

    /** Box contract: `GET /announcements` returns `{"announcements":[{...}],"count":n}` with no `announcement_id`. */
    @Test fun getAnnouncementsDecodesBoxShapeWithoutAnnouncementId() {
        val json = """{"announcements":[{"text":"hi","created_at":99,"member_pubkey":"$aliceHex","device_pubkey":"$bobHex"}],"count":1}"""
        val rows = NodeClient.parseAnnouncements(json)
        assertEquals(1, rows.size)
        assertEquals("hi", rows[0].text)
        assertEquals(aliceHex, rows[0].memberPubkey)
        assertEquals(bobHex, rows[0].devicePubkey)
        assertEquals(99L, rows[0].createdAt)
        assertEquals("", rows[0].announcementId)
        assertEquals("$aliceHex|99|hi", rows[0].id)
    }

    @Test fun getAnnouncementsToleratesMissingDevicePubkey() {
        val json = """{"announcements":[{"text":"hi","created_at":99,"member_pubkey":"$aliceHex"}],"count":1}"""
        val rows = NodeClient.parseAnnouncements(json)
        assertEquals(1, rows.size)
        assertEquals("", rows[0].devicePubkey)
        assertEquals("$aliceHex|99|hi", rows[0].id)
    }

    @Test fun getAnnouncementsSkipsRowsMissingRequiredFields() {
        val json = """{"announcements":[{"created_at":99,"member_pubkey":"$aliceHex"},{"text":"hi","member_pubkey":"$aliceHex"},{"text":"hi","created_at":99},{"text":"ok","created_at":100,"member_pubkey":"$aliceHex"}],"count":4}"""
        val rows = NodeClient.parseAnnouncements(json)
        assertEquals(1, rows.size)
        assertEquals("ok", rows[0].text)
    }

    @Test fun synthesizedIdPrefersExplicitAnnouncementId() {
        assertEquals("deadbeef", NodeAnnouncement("hi", aliceHex, bobHex, 99L, "deadbeef").id)
        assertEquals("$aliceHex|99|hi", NodeAnnouncement("hi", aliceHex, bobHex, 99L).id)
        assertEquals("$aliceHex|99|hi", NodeAnnouncement("hi", aliceHex, bobHex, 99L, "").id)
    }

    @Test fun mergeIsNewestFirstAndEndpointWinsDuplicate() {
        val endpoint = NodeAnnouncement("dinner", memberPubkey = aliceHex, devicePubkey = bobHex, createdAt = 100L)
        val recentDup = NodeAnnouncement("dinner", memberPubkey = "", devicePubkey = bobHex, createdAt = 100L)
        val older = NodeAnnouncement("old", memberPubkey = aliceHex, devicePubkey = bobHex, createdAt = 50L)
        val newerRecent = NodeAnnouncement("movie", memberPubkey = "", devicePubkey = bobHex, createdAt = 200L)
        val merged = Announcements.merge(listOf(endpoint, older), listOf(recentDup, newerRecent))
        assertEquals(listOf("movie", "dinner", "old"), merged.map { it.text })
        // The endpoint row wins the duplicate: it carries the real member.
        assertEquals(aliceHex, merged[1].memberPubkey)
        assertEquals(2, Announcements.merge(listOf(endpoint), listOf(recentDup, older)).size)
    }

    @Test fun bannerCandidateShowsNewestUnlessDismissed() {
        val old = NodeAnnouncement("old", memberPubkey = aliceHex, createdAt = 1L)
        val new = NodeAnnouncement("new", memberPubkey = aliceHex, createdAt = 2L)
        val list = listOf(new, old)
        assertEquals(new, HouseAnnouncements.bannerCandidate(list, null))
        assertNull(HouseAnnouncements.bannerCandidate(list, new.id))
        // Dismissing the older one does not hide the newer.
        assertEquals(new, HouseAnnouncements.bannerCandidate(list, old.id))
        assertNull(HouseAnnouncements.bannerCandidate(emptyList(), null))
    }

    @Test fun bannerCandidateShowsNewerAfterDismiss() {
        val first = NodeAnnouncement("dinner", memberPubkey = aliceHex, devicePubkey = bobHex, createdAt = 100L)
        val dismissed = first.id
        assertNull(HouseAnnouncements.bannerCandidate(listOf(first), dismissed))
        val newer = NodeAnnouncement("movie", memberPubkey = aliceHex, devicePubkey = bobHex, createdAt = 200L)
        assertEquals(newer, HouseAnnouncements.bannerCandidate(listOf(newer, first), dismissed))
    }

    @Test fun maxTextLengthIs500Characters() {
        assertEquals(500, Announcements.MAX_TEXT_LENGTH)
        assertEquals(4096, Announcements.MAX_TEXT_BYTES)
    }
}
