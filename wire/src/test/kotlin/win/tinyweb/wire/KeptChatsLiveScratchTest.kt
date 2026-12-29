package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Chats that are kept for good, against a SCRATCH box only. Skipped unless
 * TW_LIVE_BASE_URL is set. With TW_LIVE_OLD_BOX the box is one from before
 * pages and saved keys, which must be read as it always was.
 */
class KeptChatsLiveScratchTest {
    private val now get() = System.currentTimeMillis() / 1000

    private fun join(client: NodeClient, founder: Identity, name: String): Identity {
        val joiner = Identity.generate(name)
        val code = client.enrollBegin(joiner).code
        val cert = client.enrollPending(founder, code).certHashHex!!
        val (nonce, _) = client.presenceChallenge(founder, code)
        client.enrollApprove(founder, code, joiner.memberHex(), joiner.deviceHex(), cert, nonce, client.presenceSign(joiner, nonce, code, founder.deviceHex()))
        return joiner
    }

    @Test fun aPhoneReadsItsChatsBackAndANewOneToo() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val old = System.getenv("TW_LIVE_OLD_BOX") != null
        val client = NodeClient(baseUrl!!)
        val mom = Identity.generate("Mom")
        client.setupFounder(mom, Crypto.generateEd25519Keypair().first)
        val kid = join(client, mom, "Kid")
        val group = client.createGroup(mom, "Trip", listOf(mom.memberHex(), kid.memberHex()))
        val groupId = Hex.decode(group.groupIdHex)
        val members = listOf(mom.memberPubkey, kid.memberPubkey)

        // One chat between the two, and a group both write in.
        val sessions = mapOf(mom to GroupSessions(mom), kid to GroupSessions(kid))
        for ((writer, mine) in sessions) {
            val (session, root) = mine.createOwn(groupId)
            for ((member, device) in client.groupShareRecipients(writer, group.groupIdHex).devices) {
                client.submitContent(writer, Chat.buildShareEnvelope(writer, Hex.decode(member), Hex.decode(device), groupId, session.sessionId, root, now))
            }
        }
        for (i in 0 until 230) {
            val writer = if (i % 2 == 0) mom else kid
            client.submitMessage(writer, Chat.buildDirectMessage(writer, (if (writer == mom) kid else mom).memberPubkey, "d$i", now))
            if (i < 120) client.submitMessage(writer, Chat.buildSessionMessage(writer, sessions[writer]!!.ownSession(group.groupIdHex)!!, members, "g$i", now))
        }

        val direct = ChatHistory()
        direct.lay(client.conversation(kid, kid.memberHex(), mom.memberHex()))
        fun texts() = direct.messages.map { Chat.decodeDirect(it, kid).text }
        if (old) {
            // It has no order within one second.
            assertEquals(100, texts().size)
            assertEquals("", direct.older)
        } else assertEquals((130 until 230).map { "d$it" }, texts())
        if (!old) {
            while (direct.older.isNotEmpty()) {
                val before = direct.older
                assertTrue(direct.addOlder(client.conversation(kid, kid.memberHex(), mom.memberHex(), before), before))
            }
            assertEquals((0 until 230).map { "d$it" }, texts())
        }

        // The group, on a phone whose app was closed: its own messages too.
        val before = sessions[kid]!!
        before.fetchKeys(client, client.recentMessages(kid, kid.memberHex(), 1000).filter { it.sessionId.isNotEmpty() })
        before.saveKeys(client)
        before.saveKeys(client)
        val history = ChatHistory()
        val page = client.groupMessages(kid, kid.memberHex(), group.groupIdHex)
        if (old) { assertNull(page); return }
        history.lay(page!!)
        while (history.older.isNotEmpty()) history.addOlder(client.groupMessages(kid, kid.memberHex(), group.groupIdHex, history.older)!!, history.older)
        assertEquals(120, history.messages.size)
        // And on a new phone of the same person, with its own device key.
        val device = Identity.generate("Kid's next phone")
        val next = kid.copy(devicePubkey = device.devicePubkey, deviceSecret = device.deviceSecret)
        for (phone in listOf(kid to GroupSessions(kid), next to GroupSessions(next))) {
            assertTrue(history.messages.all { phone.second.lacksKey(it) })
            // The next phone isn't let in by the box yet, so the first one
            // carries its questions; the box's answers are the same bytes.
            if (phone.first === kid) phone.second.fetchKeys(client, history.messages)
            else for (envelope in client.savedGroupKeys(kid, history.messages.map { Hex.encode(it.sessionId) }.distinct())) {
                val opened = SavedGroupKey.open(envelope, next, history.messages.map { Hex.encode(it.sessionId) }.toSet())!!
                for (message in history.messages.filter { it.sessionId.contentEquals(opened.sessionId) }) {
                    assertTrue(GroupMessagePayload.parse(opened.open(message.messageIndex, message.payloadCiphertext)).text.startsWith("g"))
                }
            }
            if (phone.first === kid) assertEquals((0 until 120).map { "g$it" }, history.messages.map { phone.second.decrypt(it) })
        }
        assertEquals("nobody else gets them", 0, client.savedGroupKeys(mom, history.messages.map { Hex.encode(it.sessionId) }.distinct()).size)

        // A quiet group stays on the list of chats.
        assertTrue(client.recentMessages(kid, kid.memberHex(), 5, eachChat = true).any { it.sessionId.isNotEmpty() })
        // Reactions since then.
        val target = ThreadIds.itemId(history.messages.first())
        client.submitContent(mom, Records.buildReactionEnvelope(mom, target, group.groupIdHex, "👍", false, now))
        assertEquals(1, client.reactions(kid, group.groupIdHex, since = now - 60).size)
        assertEquals(0, client.reactions(kid, group.groupIdHex, since = now + 60).size)
    }
}
