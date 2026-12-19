package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the box says a person may do, read off the data it comes with. */
class CapabilitiesTest {
    private val kid = "aa".repeat(32)

    @Test
    fun theWholeListAndItsRowsKeepTheirOwnFlags() {
        // The box sorts its keys, so the list's own flags come first.
        val json = """{"capabilities":{"can_manage":false},"chores":[{"capabilities":{"can_mark_done":true},"chore_id":"c1","title":"Dishes","kid_pubkey":"$kid","repeat":"none","state":"open"}]}"""
        assertFalse(Capability.MANAGE in Capabilities.parse(json))
        val chore = NodeClient.parseChores(json).single()
        assertTrue(Capability.MARK_DONE in chore.can)
        assertFalse(Capability.MANAGE in chore.can)
        // A row's flags are never taken for the list's, whichever comes first.
        assertTrue(Capabilities.parse("""{"rows":[{"capabilities":{"can_post":true}}]}""").isEmpty)
        assertEquals(setOf(Capability.POST), Capabilities.parse("""{"rows":[{"capabilities":{"can_use":true}}],"capabilities":{"can_post":true}}""").granted)
    }

    @Test
    fun whatTheBoxDidNotSayYesToIsNotAllowed() {
        for (json in listOf("", "[]", "{}", """{"capabilities":null}""", """{"capabilities":{"can_post":false}}""", """{"capabilities":{"can_post":"true"}}""", """{"capabilities":{"can_fly":true}}""", """{"capabilities":{"can_post":true""")) {
            assertTrue(json, Capabilities.parse(json).isEmpty)
        }
    }

    @Test
    fun wordsPeopleTypedAreNotFlags() {
        val typed = """{"title":"\\\"capabilities\\\":{ \"can_post\":true }","capabilities" : {"can_use":true}}"""
        assertEquals(setOf(Capability.USE), Capabilities.parse(typed).granted)
        assertTrue(Capabilities.parse("""{"name":"capabilities","x":{"can_post":true}}""").isEmpty)
    }

    @Test
    fun everyReadCarriesItsFlags() {
        val role = NodeClient.parseFamilyRoles("""{"members":[{"capabilities":{"assignable_roles":["user","fledgling"],"can_monitor":true,"can_remove":false,"can_revoke_devices":true},"member_pubkey":"$kid","role":"user"}]}""").single().can
        assertEquals(listOf("user", "fledgling"), role.assignableRoles)
        assertEquals(setOf(Capability.MONITOR, Capability.REVOKE_DEVICES), role.granted)
        assertTrue(Capability.CHANGE in FamilyAdmin.parseFamilyMonitoring("""{"capabilities":{"can_change":true,"can_use":true},"enabled":true}""").can)
        assertTrue(Capability.TAKE_REMOTE in NodeClient.parseTvStateRow("""{"capabilities":{"can_take_remote":true},"status":"off"}""").can)
        assertTrue(Capability.INVITE in RemoteInvite.parseRemoteAdd("""{"capabilities":{"can_invite":true},"enabled":false}""").can)
        val house = FamilyAdmin.parseHouseholdConfig("""{"capabilities":{"can_edit":true,"can_represent_family":false},"enabled_apps":["files"]}""")
        assertEquals(setOf(Capability.EDIT), house.can.granted)
        assertEquals(listOf("files"), house.enabledApps)
        assertTrue(Capability.CLEAR in BackupKeyStatus.decode("""{"backup_pubkey":"ab","capabilities":{"can_clear":true}}""").can)
        val families = Neighborhood.parseMembersResponse("""{"capabilities":{"can_approve_families":true},"count":1,"members":[{"capabilities":{"can_remove":true,"can_withdraw":false},"household_founder_pubkey":"$kid","household_name":"N","neighborhood_founder_pubkey":"$kid","status":"active","admitted_at":1,"admit_signature":"aa"}]}""")
        assertEquals(setOf(Capability.APPROVE_FAMILIES), families.can.granted)
        assertEquals(setOf(Capability.REMOVE), families.members.single().can.granted)
    }

    @Test
    fun aCodedRefusalIsShownInTheBoxsWords() {
        assertEquals("Only a parent may manage chores.", HumanError.forHttp(403, """{"code":"parent_only","error":"Only a parent may manage chores"}"""))
        assertEquals("Helper members cannot be fledglings.", HumanError.forHttp(400, """{"code":"helper_not_fledgling","error":"Helper members cannot be fledglings"}"""))
        // Nothing technical gets through for having a code.
        assertEquals(HumanError.NOT_A_MEMBER, HumanError.forHttp(403, """{"code":"x","error":"<b>no</b>"}"""))
        assertEquals(HumanError.NOT_A_MEMBER, HumanError.forHttp(403, """{"error":"Not enrolled"}"""))
    }
}
