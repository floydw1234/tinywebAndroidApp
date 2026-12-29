package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Capability
import win.tinyweb.wire.Identity
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The box says what a person may do; this phone shows that and asks again when it may have changed. */
class CapabilitiesModelTest {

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
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "capabilities-model-test")
    }
    private val hood = "${server.url}/a/d/hood"
    private val me = Family(
        Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null,
        householdName = "The Ays", neighborhoods = listOf(NeighborhoodMembership(hood, "hood")),
    )
    private val kid = "bb".repeat(32)

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun roles(mine: String, kidFlags: String = "") = """{"members":[
        {"capabilities":{"assignable_roles":[]},"member_pubkey":"${me.id}","role":"$mine","membership_kind":"resident"},
        {"capabilities":{$kidFlags},"member_pubkey":"$kid","role":"user","membership_kind":"resident"}]}"""

    private fun boxSays(yes: Boolean) {
        answers["/a/announcements"] = """{"announcements":[],"capabilities":{"can_post":$yes}}"""
        answers["/a/chores"] = """{"capabilities":{"can_manage":$yes},"chores":[]}"""
        answers["/a/household/config"] = """{"capabilities":{"can_edit":$yes,"can_represent_family":$yes},"enabled_apps":[]}"""
        answers["/a/family/monitoring"] = """{"capabilities":{"can_change":$yes,"can_use":$yes},"enabled":true}"""
        answers["/a/family/remote-add"] = """{"capabilities":{"can_change":$yes,"can_invite":$yes},"enabled":true}"""
        answers["/a/d/hood/announcements"] = """{"announcements":[],"capabilities":{"can_post":$yes}}"""
    }

    private fun UiState.everyFlag() = listOf(
        Capability.POST in announcementsCan, Capability.MANAGE in choresCan, Capability.EDIT in houseCan,
        Capability.USE in monitoringCan, Capability.INVITE in remoteAddCan,
    )
    private val all = List(5) { true }
    private val none = List(5) { false }

    private fun phone() = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined)
    private fun AppViewModel.rolesIn() = eventually("roles") { state.value.familyRoles.isNotEmpty() }

    @Test
    fun beingTheFounderUnlocksNothingTheBoxDidNotGrant() {
        answers["/a/family/roles"] = roles("founder")
        answers["/a/announcements"] = """{"announcements":[]}"""
        answers["/a/chores"] = """{"chores":[]}"""
        val model = phone().current.value
        model.rolesIn()
        model.refreshPermissions()
        eventually("asked") { server.asked.contains("GET /a/family/monitoring") }
        assertEquals(none, model.state.value.everyFlag())
        assertTrue(model.state.value.familyRoles.all { it.can.isEmpty })
    }

    @Test
    fun comingBackToTheAppAsksAgainHereAndInTheNeighborhoodOnScreen() {
        answers["/a/family/roles"] = roles("super_user")
        boxSays(true)
        val phone = phone()
        val home = phone.current.value
        home.rolesIn()
        home.openNeighborhood(hood)
        val open = home.openNeighborhood.value!!
        phone.refreshPermissions()
        eventually("allowed") { home.state.value.everyFlag() == all && Capability.POST in open.state.value.announcementsCan }

        boxSays(false)
        phone.refreshPermissions()
        eventually("no longer") { home.state.value.everyFlag() == none && open.state.value.announcementsCan.isEmpty }
    }

    @Test
    fun aBoxThatCannotBeReadLeavesTheLastAnswer() {
        answers["/a/family/roles"] = roles("super_user")
        boxSays(true)
        val phone = phone()
        val home = phone.current.value
        phone.refreshPermissions()
        eventually("allowed") { home.state.value.everyFlag() == all }
        answers.clear()
        server.asked.clear()
        phone.refreshPermissions()
        eventually("asked to the end") { server.asked.any { it.startsWith("GET /a/family/visibility") } }
        assertEquals(all, home.state.value.everyFlag())
    }

    @Test
    fun aRefusalIsInTheBoxsWordsKeepsWhatWasTypedAndUpdatesTheControls() {
        answers["/a/family/roles"] = roles("super_user")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        eventually("may post") { Capability.POST in model.state.value.announcementsCan && Capability.MANAGE in model.state.value.choresCan }

        // Demoted since: the phone still shows the control, the box says no.
        boxSays(false)
        answers["/a/content/submit"] = LocalBox.refusal("parent_only", "Only a parent may post a house announcement")
        var cleared = false
        model.intercom.postAnnouncement("Dinner!") { cleared = true }
        eventually("control gone") { model.state.value.everyFlag() == none }
        assertEquals("Only a parent may post a house announcement.", model.state.value.intercomNotice)
        assertFalse("typed text is kept", cleared)

        answers["/a/content/submit"] = LocalBox.refusal("parent_only", "Only a parent may manage chores")
        model.choreChart.createChore("Dishes", kid, win.tinyweb.wire.ChoreRepeat.NONE) { cleared = true }
        eventually("refused") { model.state.value.choreNotice == "Only a parent may manage chores." }
        eventually("can try again") { model.state.value.chorePostingIds.isEmpty() }
        assertFalse(cleared)
    }

    @Test
    fun askingAgainLeavesTheRefusalToBeRead() {
        answers["/a/family/roles"] = roles("super_user", """"can_remove":true""")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        answers["/a/family/remove"] = LocalBox.refusal("founder_only", "Only the founder may remove this member")
        answers["/a/family/roles"] = roles("super_user", """"can_remove":false""")
        server.asked.clear()
        model.people.removeFamilyMember(kid)
        eventually("asked again to the end") { server.asked.any { it.startsWith("GET /a/family/visibility") } }
        eventually("row updated") { model.state.value.familyRoles.none { Capability.REMOVE in it.can } }
        assertEquals("Only the founder may remove this member.", model.state.value.familyPermissionsError)
    }

    private val kidsPhone = win.tinyweb.wire.NodeDevice("cc".repeat(32), "iPhone", "active")

    @Test
    fun takingAPhoneOffOffersToClearThatPersonsBackup() {
        answers["/a/family/roles"] = roles("founder", """"can_revoke_devices":true""")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        answers["/a/devices/revoke"] = """{"status":"revoked","member_pubkey":"$kid","device_pubkey":"${kidsPhone.devicePubkey}","backup_key_updated_at":1798490000}"""
        answers["/a/members/backup-key"] = """{"status":"cleared"}"""
        model.people.revokeDevice(kid, kidsPhone)
        eventually("offered") { model.state.value.backupAfterRevoke == BackupAfterRevoke(kid, 1798490000L) }
        assertFalse(server.asked.contains("DELETE /a/members/backup-key"))
        model.people.clearBackupAfterRevoke()
        eventually("cleared") { server.targets.contains("DELETE /a/members/backup-key?member=$kid") }
        assertEquals(null, model.state.value.backupAfterRevoke)
        // Saying it twice clears nothing more, and never the founder's own.
        model.people.clearBackupAfterRevoke()
        Thread.sleep(200)
        assertEquals(1, server.asked.count { it == "DELETE /a/members/backup-key" })
    }

    @Test
    fun aPersonWithNoBackupOrAnOlderBoxOffersNothing() {
        answers["/a/family/roles"] = roles("founder", """"can_revoke_devices":true""")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        answers["/a/devices/revoke"] = """{"status":"revoked","member_pubkey":"$kid","device_pubkey":"${kidsPhone.devicePubkey}"}"""
        model.people.revokeDevice(kid, kidsPhone)
        eventually("done") { server.asked.contains("POST /a/devices/revoke") && !model.state.value.isFamilyAdminBusy }
        assertEquals(null, model.state.value.backupAfterRevoke)
        assertEquals(null, model.state.value.familyPermissionsError)
    }

    @Test
    fun thePhoneInHandIsNeverOffered() {
        val can = win.tinyweb.wire.Capabilities(setOf(Capability.REVOKE_DEVICES))
        val mine = win.tinyweb.wire.NodeDevice(me.identity.deviceHex().uppercase(), "Pixel", "active")
        assertFalse(canTakeOff(can, mine, me.identity.deviceHex()))
        assertTrue(canTakeOff(can, kidsPhone, me.identity.deviceHex()))
        assertFalse(canTakeOff(can, kidsPhone.copy(status = "revoked"), me.identity.deviceHex()))
        assertFalse(canTakeOff(win.tinyweb.wire.Capabilities.NONE, kidsPhone, me.identity.deviceHex()))
    }

    @Test
    fun aPhoneThatWasTakenOffSaysSoOnTheHouse() {
        answers["/a/family/roles"] = roles("user")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        for (path in answers.keys) answers[path] = """401 {"error":"This phone's access was taken away"}"""
        model.loadHouse()
        eventually("said") { model.state.value.houseLoadBanner == win.tinyweb.wire.HumanError.PHONE_TAKEN_OFF }
    }

    /** The reload that followed used to wipe the reason. */
    @Test
    fun aRefusedMonitoringSwitchSaysWhy() {
        answers["/a/family/roles"] = roles("super_user")
        boxSays(true)
        val model = phone().current.value
        model.rolesIn()
        answers["/a/family/monitoring"] = LocalBox.refusal("founder_only", "Only the founder may change monitoring")
        model.people.setFamilyMonitoring(false)
        eventually("settled") { !model.state.value.isChangingFamilyMonitoring && server.asked.any { it.startsWith("GET /a/family/visibility") } }
        assertEquals("Only the founder may change monitoring.", model.state.value.familyPermissionsError)
    }

    @Test
    fun aNewRoleForThisPersonAsksAgainEverywhere() {
        answers["/a/family/roles"] = roles("user")
        boxSays(false)
        val model = phone().current.value
        model.rolesIn()
        eventually("house read") { server.asked.contains("GET /a/announcements") && server.asked.contains("GET /a/household/config") }
        boxSays(true)
        answers["/a/family/roles"] = roles("super_user")
        model.choreChart.loadChores()
        eventually("everything follows") { model.state.value.everyFlag() == all }
    }

    @Test
    fun aReplyWithoutFlagsTakesNothingAway() {
        answers["/a/family/roles"] = roles("founder")
        boxSays(true)
        val phone = phone()
        val model = phone.current.value
        phone.refreshPermissions()
        eventually("allowed") { model.state.value.everyFlag() == all }
        answers["/a/family/remote-add"] = """{"enabled":false,"set_by":"x","updated_at":2}"""
        model.remoteInvites.setRemoteAdd(false)
        eventually("stored") { model.state.value.remoteAddEnabled == false }
        assertTrue(Capability.INVITE in model.state.value.remoteAddCan)
    }

    /** It used to stay busy for good once loaded, with the switch greyed out. */
    @Test
    fun remoteInvitesCanBeUsedOnceLoaded() {
        answers["/a/family/roles"] = roles("founder")
        boxSays(true)
        val model = phone().current.value
        model.openAddSomeone()
        eventually("loaded") { Capability.INVITE in model.state.value.remoteAddCan }
        eventually("not busy") { !model.state.value.isRemoteInviteBusy }
        eventually("waiting invite asked for") { server.asked.contains("GET /a/enroll/remote-invite") }
    }

    @Test
    fun takingTheRemotePutsItOnThisPhoneAndLeavesTheFilmAlone() {
        answers["/a/family/roles"] = roles("super_user")
        val film = "07".repeat(16); val session = "01".repeat(16)
        answers["/a/watch/tv"] = """{"capabilities":{"can_take_remote":true},"item_id":"$film","status":"paused","position_seconds":42,"playback_rate":1.5,"stamped_at":1,"remote_member_pubkey":"$kid","remote_device_pubkey":"$kid","session_id":"$session","updated_at":1,"actor_member_pubkey":"$kid","actor_device_pubkey":"$kid"}"""
        answers["/a/content/submit"] = "{}"
        val model = phone().current.value
        model.rolesIn()
        model.watch.loadTv()
        eventually("tv") { model.state.value.tvState?.isOn == true }
        assertTrue(Capability.TAKE_REMOTE in model.state.value.tvState!!.can)
        model.watch.takeRemote()
        eventually("sent") { server.asked.contains("POST /a/content/submit") }
        val envelope = win.tinyweb.wire.Envelope.parse(server.sentBytes.single { it.first == "/a/content/submit" }.second)
        val to = win.tinyweb.wire.TvState.parse(envelope.payloadCiphertext)
        assertEquals(me.identity.memberHex() to me.identity.deviceHex(), win.tinyweb.wire.Hex.encode(to.remoteMemberPubkey) to win.tinyweb.wire.Hex.encode(to.remoteDevicePubkey))
        assertEquals(listOf(film, session), listOf(to.itemId, to.sessionId).map { win.tinyweb.wire.Hex.encode(it) })
        assertEquals(Triple("paused", 42L, 1.5), Triple(to.status, to.positionSeconds, to.playbackRate))
    }

    @Test
    fun noScreenWorksOutWhoMayDoWhat() {
        val screens = screenSources()
        assertEquals(emptyList<String>(), Regex("""vm\.(?:is|iAm|can)\w*(?:Founder|Admin|Parent)\w*\(""").findAll(screens).map { it.value }.toList())
    }
}
