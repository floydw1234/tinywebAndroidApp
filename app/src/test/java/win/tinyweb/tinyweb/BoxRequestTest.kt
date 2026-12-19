package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodeUser
import java.io.File

/**
 * The one request runner (Dec 18, 2026): an action that cannot reach
 * the box says so on screen. It never returns quietly.
 */
class BoxRequestTest {

    private object NoFamilies : FamilyStorage {
        override fun loadAll() = emptyList<Family>()
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) = Unit
        override fun clear() = Unit
    }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "box-request-test")
    }
    private val member = "ab".repeat(32)

    /** A phone with nobody signed in. */
    private fun model() = PhoneModel(app, NoFamilies, Dispatchers.Unconfined).current.value

    private fun AppViewModel.eventually(what: String, check: (UiState) -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check(state.value)) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun actionsInTheSharedRunnerSaySoAndStopBeingBusy() {
        val model = model()
        model.createEvent("Picnic", 100, 200)
        model.eventually("event error") { it.error == HumanError.NOT_CONNECTED && !it.busy }
        model.sendMessage("hello")
        model.eventually("message error") { it.error == HumanError.NOT_CONNECTED && !it.busy }
    }

    @Test
    fun actionsWithTheirOwnErrorSpotUseIt() {
        val model = model()
        model.sendFeedComment(member, "nice")
        model.eventually("comment") { it.feedCommentErrors[member] == HumanError.NOT_CONNECTED }
        model.setFamilyVisibilityLevel(member, win.tinyweb.wire.VisibilityLevel.FULL)
        model.eventually("visibility") { it.familyVisibilityError == HumanError.NOT_CONNECTED }
        model.postRsvp("e1", win.tinyweb.wire.EventRsvps.GOING_STATUS)
        model.eventually("rsvp") { it.rsvpErrorsByEvent.containsValue(HumanError.NOT_CONNECTED) }
        assertTrue("the answer buttons come back", model.state.value.rsvpPostingEventIds.isEmpty())
        model.postAnnouncement("Dinner!")
        model.eventually("announcement") { it.intercomNotice == HumanError.NOT_CONNECTED }
        model.createChore("Dishes", member, win.tinyweb.wire.ChoreRepeat.NONE)
        model.eventually("chore") { it.choreNotice == HumanError.NOT_CONNECTED && it.chorePostingIds.isEmpty() }
        model.removeBackupKey()
        model.eventually("backup key") { it.backupKeyError == HumanError.NOT_CONNECTED && !it.isBackupKeyBusy }
        assertNull("not in the app-wide banner too", model.state.value.error)
    }

    /** Typed text is cleared by the sent callback, so it must not run on failure. */
    @Test
    fun typedTextIsKeptWhenSendingFails() {
        val model = model()
        val cleared = mutableListOf<String>()
        model.sendMessage("hello") { cleared += "message" }
        model.eventually("message") { it.error != null && !it.busy }
        model.createEvent("Picnic", 100, 200) { cleared += "event" }
        model.eventually("event") { it.error != null && !it.busy }
        model.games.sendGameChat(member, "gg") { cleared += "game chat" }
        model.eventually("game chat") { it.error != null && !it.busy }
        model.sendFeedComment(member, "nice") { cleared += "comment" }
        model.eventually("comment") { it.feedCommentErrors.isNotEmpty() && it.feedCommentPosting.isEmpty() }
        assertEquals(emptyList<String>(), cleared)
    }

    @Test
    fun noComposerClearsItsTextBeforeTheBoxAnswers() {
        val screens = listOf("MainActivity.kt", "TvPlayerScreen.kt").joinToString("\n") { name ->
            listOf("src/main", "app/src/main").map { File("$it/java/win/tinyweb/tinyweb/$name") }.first { it.exists() }.readText()
        }
        for (call in listOf("sendMessage", "sendFeedComment", "sendGameChat", "sendCouchChat", "createEvent", "updateEvent", "createChore", "postTelephonePhrase", "postPromptGuess")) {
            val uses = Regex("""vm\.(?:games\.)?$call\([^\n]*""").findAll(screens).map { it.value }.filter { "emoji" !in it }.toList()
            assertTrue("$call is used", uses.isNotEmpty())
            uses.forEach { assertTrue("$call must clear from its callback: $it", Regex("""\) \{ (if \(|onDismiss\(\))""").containsMatchIn(it)) }
        }
    }

    @Test
    fun aMissingIdentityReadsTheSameEverywhere() {
        val missing = win.tinyweb.wire.NotConnectedException()
        assertEquals("Not connected to the family box.", HumanError.forThrowable(missing))
        assertEquals(HumanError.NOT_CONNECTED, remoteBoxMessage(missing))
        assertEquals("Chess didn't set out — not connected to the family box.", setOutErrorMessage(missing, "Chess"))
    }

    /** Background loads that still stop quietly: the next slice. No action a person taps may join them. */
    private val stillQuiet = setOf(
        "connectGroupPair", "decryptMonitoringText", "ensureCallMachine",
        "fetchRelayServers", "fetchTelephoneDrawing", "fetchWallPhotoImage",
        "forgetNeighborhoodLocally", "handleCallWake", "loadAnnouncements",
        "loadBackupKeyStatus", "loadChatInternal", "loadChores",
        "loadEvents", "loadFeedComments", "loadFrontDoorInbox",
        "loadHouseInternal", "loadLocationsThrowing", "loadMonitoringMember",
        "loadMonitoringOlder", "loadMonitoringThreadInitial", "loadNeighborhoodMembers",
        "loadPeoplePermissions", "loadRemoteInviteState", "loadSyncStatus",
        "loadTelephoneDrawing", "loadTvInternal", "loadWatch",
        "locateMonitoringTarget", "pushFamilyRosterInternal", "reconcileGroupMesh",
        "reconcileTvAutoOff", "refreshGroupCallNotes",
        "refreshGroupCallNotesSuspending", "refreshHostPendingVisits", "refreshLobbyPresenceSuspending",
        "refreshMissedNotes", "refreshNow", "refreshPhotoPostsInternal", "refreshRemoteInviteStatus",
        "rereadPermissions", "resolveChatMedia", "saveWatchProgress", "sendSignal",
        "startCallPolling",
    )

    @Test
    fun noNewSilentStopWithoutAnIdentity() {
        val files = listOf("AppViewModel.kt", "GamesController.kt").map { name ->
            listOf("src/main", "app/src/main").map { File("$it/java/win/tinyweb/tinyweb/$name") }.first { it.exists() }
        }
        val name = Regex("""\bfun (?:<\w+> )?(\w+)\(""")
        var function = ""
        val quiet = mutableSetOf<String>()
        for (line in files.flatMap { it.readLines() }) {
            name.find(line)?.let { function = it.groupValues[1] }
            if ("identity() ?: return" in line) quiet += function
        }
        assertEquals("use request { id -> … } instead", emptySet<String>(), quiet - stillQuiet)
        assertEquals("already converted: take it off the list", emptySet<String>(), stillQuiet - quiet)
    }
}
