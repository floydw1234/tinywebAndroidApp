package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * K4 live check against a SCRATCH node only (TW_LIVE_BASE_URL, e.g. port 8001
 * with a temp data dir). Skipped unless the env var is set. Never point at
 * the live dev node. Proves: publish -> listed, newer replaces, tombstone
 * removes, stale publish refused.
 */
class K4LiveScratchTest {

    @Test
    fun publishReplaceTombstoneAndStaleRefused() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val t0 = System.currentTimeMillis() / 1000

        // Publish a fix; GET /locations shows it.
        client.submitContent(founder, Locations.buildLocationEnvelope(founder, 39.7392, -104.9903, 12.5, t0))
        var locs = client.locations(founder)
        assertEquals(1, locs.size)
        assertEquals(founder.memberHex(), locs[0].memberHex)
        assertEquals(39.7392, locs[0].latitude, 0.0)
        assertEquals(t0, locs[0].updatedAt)

        // A newer fix replaces it (still one entry).
        client.submitContent(founder, Locations.buildLocationEnvelope(founder, 40.0150, -105.2705, 8.0, t0 + 10))
        locs = client.locations(founder)
        assertEquals(1, locs.size)
        assertEquals(40.0150, locs[0].latitude, 0.0)
        assertEquals(t0 + 10, locs[0].updatedAt)

        // Tombstone: member no longer listed.
        client.submitContent(founder, Locations.buildTombstoneEnvelope(founder, t0 + 20))
        assertTrue("tombstoned member must be absent", client.locations(founder).isEmpty())

        // A stale fix (older than the tombstone) is refused and does not resurrect.
        val (code, body) = client.submitContentRaw(
            founder, Locations.buildLocationEnvelope(founder, 39.0, -105.0, 5.0, t0 + 5),
        )
        assertTrue("stale publish must be refused, got $code: $body", code in 400..499)
        assertTrue("stale fix must not resurrect sharing", client.locations(founder).isEmpty())

        // A fresh fix after the tombstone shares again.
        client.submitContent(founder, Locations.buildLocationEnvelope(founder, 39.5, -105.0, 5.0, t0 + 30))
        assertEquals(1, client.locations(founder).size)
    }
}
