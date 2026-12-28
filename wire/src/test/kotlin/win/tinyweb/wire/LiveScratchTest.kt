package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live check against a SCRATCH node only. Skipped unless
 * TW_LIVE_BASE_URL is set (e.g. http://127.0.0.1:8001).
 * Never point this at the live dev node.
 */
class LiveScratchTest {

    @Test
    fun founderEnrollAndDirectMessageBothWays() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)

        // Founder setup.
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val (freshAfter, countAfter) = client.setupStatus()
        assertTrue(!freshAfter && countAfter == 1)

        // Second member joins: begin, founder reads pending, mints a
        // presence challenge, joiner signs it, founder approves.
        val joiner = Identity.generate("Kid")
        val begin = client.enrollBegin(joiner)
        assertTrue(begin.code.length == 32)
        val pending = client.enrollPending(founder, begin.code)
        assertEquals("pending", pending.status)
        assertEquals(joiner.memberHex(), pending.memberHex)
        val certHash = pending.certHashHex ?: error("missing cert_hash")
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig)
        val status = client.enrollStatus(begin.code)
        assertEquals("approved", status.status)

        // Members list from the founder's view.
        val users = client.users(founder)
        assertEquals(2, users.size)

        // 1:1 message founder -> joiner, then joiner reads it.
        val now = System.currentTimeMillis() / 1000
        val hello = Chat.buildDirectMessage(founder, joiner.memberPubkey, "hello from founder", now)
        client.submitMessage(founder, hello)
        val joinerView = client.conversation(joiner, joiner.memberHex(), founder.memberHex()).messages
        assertTrue(joinerView.isNotEmpty())
        val texts = joinerView.mapNotNull { Chat.decryptDirectMessage(it, joiner) }
        assertTrue("joiner should decrypt founder message, got $texts", texts.contains("hello from founder"))

        // Reply joiner -> founder, founder reads it.
        val reply = Chat.buildDirectMessage(joiner, founder.memberPubkey, "hi back", System.currentTimeMillis() / 1000)
        client.submitMessage(joiner, reply)
        val founderView = client.conversation(founder, founder.memberHex(), joiner.memberHex()).messages
        val founderTexts = founderView.mapNotNull { Chat.decryptDirectMessage(it, founder) }
        assertTrue(founderTexts.contains("hi back"))
        assertTrue(founderTexts.contains("hello from founder"))
    }
}
