package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

class K4WireTest {

    /** Independent TWLOC construction: raw MessageDigest + ByteBuffer, no Digests helpers. */
    private fun independentTwloc(
        lat: Double, lon: Double, acc: Double, updatedAt: Long,
        member: ByteArray, device: ByteArray, sharingOff: Boolean,
    ): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWLOC\u0000".toByteArray(Charsets.UTF_8))
        fun f64(v: Double) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v).array()
        md.update(f64(lat)); md.update(f64(lon)); md.update(f64(acc))
        md.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(updatedAt).array())
        md.update(member); md.update(device)
        md.update(byteArrayOf(if (sharingOff) 1 else 0))
        return md.digest()
    }

    @Test fun twlocDigestKnownAnswer() {
        val member = ByteArray(32) { 0x0A }; val device = ByteArray(32) { 0x0B }
        val loc = MemberLocation(39.7392, -104.9903, 12.5, 1700000100L, member, device)
        assertArrayEquals(
            independentTwloc(39.7392, -104.9903, 12.5, 1700000100L, member, device, false),
            Digests.locationDigest(loc),
        )
        // Zero / negative extremes and the tombstone byte are hashed too.
        val tomb = MemberLocation(0.0, 0.0, 0.0, 1700000200L, member, device, sharingOff = true)
        assertArrayEquals(
            independentTwloc(0.0, 0.0, 0.0, 1700000200L, member, device, true),
            Digests.locationDigest(tomb),
        )
        assertFalse(Digests.locationDigest(loc).contentEquals(Digests.locationDigest(loc.copy(sharingOff = true))))
        assertFalse(Digests.locationDigest(loc).contentEquals(Digests.locationDigest(loc.copy(latitude = 39.7393))))
    }

    @Test fun locationEnvelopeRoundTripAndSignatureContract() {
        val alice = Identity.generate("Alice")
        val env = Locations.buildLocationEnvelope(alice, 39.7392, -104.9903, 12.5, 1700000100L)
        assertEquals(164, ContentTypes.MEMBER_LOCATION)
        assertEquals(ContentTypes.MEMBER_LOCATION, env.header.contentType)
        assertEquals(1700000100L, env.header.timestamp)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(env.keywraps.isEmpty())
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)

        val rec = MemberLocation.parse(env.payloadCiphertext)
        assertEquals(39.7392, rec.latitude, 0.0); assertEquals(-104.9903, rec.longitude, 0.0)
        assertEquals(12.5, rec.accuracy, 0.0); assertEquals(1700000100L, rec.updatedAt)
        assertArrayEquals(alice.memberPubkey, rec.actorMemberPubkey)
        assertArrayEquals(alice.devicePubkey, rec.actorDevicePubkey)
        assertFalse(rec.sharingOff)
        assertTrue(Locations.verifyLocation(rec))
        assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
        // Full envelope round-trip.
        val reparsed = Envelope.parse(env.serialize())
        assertArrayEquals(rec.serialize(), MemberLocation.parse(reparsed.payloadCiphertext).serialize())
        // Tamper: coordinate, clock, and tombstone flips all break the record signature.
        assertFalse(Locations.verifyLocation(rec.copy(latitude = 39.8)))
        assertFalse(Locations.verifyLocation(rec.copy(updatedAt = 1700000101L)))
        assertFalse(Locations.verifyLocation(rec.copy(sharingOff = true)))
        assertFalse(Locations.verifyLocation(rec.copy(signature = ByteArray(64) { 1 })))
    }

    @Test fun tombstoneEnvelopeContract() {
        val alice = Identity.generate("Alice")
        val env = Locations.buildTombstoneEnvelope(alice, 1700000300L)
        val rec = MemberLocation.parse(env.payloadCiphertext)
        assertTrue(rec.sharingOff); assertEquals(1700000300L, rec.updatedAt)
        assertTrue(Locations.verifyLocation(rec))
    }

    @Test fun approximateRoundingGridMath() {
        assertEquals(1000.0 / 111320.0, Approximate.LAT_STEP, 0.0)
        // Longitude step scales by 1/cos(rounded latitude): at 60° it doubles.
        val step60 = Approximate.lonStep(60.0)
        assertEquals(Approximate.LAT_STEP / 0.5, step60, 1e-12)
        assertEquals(Approximate.LAT_STEP, Approximate.lonStep(0.0), 1e-12)

        for ((lat, lon) in listOf(39.7392 to -104.9903, -33.8688 to 151.2093, 0.5 to -0.5, 60.1 to 10.2)) {
            val (rLat, rLon) = Approximate.round(lat, lon)
            // Result lies at a grid origin and stays inside the input's cell.
            assertEquals(0.0, abs(rLat / Approximate.LAT_STEP - Math.round(rLat / Approximate.LAT_STEP)).let { if (it < 1e-6) 0.0 else it }, 1e-6)
            assertTrue("lat cell: $lat -> $rLat", rLat <= lat && lat - rLat < Approximate.LAT_STEP + 1e-12)
            val lonStep = Approximate.lonStep(rLat)
            assertTrue("lon cell: $lon -> $rLon (step $lonStep)", rLon <= lon && lon - rLon < lonStep + 1e-12)
            assertTrue(rLat >= -90.0 && rLat <= 90.0)
        }
        // Approximate never equals the precise fix for an off-grid point.
        val (rLat, rLon) = Approximate.round(39.7392, -104.9903)
        assertFalse(rLat == 39.7392 && rLon == -104.9903)
    }

    @Test fun monotonicStamperIsStrictlyIncreasing() {
        val s = MonotonicStamper(100)
        assertEquals(101L, s.next(50))       // clock behind: last+1 wins
        assertEquals(102L, s.next(102))      // equal to last: still +1 via max(now,last+1)=102? last=101 -> max(102,102)
        assertEquals(500L, s.next(500))      // clock ahead: now wins
        assertEquals(501L, s.next(500))      // same second again: bumps
        assertEquals(501L, s.lastUsed)
        val fresh = MonotonicStamper()
        assertEquals(10L, fresh.next(10))
        assertEquals(11L, fresh.next(10))
    }

    @Test fun publishPolicyDistanceOrTime() {
        assertTrue(PublishPolicy.shouldPublish(null, null, 0, 39.0, -105.0, 1000))
        // ~11 m move, 60 s later: no publish.
        assertFalse(PublishPolicy.shouldPublish(39.0, -105.0, 1000, 39.0001, -105.0, 1060))
        // ~111 m move (0.001° lat), 60 s later: publish.
        assertTrue(PublishPolicy.shouldPublish(39.0, -105.0, 1000, 39.001, -105.0, 1060))
        // Tiny move but 5 min later: publish.
        assertTrue(PublishPolicy.shouldPublish(39.0, -105.0, 1000, 39.0001, -105.0, 1000 + PublishPolicy.MIN_INTERVAL_SECONDS))
        // Just under both thresholds: no publish.
        assertFalse(PublishPolicy.shouldPublish(39.0, -105.0, 1000, 39.0001, -105.0, 1000 + PublishPolicy.MIN_INTERVAL_SECONDS - 1))
    }

    @Test fun locationsJsonParsing() {
        val json = """{"locations":[{"member_pubkey":"aabb","latitude":39.7392,"longitude":-104.9903,"accuracy":12.5,"updated_at":1700000100}],"count":1}"""
        val objs = NodeClient.extractJsonObjects(json, "locations")
        assertEquals(1, objs.size)
        assertEquals(39.7392, NodeClient.extractJsonDouble(objs[0], "latitude")!!, 0.0)
        assertEquals(-104.9903, NodeClient.extractJsonDouble(objs[0], "longitude")!!, 0.0)
        assertEquals(1700000100L, NodeClient.extractJsonLong(objs[0], "updated_at"))
    }
}
