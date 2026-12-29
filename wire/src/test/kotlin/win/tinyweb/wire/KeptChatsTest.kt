package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chats that are kept for good: read back page by page, with the keys of groups for as long. */
class KeptChatsTest {
    private val group = ByteArray(16) { 0x22 }
    private val bob = Identity.generate("Bob")
    private val me = Identity.generate("Me")

    private fun message(n: Int) = TinyMessage(
        MessageHeader(1, 1000L + n, bob.memberPubkey, listOf(me.memberPubkey), ByteArray(0)),
        ByteArray(24), ByteArray(32), "m$n".toByteArray(), emptyList(), ByteArray(64),
    )

    private fun page(range: IntRange, older: String) = MessageList(range.reversed().map { message(it) }, older = older)
    private fun ChatHistory.shown() = messages.map { String(it.payloadCiphertext).drop(1).toInt() }

    @Test fun olderPagesStayOnTopOfTheNewestOne() {
        val chat = ChatHistory()
        chat.lay(page(201..300, "b"))
        assertTrue(chat.addOlder(page(101..200, "a"), "b"))
        assertEquals((101..300).toList(), chat.shown())
        assertFalse("asked for twice", chat.addOlder(page(101..200, "a"), "b"))

        chat.lay(page(204..303, "b2"))
        assertEquals((101..303).toList(), chat.shown())
        assertEquals("it still goes on where it did", "a", chat.older)
        assertEquals("three new at its end", 103, chat.messages.size - chat.addedOnTop)
        assertTrue(chat.addOlder(page(1..100, ""), "a"))
        assertEquals((1..303).toList(), chat.shown())
        assertFalse("nothing before the first message", chat.addOlder(page(1..100, ""), ""))

        // After a week away with more than a page written, what was read
        // before doesn't join up with the newest page.
        chat.lay(page(500..599, "z"))
        assertEquals((500..599).toList(), chat.shown())
        assertEquals("z" to 0, chat.older to chat.addedOnTop)
    }

    @Test fun reactionsAreAskedForOnceAndThenOnlyWhatIsNew() {
        fun row(target: String, at: Long, removed: Boolean = false) = NodeClient.ReactionRow(target, "c", "👍", removed, "aa", at)
        val log = ReactionLog()
        assertEquals(50_000L, log.since(50_000))
        log.take(listOf(row("new", 60_000)), 50_000)
        assertEquals("an hour of overlap", 56_400L, log.since(50_000))
        assertEquals("further back than before", 0L, log.since(0))
        log.take(listOf(row("old", 9), row("new", 60_000)), 0)
        assertEquals(setOf("old", "new"), log.standing.map { it.targetId }.toSet())
        assertEquals("once is enough", 56_400L, log.since(0))
        log.take(listOf(row("new", 60_001, removed = true)), 56_400)
        assertEquals(listOf("old"), log.standing.map { it.targetId })
        log.take(listOf(row("new", 60_000)), 56_400)
        assertEquals("an older answer changes nothing", listOf("old"), log.standing.map { it.targetId })
    }

    @Test fun aSessionOpensAnyOfItsMessagesInAnyOrder() {
        val (sender, root) = SenderSession.create(group, bob.memberPubkey)
        val sent = (0 until 1500).map { sender.sealNext("m$it".toByteArray()).second }
        val receiver = ReceiverSession(group, sender.sessionId, bob.memberPubkey, root)
        for (i in listOf(1499, 0, 63, 64, 65, 1, 1499)) assertEquals("m$i", String(receiver.open(i.toLong(), sent[i])))
        assertNull("a made-up number is not walked to", receiver.messageKey(5_000_000_000))
        assertFalse(receiver.lacks(5_000_000_000))
    }

    private fun session(root: ByteArray, first: Long = 0, earlier: Map<Long, ByteArray> = emptyMap()) =
        ReceiverSession(group, ByteArray(16) { 7 }, bob.memberPubkey, root, first, earlier, bob.devicePubkey)

    /** As the iPhone saves a session it started before it kept first keys. */
    @Test fun aSavedKeyOpensWhatThePhoneThatSavedItCould() {
        val root = ByteArray(32) { 5 }
        val chain = GroupKeyChain(root, 0)
        val saved = SavedGroupKey.envelope(session(chain.chainKey(3)!!, 3, mapOf(0L to chain.messageKey(0)!!, 2L to chain.messageKey(2)!!)), me, 9)!!
        assertEquals(24 + 16 + 96, SavedGroupKey.parse(saved.payloadCiphertext).earlier.size)
        val id = Hex.encode(ByteArray(16) { 7 })
        val opened = SavedGroupKey.open(Envelope.parse(saved.serialize()), me, setOf(id))!!
        for (i in listOf(0L, 2L, 3L, 70L)) assertTrue("$i", chain.messageKey(i)!!.contentEquals(opened.messageKey(i)))
        assertTrue(opened.lacks(1))

        assertNull("nobody asked for it", SavedGroupKey.open(saved, me, emptySet()))
        assertNull("another person's", SavedGroupKey.open(saved, bob, setOf(id)))
        val forged = SavedGroupKey.envelope(session(root), bob, 9)!!
        assertNull(SavedGroupKey.open(forged, me, setOf(id)))
        val swapped = saved.copy(keywraps = SavedGroupKey.envelope(session(ByteArray(32) { 6 }), me, 9)!!.keywraps)
        assertNull(SavedGroupKey.open(swapped, me, setOf(id)))
    }

    /** Made by hand from the design; the iPhone app opens the same one. The person's seed is 32 times 3. */
    @Test fun aSavedKeyFromAnotherAppOpens() {
        val seed = ByteArray(32) { 3 }
        val member = me.copy(memberPubkey = Crypto.ed25519PublicFromSeed(seed), memberSecret = seed)
        val saved = Envelope.parse(Hex.decode(
            "0a63080110ba0118012080e2cfaa062a20ed4928c628d1c2c6eae90338905995612959273a5c63f93636c14614ac8737d132" +
            "20ed4928c628d1c2c6eae90338905995612959273a5c63f93636c14614ac8737d13a100a0a0a0a0a0a0a0a0a0a0a0a0a0a0a" +
            "0a12180000000000000000000000000000000000000000000000001a2057db4b359f23ae5e146e4e2512056704722506348c" +
            "150c14753d0c933d04d4212297020a100a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a121007070707070707070707070707070707" +
            "1a20111111111111111111111111111111111111111111111111111111111111111122201212121212121212121212121212" +
            "121212121212121212121212121212121212280332880102020202020202020202020202020202020202020202020280745c" +
            "d684ca81713b4e9e7deb992a675675a8cdd4f7ef1efb6c55c96ff84637a62bb7cbd85cfa24a40987fb389a09b8dcf3e79295" +
            "837218b2204d5ec3ea909b72219463c0ff79ba10c0a0a5d1d0e44d9e379104b375dc94977f2893a7f869fd4fc2aca6f3d212" +
            "53b8f02df6f4a2771d3a2007818adc9bbe2aea6a0f8d6fcc417585e1cb8e9405d37f67e8afe46e912a51412a6e0a20ed4928" +
            "c628d1c2c6eae90338905995612959273a5c63f93636c14614ac8737d1121801010101010101010101010101010101010101" +
            "01010101011a3031aee6bb7240964b86a98184a5015346a5f8a6970535984ae38be86ad6349bfa8c02abb9a6a6c16df5e6a8" +
            "17a385674f3240bca41db98667b3424511307f430352618dbda4f3af647568705931c82218b55496c2655960d43044b4b42d" +
            "6a26d2ce7102056573ccdca7ce9273ee0995e48a0e",
        ))
        val opened = SavedGroupKey.open(saved, member, setOf("07".repeat(16)))!!
        assertEquals("597e7780820ec5e9875ae5943254f4a6199d1178ea0bf0a3c70f38b82bcd7c2c", Hex.encode(opened.messageKey(0)!!))
        assertTrue(opened.lacks(1))
        assertEquals("38baafeb3aceb284cfa4926d2b6a9a3dea2d1aa6cdb7de7fe7cac47fe2ab9d6f", Hex.encode(opened.messageKey(2)!!))
        assertEquals("1586ea121ae35b887ed0f7e577c3fe12083b1f5b7bae24088a1f33a4b8b88d95", Hex.encode(opened.messageKey(70)!!))
    }

    @Test fun onlyAKeyThatLeadsToTheOneAtHandTakesItsPlace() {
        val chain = GroupKeyChain(ByteArray(32) { 5 }, 0)
        val held = session(chain.chainKey(10)!!, 10)
        assertTrue(held.goesBackFurther(session(chain.chainKey(4)!!, 4)))
        assertFalse(held.goesBackFurther(session(ByteArray(32) { 6 }, 4)))
        assertFalse(held.goesBackFurther(session(chain.chainKey(11)!!, 11)))
    }
}
