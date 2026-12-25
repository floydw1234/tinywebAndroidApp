package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * A family founded from this phone has its id from the start, against a
 * SCRATCH node only (TW_LIVE_BASE_URL). Never point this at the dev node.
 */
class FamilyIdFoundingLiveScratchTest {

    @Test
    fun aFamilyFoundedHereHasItsIdAtOnce() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val probe = NodeClient(baseUrl!!)
        val pin = probe.requireSetupPin(probe.learnSetupPin())
        val client = NodeClient(baseUrl, "", pin)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val id = client.familyId(founder)
        assertEquals(64, id?.length)
        // Asking for it again, as the app does on connect, keeps the same one.
        assertEquals(id, NeighborhoodFounding.familyId(client, founder, System.currentTimeMillis() / 1000))
    }
}
