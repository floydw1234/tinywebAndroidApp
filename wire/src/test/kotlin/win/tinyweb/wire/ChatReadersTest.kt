package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One-on-one messages a kid's parents read as well (Will, Dec 28). */
class ChatReadersTest {
    private val kid = Identity.generate("Emma")
    private val friend = Identity.generate("Leo")
    private val mom = Identity.generate("Mom")
    private val dad = Identity.generate("Dad")
    private val parents = ChatReaders(listOf(ChatReaders.Reader(mom.memberHex()), ChatReaders.Reader(dad.memberHex())))

    /** The message as the box hands it to [parent]: without the copies, theirs beside it. */
    private fun recordFor(parent: Identity, message: TinyMessage): MonitoringRecord {
        val copy = message.oversight?.firstOrNull { it.recipientPubkey.contentEquals(parent.memberPubkey) }
        return MonitoringRecord(
            1, "", null, kid.memberHex(), null, message.header.timestamp,
            MonitoringEnvelope(
                timestamp = message.header.timestamp, senderPubkey = Hex.encode(message.header.senderPubkey),
                recipientsPubkey = message.header.recipientsPubkey.map { Hex.encode(it) },
                payloadNonce = Hex.encode(message.payloadNonce), ephemeralPubkey = Hex.encode(message.ephemeralPubkey),
                payloadCiphertext = Hex.encode(message.payloadCiphertext),
                keywraps = message.keywraps.map { MonitoringEnvelope.Keywrap(Hex.encode(it.recipientPubkey), Hex.encode(it.keyNonce), Hex.encode(it.wrappedKey)) },
                signature = Hex.encode(message.signature),
            ),
            withHex = friend.memberHex(),
            readerCopy = copy?.let { MonitoringRecord.ReaderCopy(Hex.encode(it.keyNonce), Hex.encode(it.wrappedKey)) },
        )
    }

    @Test fun eachParentOpensItAndTheTwoInItStillDo() {
        val message = TinyMessage.parse(Chat.buildDirectMessage(kid, friend.memberPubkey, "see you at five", 100, parents).serialize())
        assertEquals("the parents are not recipients", setOf(friend.memberHex(), kid.memberHex()), message.header.recipientsPubkey.map { Hex.encode(it) }.toSet())
        assertEquals(setOf(friend.memberHex(), kid.memberHex()), message.keywraps.map { Hex.encode(it.recipientPubkey) }.toSet())
        for (person in listOf(kid, friend)) assertEquals("see you at five", Chat.decryptDirectMessage(message, person))
        for (parent in listOf(mom, dad)) assertEquals("see you at five", Monitoring.openDirect(recordFor(parent, message), parent).text)
        assertNull("someone else's copy opens nothing", Monitoring.openDirect(recordFor(mom, message), dad).text)
    }

    @Test fun aPhotoCarriesTheParentsCopyToo() {
        val blob = ByteArray(32) { 7 }
        val message = Chat.buildDirectMessageWithMedia(kid, friend.memberPubkey, "", blob, 100, parents)
        assertArrayEquals(blob, Monitoring.openDirect(recordFor(mom, message), mom).mediaRef)
    }

    @Test fun withNobodyMonitoredItSaysSoAndNoParentCanOpenIt() {
        val message = TinyMessage.parse(Chat.buildDirectMessage(kid, friend.memberPubkey, "hi", 100).serialize())
        assertNotNull("an app that knows about readers always says who, even nobody", message.oversight)
        assertTrue(message.oversight!!.isEmpty())
        assertNull(Monitoring.openDirect(recordFor(mom, message), mom).text)
    }

    /** The copies are no part of what is signed, so a box may hand the message on without them. */
    @Test fun theSignatureHoldsWithoutTheCopies() {
        val sent = Chat.buildDirectMessage(kid, friend.memberPubkey, "hi", 100, parents)
        val passedOn = TinyMessage.parse(sent.copy(oversight = null).serialize())
        assertNull(passedOn.oversight)
        assertArrayEquals(Digests.messageDigest(sent.header, sent.payloadCiphertext), Digests.messageDigest(passedOn.header, passedOn.payloadCiphertext))
        assertArrayEquals(sent.signature, passedOn.signature)
        assertEquals(ThreadIds.itemId(sent), ThreadIds.itemId(passedOn))
    }

    @Test fun aGroupMessageNamesNoReaders() {
        val sessions = GroupSessions(kid)
        val (session, _) = sessions.createOwn(ByteArray(16) { 1 })
        assertNull(Chat.buildSessionMessage(kid, session, listOf(friend.memberPubkey), "hi", 100).oversight)
    }

    @Test fun theBoxSaysWhoReadsAChat() {
        val message = Chat.buildDirectMessage(kid, friend.memberPubkey, "hi", 100).copy(oversight = null)
        val box = Identity.generate("Box")
        val readers = ProtoWriter.concat(
            ProtoWriter.messageField(1, ProtoWriter.bytesField(1, mom.memberPubkey)),
            ProtoWriter.messageField(1, ProtoWriter.concat(ProtoWriter.bytesField(1, box.memberPubkey), ProtoWriter.boolField(2, true))),
            ProtoWriter.bytesField(2, kid.memberPubkey),
        )
        val list = MessageList.parse(ProtoWriter.concat(ProtoWriter.messageField(1, message.serialize()), ProtoWriter.varintField(2, 1), ProtoWriter.messageField(3, readers)))
        assertEquals(1, list.messages.size)
        assertEquals(listOf(ChatReaders.Reader(mom.memberHex()), ChatReaders.Reader(box.memberHex(), isBox = true)), list.readers.readers)
        assertEquals(listOf(kid.memberHex()), list.readers.monitoredHex)
        // An older box says nothing.
        assertTrue(MessageList.parse(ProtoWriter.messageField(1, message.serialize())).readers.readers.isEmpty())
    }

    @Test fun theNoteNamesWhoeverReads() {
        val names = mapOf(mom.memberHex() to "Mom", dad.memberHex() to "Dad")
        fun note(vararg readers: ChatReaders.Reader) = ChatReaders(readers.toList()).note { names[it] }
        val box = ChatReaders.Reader("ee", isBox = true)
        assertNull(note())
        assertEquals("Mom can also read this chat.", note(ChatReaders.Reader(mom.memberHex())))
        assertEquals("Mom and Dad can also read this chat.", parents.note { names[it] })
        assertEquals("Mom, Dad and a family helper can also read this chat.",
            note(*parents.readers.toTypedArray(), ChatReaders.Reader("99")))
        assertEquals("Mom can also read this chat. The family box checks it for safety.", note(ChatReaders.Reader(mom.memberHex()), box))
        assertEquals("The family box checks this chat for safety.", note(box))
        assertFalse(ChatReaders.CHANGED.contains("409"))
    }
}
