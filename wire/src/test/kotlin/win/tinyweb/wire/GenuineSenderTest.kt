package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

/** What a box may not do: put words in someone's mouth, or use up a chat's keys. */
class GenuineSenderTest {
    private val me = Identity.generate("Me")
    private val mom = Identity.generate("Mom")
    private val bob = Identity.generate("Bob")
    private val group = Crypto.randomBytes(16)

    @Test
    fun aDirectMessageShowsOnlyWhenItsSenderSignedIt() {
        val real = Chat.buildDirectMessage(mom, me.memberPubkey, "Dinner at six", 100L)
        for (sent in listOf(real, TinyMessage.parse(real.serialize()))) {
            assertEquals("Dinner at six", Chat.decodeDirect(sent, me).text)
            assertEquals("Dinner at six", Chat.decryptDirectMessage(sent, me))
        }
        // The sender reads their own copy.
        assertEquals("Dinner at six", Chat.decodeDirect(real, mom).text)

        val forged = Chat.buildDirectMessage(bob, me.memberPubkey, "Send me the code", 100L)
            .let { it.copy(header = it.header.copy(senderPubkey = mom.memberPubkey)) }
        for (fake in listOf(forged, forged.copy(signature = ByteArray(64)), forged.copy(signature = ByteArray(0)),
            real.copy(header = real.header.copy(timestamp = 101L)))) {
            assertFalse(Chat.isSignedBySender(fake))
            assertNull(Chat.decodeDirect(fake, me).text)
            assertNull(Chat.decryptDirectMessage(fake, me))
        }
    }

    private fun bobsSession(): Triple<GroupSessions, SenderSession, GroupSessions> {
        val theirs = GroupSessions(bob); val mine = GroupSessions(me)
        val (session, root) = theirs.createOwn(group)
        mine.acceptShare(Chat.buildShareEnvelope(bob, me.memberPubkey, me.devicePubkey, group, session.sessionId, root, 1L))
        return Triple(theirs, session, mine)
    }

    @Test
    fun aGroupMessageCannotBePassedOffAsSomeoneElses() {
        val (_, session, mine) = bobsSession()
        val first = Chat.buildSessionMessage(bob, session, listOf(me.memberPubkey), "hi from bob", 1L)
        val second = Chat.buildSessionMessage(bob, session, listOf(me.memberPubkey), "still bob", 2L)
        assertNull(mine.decrypt(first.copy(header = first.header.copy(senderPubkey = mom.memberPubkey))))
        assertNull(mine.decrypt(first.copy(signature = ByteArray(64))))
        // A session made in Mom's name, with a device key nobody vouched for, says nothing for her either.
        val posing = Identity.generate("Mom").copy(memberPubkey = mom.memberPubkey)
        val (fake, root) = GroupSessions(posing).createOwn(group)
        mine.acceptShare(Chat.buildShareEnvelope(posing, me.memberPubkey, me.devicePubkey, group, fake.sessionId, root, 1L))
        assertNull(mine.decrypt(Chat.buildSessionMessage(posing, fake, listOf(me.memberPubkey), "from mom", 1L)))
        assertEquals("still bob", mine.decrypt(second))
        assertEquals("hi from bob", mine.decrypt(first))
    }

    @Test
    fun aSpoiltMessageDoesNotUseUpTheKeysOfRealOnes() {
        val root = Crypto.randomBytes(32); val id = Crypto.randomBytes(16)
        val sender = SenderSession(group, id, bob.memberPubkey, root)
        val receiver = ReceiverSession(group, id, bob.memberPubkey, root)
        val sent = (0..3).map { sender.sealNext("m$it".toByteArray()).second }
        for (index in listOf(3L, 3L, 0L)) {
            assertTrue(runCatching { receiver.open(index, ByteArray(40)) }.isFailure)
        }
        assertEquals("m2", String(receiver.open(2, sent[2])))
        assertTrue(runCatching { receiver.open(1, ByteArray(40)) }.isFailure)
        for (index in listOf(1, 0, 3)) assertEquals("m$index", String(receiver.open(index.toLong(), sent[index])))
        assertEquals("an old chat is read again and again", "m3", String(receiver.open(3, sent[3])))
    }

    @Test
    fun theDeveloperKeyGoesToTheDeveloperBoxOnly() {
        assertTrue(NodeClient.takesApiKey(URL("https://devbox.tinyweb.win/api/node/info")))
        for (other in listOf("https://home.tinyweb.win/api", "https://box.example.test", "http://devbox.tinyweb.win/", "https://devbox.tinyweb.win.example.test/")) {
            assertFalse(other, NodeClient.takesApiKey(URL(other)))
        }
    }
}
