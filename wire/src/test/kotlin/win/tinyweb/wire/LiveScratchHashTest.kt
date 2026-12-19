package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live check of the HASH-identified parent flow (the flipped
 * invite flow the phone apps use): the parent learns of the
 * joiner only from the pending LIST, which carries code_hash
 * and never the raw code; challenge and approve go by
 * code_hash. SCRATCH node only; skipped unless TW_LIVE_BASE_URL
 * is set. Never point this at the live dev node.
 */
class LiveScratchHashTest {

    @Test
    fun founderApprovesByCodeHashFromPendingList() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)

        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val (freshAfter, countAfter) = client.setupStatus()
        assertTrue(!freshAfter && countAfter == 1)

        // Joiner begins; the parent uses ONLY the pending list.
        val joiner = Identity.generate("Kid")
        val begin = client.enrollBegin(joiner)
        val listed = client.enrollPendingList(founder).rows
        assertEquals("exactly one pending expected", 1, listed.size)
        val entry = listed[0]
        assertEquals("pending", entry.status)
        assertEquals(joiner.memberHex(), entry.memberHex)
        assertTrue("list entry must carry no raw code", entry.code.isNullOrBlank())
        val codeHash = entry.codeHash ?: error("list entry missing code_hash")
        val certHash = entry.certHashHex ?: error("missing cert_hash")

        // Challenge + approve identified by code_hash alone.
        val (nonce, _) = client.presenceChallenge(founder, null, codeHash)
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(
            founder, null, codeHash,
            joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig,
        )
        val status = client.enrollStatus(begin.code)
        assertEquals("approved", status.status)

        val users = client.users(founder)
        assertEquals(2, users.size)
    }
}
