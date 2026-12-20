package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.ChoreRepeat
import win.tinyweb.wire.Identity
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * How long a text may be is the box's to say: the phone sends what was
 * typed, shows the box's answer and keeps the typed text.
 */
class TextLimitsTest {

    private class Saved(val families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) = Unit
        override fun clear() = Unit
    }

    private val answers = ConcurrentHashMap<String, String>()
    private val server = LocalBox { answers[it] }
    @After fun stop() = server.stop()

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "text-limits-test")
    }

    private val me = Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a")
    private val someHex = "bb".repeat(32)
    private val long = "x".repeat(6000)
    private var cleared = false

    private fun model(householdName: String? = "The Ays") =
        PhoneModel(app, Saved(listOf(Family(me, null, householdName = householdName))), Dispatchers.Unconfined).current.value

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun boxSaysTooLong(what: String, path: String = "/a/content/submit") {
        answers[path] = LocalBox.refusal("too_long", "That $what is too long.", status = 400)
    }

    /** The whole text reached the box and nothing typed was thrown away. */
    private fun assertSentWholeAndKept(path: String = "/a/content/submit") {
        assertTrue("the box was asked", server.sentBytes.any { it.first == path && String(it.second, Charsets.ISO_8859_1).contains(long) })
        assertFalse("typed text is kept", cleared)
    }

    @Test
    fun announcement() {
        boxSaysTooLong("announcement")
        val model = model()
        model.intercom.postAnnouncement(long) { cleared = true }
        eventually("refused") { model.state.value.intercomNotice == "That announcement is too long." }
        assertSentWholeAndKept()
    }

    @Test
    fun choreName() {
        boxSaysTooLong("chore name")
        val model = model()
        model.choreChart.createChore(long, someHex, ChoreRepeat.NONE) { cleared = true }
        eventually("refused") { model.state.value.choreNotice == "That chore name is too long." }
        assertSentWholeAndKept()
    }

    @Test
    fun photoComment() {
        boxSaysTooLong("comment")
        val model = model()
        model.photos.sendFeedComment(someHex, long) { cleared = true }
        eventually("refused") { model.state.value.feedCommentErrors[someHex] == "That comment is too long." }
        assertSentWholeAndKept()
    }

    @Test
    fun tvChatLine() {
        answers["/a/watch/tv"] = """{"item_id":"$someHex","status":"playing","session_id":"${"cc".repeat(16)}","position_seconds":0,"stamped_at":1,"updated_at":1}"""
        val model = model()
        model.watch.loadTv()
        eventually("the TV is on") { model.state.value.tvState?.isOn == true }
        boxSaysTooLong("message")
        model.watch.sendCouchChat(long) { cleared = true }
        eventually("refused") { model.state.value.tvRefusal == "That message is too long." }
        eventually("can try again") { !model.state.value.couchChatSending }
        assertSentWholeAndKept()
    }

    @Test
    fun gameChatLine() {
        boxSaysTooLong("message")
        val model = model()
        model.games.sendGameChat("cc".repeat(16), long) { cleared = true }
        eventually("refused") { model.state.value.error == "That message is too long." }
        assertSentWholeAndKept()
    }

    /** Nothing is founded under a name the box would not take. */
    @Test
    fun familyNameForFounding() {
        boxSaysTooLong("family name", "/a/household/config")
        val model = model(householdName = null)
        model.frontDoor.foundNeighborhood("Maple Street", long)
        eventually("refused") { model.state.value.foundingError != null }
        assertEquals("Could not save your family name: That family name is too long.", model.state.value.foundingError)
        assertSentWholeAndKept("/a/household/config")
        assertFalse(server.asked.any { it == "POST /a/neighborhoods/create" })
    }
}
