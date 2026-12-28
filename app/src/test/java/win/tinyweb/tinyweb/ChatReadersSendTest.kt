package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ChatReaders
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.ProtoWriter
import win.tinyweb.wire.TinyMessage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Parents read a monitored kid's one-on-one chats (Will, Dec 28). The box
 * takes a message only when it is sealed for exactly who reads the chat;
 * nothing goes to someone new before the person writing has seen who.
 */
class ChatReadersSendTest {
    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    /** Who reads the chat now, as the box knows it. */
    @Volatile private var readers = emptyList<Identity>()
    private val kept = CopyOnWriteArrayList<TinyMessage>()

    private val server: LocalBox = LocalBox { path ->
        if (!path.endsWith("/messages/submit")) return@LocalBox null
        val message = TinyMessage.parse(server.sentBytes.last().second)
        val sealedFor = message.oversight?.map { it.recipientPubkey.toList() }?.toSet()
        if (sealedFor != readers.map { it.memberPubkey.toList() }.toSet()) {
            """409 {"error":"Who can read this chat has changed"}"""
        } else {
            kept.add(message)
            "{}"
        }
    }.also { box ->
        box.bytesAnswer = { path -> if (path.endsWith("/messages/conversation")) listing() else null }
    }

    private fun listing(): ByteArray {
        val said = readers.fold(ByteArray(0)) { out, r -> out + ProtoWriter.messageField(1, ProtoWriter.bytesField(1, r.memberPubkey)) }
        return kept.fold(ByteArray(0)) { out, m -> out + ProtoWriter.messageField(1, m.copy(oversight = null).serialize()) } +
            ProtoWriter.messageField(3, said)
    }

    @After fun stop() { ActiveCallRegistry.clear(); server.stop() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "chat-readers-test")
    }
    private val mom = Identity.generate("Mom")
    private val dad = Identity.generate("Dad")
    private val leo = NodeUser(Identity.generate("Leo").memberHex(), "Leo")

    private fun model(): AppViewModel {
        val me = Family(Identity.generate("Emma").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null)
        return PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value
    }

    private fun AppViewModel.readersShown() =
        state.value.chatReaders[leo.pubkeyHex.lowercase()]?.readers.orEmpty().map { it.pubkeyHex }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun submits() = server.sentBytes.count { it.first == "/a/messages/submit" }

    @Test
    fun aMessageIsSealedForWhoeverTheChatSaysReadsIt() {
        readers = listOf(mom, dad)
        val model = model()
        model.chats.openDirectChat(leo)
        eventually("the chat says who reads it") { model.readersShown() == listOf(mom.memberHex(), dad.memberHex()) }
        sendFromComposer(model, "hello")
        eventually("delivered") { kept.size == 1 }
        assertEquals("the first try is right", 1, submits())
    }

    @Test
    fun someoneNewReadsItOnlyAfterThePersonSendsAgain() {
        val model = model()
        model.chats.openDirectChat(leo)
        eventually("nobody reads it") { model.state.value.chatReaders.isNotEmpty() }
        readers = listOf(mom)
        sendFromComposer(model, "secret")
        eventually("held back") { model.state.value.outbox.singleOrNull()?.status == OutgoingStatus.FAILED }
        assertEquals(ChatReaders.CHANGED, model.state.value.error)
        assertEquals("the chat now says who", listOf(mom.memberHex()), model.readersShown())
        Thread.sleep(200)
        assertEquals("not sent again on its own", 1, submits())
        assertTrue(kept.isEmpty())
        model.chats.retrySend(model.state.value.outbox.single().localId)
        eventually("delivered") { kept.size == 1 }
    }

    @Test
    fun whenFewerReadItItGoesOutOnItsOwn() {
        readers = listOf(mom, dad)
        val model = model()
        model.chats.openDirectChat(leo)
        eventually("both read it") { model.readersShown().size == 2 }
        readers = emptyList()
        sendFromComposer(model, "hello")
        eventually("delivered") { kept.size == 1 }
        assertEquals(2, submits())
        assertTrue("no copy for anyone", kept.single().oversight!!.isEmpty())
        assertNull(model.state.value.error)
    }

    @Test
    fun theChatSaysWhoReadsItAboveTheMessageBox() {
        val members = listOf(leo, NodeUser(mom.memberHex(), "Mom"))
        fun note(vararg readers: ChatReaders.Reader) = chatReadersNote(
            UiState(chatPartner = leo, members = members, chatReaders = mapOf(leo.pubkeyHex.lowercase() to ChatReaders(readers.toList()))))
        assertNull(note())
        assertEquals("Mom can also read this chat.", note(ChatReaders.Reader(mom.memberHex())))
        assertNull("a group says nothing here", chatReadersNote(UiState(members = members)))
        val chat = File("src/main/java/win/tinyweb/tinyweb/ChatScreen.kt").readText()
        assertTrue(chat.contains("chatReadersNote(s)"))
    }
}
