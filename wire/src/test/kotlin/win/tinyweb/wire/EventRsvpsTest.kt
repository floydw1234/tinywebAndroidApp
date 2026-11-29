package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Event RSVPs (content type 180): payload and envelope contract,
 * `GET /events/rsvps` decoding, and latest-per-member folding.
 * Mirrors the iPhone's EventRsvpsTests case for case.
 */
class EventRsvpsTest {

    private val eventHex = "ab".repeat(16)
    private val aliceHex = "aa".repeat(32)
    private val bobHex = "bb".repeat(32)

    @Test fun payloadEncodingIsExactlyEventAndStatus() {
        val data = EventRsvps.encodePayload(eventHex.uppercase(), "yes")
        assertEquals(
            """{"event":"$eventHex","status":"yes"}""",
            String(data, Charsets.UTF_8),
        )
        val decoded = EventRsvps.decodePayload(data)
        assertEquals(eventHex, decoded.eventHex)
        assertEquals("yes", decoded.status)
    }

    @Test fun envelopeCarriesJsonPayloadAndType180() {
        val alice = Identity.generate("Alice")
        val env = EventRsvps.buildEnvelope(alice, eventHex, "no", 1_700_000_000L)
        assertEquals(ContentTypes.EVENT_RSVP, env.header.contentType)
        assertEquals(180, ContentTypes.EVENT_RSVP)
        assertEquals(1_700_000_000L, env.header.timestamp)
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
        // Clear JSON, no wraps, no recipients, no group, zero nonce —
        // the photo-comment shape, with no inner record signature.
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(
            Crypto.ed25519Verify(
                env.signature,
                Digests.envelopeDigest(env.header, env.payloadCiphertext),
                alice.devicePubkey,
            )
        )
        val payload = EventRsvps.payloadInEnvelope(env)
        assertEquals(eventHex, payload.eventHex)
        assertEquals("no", payload.status)
        // The signed bytes survive a serialize/parse round trip.
        val reparsed = Envelope.parse(env.serialize())
        assertEquals(
            payload,
            EventRsvps.payloadInEnvelope(reparsed),
        )
    }

    /** Box contract: `GET /events/rsvps?event=<hex>` returns `{"rsvps":[{...}],"count":n}`. */
    @Test fun getEventRsvpsDecodesSampleResponse() {
        val json = """{"rsvps":[{"event":"$eventHex","status":"yes","member_pubkey":"$aliceHex","device_pubkey":"$bobHex","updated_at":1700000100}],"count":1}"""
        val rsvps = NodeClient.parseEventRsvps(json)
        assertEquals(1, rsvps.size)
        assertEquals(eventHex, rsvps[0].eventHex)
        assertEquals("yes", rsvps[0].status)
        assertEquals(aliceHex, rsvps[0].memberHex)
        assertEquals(bobHex, rsvps[0].deviceHex)
        assertEquals(1_700_000_100L, rsvps[0].updatedAt)
    }

    @Test fun resolveFoldsLatestPerMemberRegardlessOfOrder() {
        // Newest row for Alice comes first; row order must not matter.
        val rows = listOf(
            NodeEventRsvp(eventHex, "no", aliceHex, bobHex, 200),
            NodeEventRsvp(eventHex, "yes", bobHex, aliceHex, 150),
            NodeEventRsvp(eventHex, "yes", aliceHex, bobHex, 100),
        )
        val resolved = EventRsvps.resolve(rows)
        assertEquals(2, resolved.size)
        assertEquals("no", EventRsvps.myStatus(resolved, aliceHex))
        assertEquals("yes", EventRsvps.myStatus(resolved, bobHex))
        assertEquals(listOf(bobHex), EventRsvps.going(resolved).map { it.memberHex })
        assertEquals(listOf(aliceHex), EventRsvps.notGoing(resolved).map { it.memberHex })
        assertNull(EventRsvps.myStatus(resolved, "cc".repeat(32)))
    }

    @Test fun resolveKeepsSingleAnswerPerMemberWhenYesThenNo() {
        val rows = listOf(
            NodeEventRsvp(eventHex, "yes", aliceHex, bobHex, 100),
            NodeEventRsvp(eventHex, "no", aliceHex, bobHex, 200),
        )
        val resolved = EventRsvps.resolve(rows)
        assertEquals(1, resolved.size)
        assertEquals("no", resolved[0].status)
        assertTrue(EventRsvps.going(resolved).isEmpty())
    }
}
