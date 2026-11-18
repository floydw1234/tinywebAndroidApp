package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * K3 live check against a SCRATCH node only (port 8001, scratch data).
 * Skipped unless TW_LIVE_BASE_URL is set. Never point at port 8000.
 * Proves the server half of the presence flow, including negatives:
 * approve with no presence proof and with a wrong signature is refused.
 * BLE radio behavior is not exercised here (no radio on this machine).
 */
class K3LiveScratchTest {

    @Test
    fun presenceApprovalAndNegativeChecks() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)

        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)

        val joiner = Identity.generate("Kid")
        val begin = client.enrollBegin(joiner)
        assertEquals("pending", begin.status)
        val pending = client.enrollPending(founder, begin.code)
        assertEquals("pending", pending.status)
        val certHash = pending.certHashHex ?: error("missing cert_hash")

        // Negative 1: approve with NO presence proof at all.
        val (noProofCode, noProofBody) = client.enrollApproveRaw(
            founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, null, null,
        )
        assertTrue("approve without presence proof must be refused, got $noProofCode: $noProofBody", noProofCode in 400..499)
        assertTrue(noProofBody.contains("Missing presence proof"))
        assertEquals("pending", client.enrollStatus(begin.code).status)

        // Mint a real challenge, then Negative 2: wrong presence signature.
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        assertEquals(64, nonce.length)
        val wrongSig = Hex.encode(ByteArray(64) { 0x07 })
        val (wrongCode, wrongBody) = client.enrollApproveRaw(
            founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, wrongSig,
        )
        assertTrue("approve with wrong presence signature must be refused, got $wrongCode: $wrongBody", wrongCode in 400..499)
        assertTrue(wrongBody.contains("Invalid presence signature"))
        assertEquals("pending", client.enrollStatus(begin.code).status)

        // Happy path: joiner signs the real transcript; the same challenge
        // was NOT consumed by the refused attempt, so it still works.
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        assertEquals(128, presenceSig.length)
        client.enrollApprove(founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        assertEquals(2, client.users(founder).size)
    }
}
