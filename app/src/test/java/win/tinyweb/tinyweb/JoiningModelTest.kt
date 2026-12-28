package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Getting into a family, letting others in, and sharing where you are:
 * what this phone sends to the box and shows, whichever class holds the
 * code. The Bluetooth meeting itself needs two phones.
 */
class JoiningModelTest {

    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    private val answers = ConcurrentHashMap<String, String>()
    private val server = LocalBox { answers[it] }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    @After fun stop() { server.stop(); main.close() }
    /** Runs on one thread, as a phone's main thread does. */
    private fun <T> on(work: suspend () -> T): T = runBlocking(main) { work() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "joining-model-test")
    }
    private val me = Family(Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null)
    private val newBox = "${server.url}/b"

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!on { check() }) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun phone(saved: Saved) = on { PhoneModel(app, saved, main) }

    // Entry codes now accept only https:// box addresses (EntryCode.isValidNodeUrl
    // is the one owner in wire Presence.kt), and the fake box here is loopback
    // http, so post-acceptance flows inject the route a successful scan would
    // have produced, through the same withScannedEntryRoute transition the scan
    // uses. Http rejection itself is covered in wire PresenceTest /
    // InvitePayloadTest and in aScannedHttpBoxAddressIsTurnedAway below.
    private fun scanned(phone: PhoneModel, route: EntryRoute) {
        val field = AppViewModel::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(phone.model) as kotlinx.coroutines.flow.MutableStateFlow<UiState>
        flow.value = flow.value.withScannedEntryRoute(route)
    }
    private val PhoneModel.model get() = current.value
    private val PhoneModel.state get() = current.value.state.value
    private fun sentTo(path: String) = server.sent.filter { it.first == path }.map { it.second }

    @Test
    fun settingUpAFamilyOnTheScannedBox() {
        val saved = Saved(listOf(me)); val phone = phone(saved)
        answers["/b/setup/status"] = """{"fresh":true,"member_count":0}"""
        answers["/b/node/info"] = """{"tls_cert_sha256":"${"ab".repeat(32)}"}"""
        answers["/b/setup/founder"] = "{}"
        on { scanned(phone, EntryRoute.Setup(newBox)) }
        on { phone.model.joining.submitScannedEntry(" Bee ") }
        eventually("in") { saved.families.size == 2 }
        val fam = saved.families.last()
        assertEquals(listOf("Bee", newBox), listOf(fam.identity.displayName, fam.identity.nodeBaseUrl))
        assertTrue(fam.identity.enrolled)
        assertNotNull(fam.recoverySecretHex)
        assertEquals(fam.id, phone.model.familyId)
        assertTrue(sentTo("/b/setup/founder").single().contains("\"display_name\":\"Bee\""))
        assertFalse(sentTo("/b/setup/founder").single().contains("setup_code"))
        assertTrue("the first family's box is not asked", server.asked.none { it.startsWith("POST /a/setup") })
    }

    @Test
    fun aNewBoxGetsTheCodeItShows() {
        val saved = Saved(emptyList()); val phone = phone(saved)
        answers["/b/setup/status"] = """{"fresh":true,"member_count":0,"needs_setup_code":true}"""
        answers["/b/node/info"] = """{"tls_cert_sha256":"${"ab".repeat(32)}"}"""
        answers["/b/setup/founder"] = LocalBox.refusal("setup_code_needed", "That is not this box's setup code. The box shows it when it starts.")
        on { scanned(phone, EntryRoute.Setup(newBox)) }
        assertFalse(phone.state.setupNeedsCode)
        on { phone.model.joining.submitScannedEntry("Bee") }
        eventually("asked") { phone.state.setupNeedsCode && !phone.state.busy }
        assertEquals(SETUP_CODE_MISSING, phone.state.error)
        assertTrue("nothing is tried without it", sentTo("/b/setup/founder").isEmpty())

        on { phone.model.joining.submitScannedEntry("Bee", " abcd-efgh ") }
        eventually("refused") { sentTo("/b/setup/founder").size == 1 && !phone.state.busy }
        assertEquals("That is not this box's setup code. The box shows it when it starts.", phone.state.error)
        assertTrue(sentTo("/b/setup/founder").single().contains("\"setup_code\":\"abcd-efgh\""))
        assertNotNull("the person can correct it", phone.state.entryRoute)
        assertTrue(saved.families.isEmpty())

        // From the QR there is nothing to type.
        answers["/b/setup/founder"] = "{}"
        on { scanned(phone, EntryRoute.Setup(newBox, "WXYZ-2345")) }
        assertFalse(phone.state.setupNeedsCode)
        on { phone.model.joining.submitScannedEntry("Bee") }
        eventually("in") { saved.families.size == 1 }
        assertTrue(sentTo("/b/setup/founder").last().contains("\"setup_code\":\"WXYZ-2345\""))
    }

    @Test
    fun aBoxThatIsAlreadySetUpTurnsSetupAway() {
        val saved = Saved(emptyList()); val phone = phone(saved)
        answers["/b/setup/status"] = """{"fresh":false,"member_count":3}"""
        on { scanned(phone, EntryRoute.Setup(newBox)) }
        on { phone.model.joining.submitScannedEntry("Bee") }
        eventually("turned away") { phone.state.error?.contains("already set up") == true && !phone.state.busy }
        assertTrue(saved.families.isEmpty())
    }

    @Test
    fun aScannedHttpBoxAddressIsTurnedAway() {
        val phone = phone(Saved(listOf(me)))
        on { phone.model.joining.openEntryScanner() }
        on { phone.model.joining.handleScannedEntryCode("tinyweb://v1/setup?node=" + java.net.URLEncoder.encode(newBox, "UTF-8")) }
        assertNull(phone.state.entryRoute)
        assertEquals("That code does not say where your family box is. Ask for a fresh code and try again.", phone.state.scanMessage)
    }

    @Test
    fun aCodeThatIsNotOursSaysSo() {
        val phone = phone(Saved(listOf(me)))
        on { phone.model.joining.openEntryScanner() }
        assertEquals(Screen.SCAN_ENTRY, phone.state.screen)
        on { phone.model.joining.handleScannedEntryCode("https://example.test/") }
        assertEquals(Screen.SETTINGS, phone.state.screen)
        assertNotNull(phone.state.scanMessage)
        assertNull(phone.state.entryRoute)
    }

    private fun joining(saved: Saved): PhoneModel {
        val phone = phone(saved)
        answers["/b/enroll/begin"] = """{"code":"PAIR","device_cert":"aa","status":"pending","expires_at":99}"""
        answers["/b/enroll/status"] = """{"status":"pending","expires_at":99}"""
        on { scanned(phone, EntryRoute.Invite(newBox, "77".repeat(16))) }
        on { phone.model.joining.submitScannedEntry("Bee") }
        eventually("waiting") { phone.state.screen == Screen.PENDING }
        return phone
    }

    @Test
    fun joiningWaitsUntilAParentSaysYes() {
        val saved = Saved(emptyList()); val phone = joining(saved)
        assertEquals("PAIR", phone.state.pairingCode)
        assertEquals("PAIR", saved.families.single().pairingCode)
        assertFalse(saved.families.single().identity.enrolled)
        assertTrue(sentTo("/b/enroll/begin").single().contains("77".repeat(16)))
        on { phone.model.joining.pollEnrollment() }
        eventually("asked") { phone.state.enrollmentStatus == "pending" }
        assertEquals(Screen.PENDING, phone.state.screen)

        answers["/b/enroll/status"] = """{"status":"approved"}"""
        on { phone.model.joining.pollEnrollment() }
        eventually("in") { phone.state.screen == Screen.HOUSE }
        assertTrue(saved.families.single().identity.enrolled)
        assertNull(phone.state.pairingCode)
    }

    /** A kid's friend who joins as a fledgling hears it when the box says so, once (Will, Dec 28). */
    @Test
    fun aFledglingIsToldThatParentsCanReadChats() {
        for ((said, told) in listOf(",\"parents_read_chats\":true" to true, ",\"parents_read_chats\":false" to false, "" to false)) {
            val phone = joining(Saved(emptyList()))
            assertFalse(phone.tellsParentsReadChats.value)
            answers["/b/enroll/status"] = """{"status":"approved"$said}"""
            on { phone.model.joining.pollEnrollment() }
            eventually("in") { phone.state.screen == Screen.HOUSE }
            assertEquals(said, told, on { phone.tellsParentsReadChats.value })
            on { phone.toldParentsReadChats() }
            assertFalse(phone.tellsParentsReadChats.value)
        }
    }

    @Test
    fun aJoinThatRanOutSaysSoAndCanBeLeft() {
        val saved = Saved(listOf(me)); val phone = joining(saved)
        answers["/b/enroll/status"] = """{"status":"expired"}"""
        on { phone.model.joining.pollEnrollment() }
        eventually("told") { phone.state.notice == "This join request has expired. Join again to get a fresh one." }
        on { phone.model.joining.abandonJoin() }
        assertEquals(me.id, phone.model.familyId)
        assertEquals(listOf(me.id), saved.families.map { it.id })
    }

    @Test
    fun anInviteOnScreenIsKeptWhileFreshAndNamesWhoIsWaiting() {
        val saved = Saved(listOf(me)); val phone = phone(saved)
        on { phone.model.lettingIn.openParentInvite() }
        val invite = checkNotNull(phone.state.parentInviteId)
        assertEquals(invite, saved.families.single().parentInviteId)
        assertEquals(EntryCode.inviteString("${server.url}/a", invite), phone.model.lettingIn.parentInvitePayload())
        assertNotNull(phone.model.lettingIn.parentInviteCaption())
        answers["/a/enroll/pending"] = """{"capabilities":{"can_approve":true},"pending":[
            {"status":"pending","display_name":"Cy","code_hash":"${"11".repeat(32)}","invite_id":"$invite"},
            {"status":"pending","display_name":"Other","code_hash":"${"22".repeat(32)}","invite_id":"${"99".repeat(16)}"}]}"""
        eventually("Cy is waiting") { phone.state.expectedJoinerName == "Cy" }
        on { phone.model.lettingIn.closeParentInvite() }
        on { phone.model.lettingIn.openParentInvite() }
        assertEquals(invite, phone.state.parentInviteId)
        on { phone.model.lettingIn.closeParentInvite() }
        val asked = server.asked.count { it == "GET /a/enroll/pending" }
        Thread.sleep(2300)
        assertTrue("closed, so it stops asking", server.asked.count { it == "GET /a/enroll/pending" } <= asked + 1)
    }

    @Test
    fun makingARemoteInviteJoiningWithItAndCancellingIt() {
        val saved = Saved(listOf(me)); val phone = phone(saved)
        answers["/a/enroll/remote-invite"] = """{"invite_id":"${"33".repeat(16)}"}"""
        on { phone.model.remoteInvites.createRemoteInvite("user", "resident", null) }
        eventually("made") { phone.state.remoteInviteWords != null && !phone.state.isRemoteInviteBusy }
        val words = phone.state.remoteInviteWords!!; val link = phone.state.remoteInviteLink!!
        assertEquals(3, words.size)
        val inviteId = phone.state.remoteInviteStatus!!.inviteId
        assertTrue(sentTo("/a/enroll/remote-invite").single().contains(inviteId))
        assertFalse("the words never leave the phone", sentTo("/a/enroll/remote-invite").single().contains(words[0] + " " + words[1]))
        on { phone.model.remoteInvites.hideRemoteInviteWords() }
        assertNull(phone.state.remoteInviteWords)

        // Someone else's phone opens it.
        val theirs = Saved(emptyList()); val other = phone(theirs)
        // The link names the box (its own address, /join at the root) and the invite, nothing else.
        assertEquals("${server.url}/join#$inviteId", link)
        on { other.model.joining.openInviteLink(link) }
        assertEquals(server.url, other.state.remoteJoinLink?.nodeBase)
        assertEquals(inviteId, other.state.remoteJoinLink?.inviteId)
        assertEquals(Screen.FIRST_RUN, other.state.screen)
        assertTrue(other.state.remoteJoinOpen)
        assertTrue("a link only fills in the screen", server.asked.none { it.contains("remote-redeem") })
        on { other.model.joining.submitRemoteRedeem(words.joinToString(" "), " ") }
        assertEquals("Enter your name.", other.state.remoteJoinError)
        on { other.model.joining.submitRemoteRedeem(words.take(2).joinToString(", "), "Dee") }
        assertEquals("Enter all three words.", other.state.remoteJoinError)
        // The link's box address is the fake box's loopback http:// address, so
        // the one box-address owner (EntryCode.isValidNodeUrl) now turns the
        // redeem away before any traffic: only https:// links may redeem.
        // A successful redeem over the wire is covered at NodeClient level in
        // wire RemoteInviteTest.
        answers["/a/enroll/remote-redeem"] = """{"status":"enrolled"}"""
        on { other.model.joining.submitRemoteRedeem(words.joinToString(", ").uppercase(), "Dee") }
        assertEquals("That link does not say where the family box is. Paste the whole link and try again.", other.state.remoteJoinError)
        assertTrue(theirs.families.isEmpty())
        assertTrue(sentTo("/a/enroll/remote-redeem").isEmpty())

        answers["/a/enroll/remote-invite/cancel"] = """{"status":"cancelled"}"""
        on { phone.model.remoteInvites.cancelRemoteInvite() }
        eventually("cancelled") { phone.state.remoteInviteStatus == null }
        assertNull(phone.state.remoteInviteLink)
        assertTrue(sentTo("/a/enroll/remote-invite/cancel").single().contains(inviteId))
    }

    @Test
    fun aRemoteInviteTheBoxRefusesSaysWhy() {
        val phone = phone(Saved(listOf(me)))
        on { phone.model.remoteInvites.createRemoteInvite("fledgling", "resident", null) }
        assertNotNull(phone.state.remoteInviteError)
        assertTrue(sentTo("/a/enroll/remote-invite").isEmpty())
        answers["/a/family/remote-add"] = LocalBox.refusal("not_founder", "Only the founder can do that.")
        on { phone.model.remoteInvites.setRemoteAdd(true) }
        eventually("told") { !phone.state.isRemoteInviteBusy && phone.state.remoteInviteError?.contains("founder") == true }
    }

    @Test
    fun aTappedLinkOpensTheJoinScreenWhateverThePhoneHolds() {
        val id = "44".repeat(16)
        // A family already here: Add another family, filled in.
        val phone = phone(Saved(listOf(me)))
        on { phone.model.joining.openInviteLink("https://box.tinyweb.win/join#$id") }
        assertEquals(Screen.ADD_FAMILY, phone.state.screen)
        assertEquals(win.tinyweb.wire.RemoteInviteLink("https://box.tinyweb.win", id), phone.state.remoteJoinLink)
        assertNull(phone.state.remoteJoinError)
        // The /join page's button, and an old link, land the same way.
        on { phone.model.joining.openInviteLink("tinyweb://join?box=https%3A%2F%2Fbox.tinyweb.win&invite=$id") }
        assertEquals(win.tinyweb.wire.RemoteInviteLink("https://box.tinyweb.win", id), phone.state.remoteJoinLink)
        on { phone.model.joining.openInviteLink("https://box.tinyweb.win/#/remote/$id/sealedpart") }
        assertEquals(win.tinyweb.wire.RemoteInviteLink("https://box.tinyweb.win", id), phone.state.remoteJoinLink)
        // Leaving it goes back to the house.
        on { phone.model.goHouse() }
        assertEquals(Screen.HOUSE, phone.state.screen)
        assertTrue(server.asked.none { it.contains("remote-redeem") })
    }

    @Test
    fun aFamilyStillWaitingGoesBackToWaitingAfterALink() {
        val phone = joining(Saved(emptyList()))
        on { phone.model.joining.openInviteLink("https://box.tinyweb.win/join#${"55".repeat(16)}") }
        assertEquals(Screen.ADD_FAMILY, phone.state.screen)
        assertEquals("55".repeat(16), phone.state.remoteJoinLink?.inviteId)
        on { phone.model.goHouse() }
        assertEquals(Screen.PENDING, phone.state.screen)
    }

    @Test
    fun aBrokenRemoteLinkIsExplainedAndClears() {
        val phone = phone(Saved(listOf(me)))
        on { phone.model.joining.handleRemoteInviteUrl("https://example.test/half-a-link") }
        assertEquals("That link is not a complete invite link. Paste the whole link and try again.", phone.state.remoteJoinError)
        on { phone.model.joining.clearRemoteJoin() }
        assertNull(phone.state.remoteJoinError)
    }

    @Test
    fun locationSharingIsTheFamilysOwnChoice() {
        val saved = Saved(listOf(me)); val phone = phone(saved)
        on { phone.model.location.setLocationPrecise(true) }
        assertTrue(saved.families.single().locationPrecise)
        on { phone.model.location.setLocationMode(LocationModes.WHILE_USING) }
        assertEquals(LocationModes.WHILE_USING, saved.families.single().locationMode)
        assertTrue(phone.state.locationMessage!!.startsWith("Sharing while you use TinyWeb."))
        on { phone.model.location.setLocationMode(LocationModes.OFF) }
        eventually("off") { phone.state.locationMessage?.startsWith("Location sharing is off.") == true }
        assertEquals(LocationModes.OFF, saved.families.single().locationMode)
        on { phone.model.location.openFamilyMap("bb") }
        assertEquals(listOf(Screen.FAMILY_MAP, "bb"), listOf(phone.state.screen, phone.state.mapFocusMemberHex))
    }
}
