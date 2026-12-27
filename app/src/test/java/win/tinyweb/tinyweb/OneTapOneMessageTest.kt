package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeUser
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * Dec 26: Send stayed on after a tap, so one message could go out twice.
 * Send followed the app-wide busy flag, which any other action clears when
 * it finishes, and sending itself had no guard. Now one tap sends one
 * message; Send is off until the box answers; the words stay on failure.
 */
class OneTapOneMessageTest {

    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var refuse = false
    private val server = LocalBox { path ->
        when {
            path.endsWith("/messages/submit") || path.endsWith("/content/submit") -> {
                hold?.await()
                if (refuse) """403 {"error":"Refused for the test"}""" else "{}"
            }
            else -> null
        }
    }
    @After fun stop() { hold?.countDown(); ActiveCallRegistry.clear(); server.stop() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "one-tap-test")
    }
    private val me = Family(Identity.generate("Me").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null)
    private val partner = NodeUser(Identity.generate("You").memberHex(), "You")

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun submits(path: String) = server.asked.count { it == "POST /a$path" }

    @Test
    fun twoQuickTapsSendOneMessageAndTheSameWordsCanBeSentAgainLater() {
        val model = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value
        model.chats.openDirectChat(partner)
        hold = CountDownLatch(1)
        var cleared = 0
        model.chats.sendMessage("hello") { cleared++ }
        eventually("first on its way") { submits("/messages/submit") == 1 }
        assertTrue("Send is off while it goes", model.state.value.isSendingText)
        // A second tap, and the keyboard's Send, while the first is on its way.
        model.chats.sendMessage("hello") { cleared++ }
        model.chats.sendMessage("hello") { cleared++ }
        // Something else in the app finishing must not turn Send back on.
        model.calendar.createEvent("Picnic", 100, 200)
        eventually("other action done") { !model.state.value.busy }
        assertTrue(model.state.value.isSendingText)
        hold!!.countDown()
        eventually("sent") { !model.state.value.isSendingText }
        Thread.sleep(200)
        assertEquals("one tap, one message", 1, submits("/messages/submit"))
        assertEquals(1, cleared)
        // Later, the same words again are a new message.
        hold = null
        model.chats.sendMessage("hello") { cleared++ }
        eventually("second sent") { submits("/messages/submit") == 2 && !model.state.value.isSendingText }
    }

    @Test
    fun aFailedSendKeepsTheWordsAndSendWorksAgain() {
        val model = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value
        model.chats.openDirectChat(partner)
        refuse = true
        var cleared = 0
        model.chats.sendMessage("hello") { cleared++ }
        eventually("refused") { submits("/messages/submit") == 1 && !model.state.value.isSendingText }
        assertEquals("the words stay in the box", 0, cleared)
        assertTrue(model.state.value.error != null)
        refuse = false
        model.chats.sendMessage("hello") { cleared++ }
        eventually("sent") { cleared == 1 }
        assertFalse(model.state.value.isSendingText)
    }

    @Test
    fun gameChatTooSendsOneLinePerTap() {
        val model = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value
        hold = CountDownLatch(1)
        val game = "cd".repeat(16)
        model.games.sendGameChat(game, "gg")
        eventually("first on its way") { submits("/content/submit") == 1 }
        model.games.sendGameChat(game, "gg")
        assertTrue(model.state.value.isSendingGameChat)
        hold!!.countDown()
        eventually("sent") { !model.state.value.isSendingGameChat }
        Thread.sleep(200)
        assertEquals(1, submits("/content/submit"))
    }

    @Test
    fun everyTextComposerUsesItsOwnSendingFlag() {
        val chat = File("src/main/java/win/tinyweb/tinyweb/ChatScreen.kt").readText()
        assertTrue(chat.contains("enabled = !s.isSendingText && !s.isSendingChatMedia && (draft.isNotBlank() || chatAttachment != null)"))
        val game = File("src/main/java/win/tinyweb/tinyweb/GameMatchScreen.kt").readText()
        assertTrue(game.contains("enabled = !s.isSendingGameChat && chatText.isNotBlank()"))
        val tv = File("src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt").readText()
        assertTrue(tv.contains("enabled = !s.couchChatSending && chatText.isNotBlank()"))
    }
}
