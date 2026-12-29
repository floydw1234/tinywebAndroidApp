package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Chat
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.ProtoWriter
import win.tinyweb.wire.SenderSession
import win.tinyweb.wire.TinyMessage
import java.io.File

/** Chats that are kept for good, on the screen: scrolled up page by page to their first message. */
class KeptChatsUiTest {
    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    private val box = LocalBox { path -> if (path.endsWith("/content/recent")) """{"envelopes":[]}""" else null }
    private val meId = Identity.generate("Me").copy(enrolled = true, nodeBaseUrl = "${box.url}/a")
    private val mom = Identity.generate("Mom")
    private val group = NodeGroup("ab".repeat(16), "Trip", meId.memberHex(), listOf(meId.memberHex(), mom.memberHex()))
    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "kept-chats-test")
    }

    @After fun stop() { ActiveCallRegistry.clear(); box.stop() }

    private fun model() = PhoneModel(app, Saved(listOf(Family(meId, null))), Dispatchers.Unconfined).current.value

    private fun page(messages: List<TinyMessage>, older: String): ByteArray = ProtoWriter.concat(
        *messages.map { ProtoWriter.bytesField(1, it.serialize()) }.toTypedArray(),
        ProtoWriter.bytesField(4, older.toByteArray()),
    )

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test fun scrollingUpReadsAChatToItsBeginning() {
        val sent = (0 until 6).map { Chat.buildDirectMessage(mom, meId.memberPubkey, "m$it", 1_700_000_000L + it) }
        var down = false
        box.bytesForTarget = { target ->
            when {
                "/messages/conversation?" !in target -> null
                "before=" !in target -> page(listOf(sent[5], sent[4]), "4.4")
                down -> null
                "before=4.4" in target -> page(listOf(sent[3], sent[2]), "2.2")
                else -> page(listOf(sent[1], sent[0]), "")
            }
        }
        val model = model()
        fun texts() = model.state.value.chatLines.map { it.text }
        model.chats.openDirectChat(NodeUser(mom.memberHex(), "Mom"))
        eventually("the newest") { texts() == listOf("m4", "m5") }
        model.chats.loadOlderMessages()
        eventually("a page on top") { texts() == listOf("m2", "m3", "m4", "m5") }
        assertEquals(2, model.state.value.chatLinesOnTop)
        eventually("ready for the next") { model.state.value.chatOlderLoad == OlderLoad.IDLE }

        down = true
        model.chats.loadOlderMessages()
        eventually("it says so") { model.state.value.chatOlderLoad == OlderLoad.FAILED }
        model.chats.pollChat()
        assertEquals(listOf("m2", "m3", "m4", "m5"), texts())
        down = false
        model.chats.loadOlderMessages()
        eventually("the beginning") { texts() == (0 until 6).map { "m$it" } && model.state.value.chatOlder == "" }

        model.chats.openDirectChat(NodeUser(mom.memberHex(), "Mom"))
        eventually("opened anew at its newest") { texts() == listOf("m4", "m5") && model.state.value.chatLinesOnTop == 0 }
    }

    @Test fun aRunWithoutKeysIsOneLineAndTheGroupIsReadFromItsOwnPages() {
        val (session, _) = SenderSession.create(win.tinyweb.wire.Hex.decode(group.groupIdHex), mom.memberPubkey)
        val locked = (0 until 3).map { Chat.buildSessionMessage(mom, session, listOf(meId.memberPubkey), "secret", 1_700_000_000L + it) }
        box.bytesForTarget = { target -> if ("/messages/group?" in target) page(locked.reversed(), "") else null }
        val model = model()
        model.chats.openGroupChat(group)
        eventually("the group's own page") { model.state.value.chatLines.size == 3 }
        val lines = model.state.value.chatLines
        assertTrue(lines.all { it.lacksKey })
        assertEquals(listOf(lines.last()), withoutRunsLackingKeys(lines))
        assertTrue(box.targets.any { "/content/recent?" in it && "sessions=${win.tinyweb.wire.Hex.encode(session.sessionId)}" in it })
        assertTrue(box.targets.any { "/groups/keys?" in it })
    }

    @Test fun theScreenKeepsItsPlace() {
        val chat = listOf("src/main/java/win/tinyweb/tinyweb/ChatScreen.kt", "app/src/main/java/win/tinyweb/tinyweb/ChatScreen.kt")
            .map { File(it) }.first { it.isFile }.readText()
        // The list holds on to the message on top by its key, so every row needs its own.
        assertTrue(chat.contains("items(shown, key = { it.id })"))
        assertTrue("a page on top is no new message to scroll to", chat.contains("s.chatLines.size - s.chatLinesOnTop"))
    }
}
