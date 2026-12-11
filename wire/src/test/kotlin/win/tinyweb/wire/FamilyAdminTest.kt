package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Family admin routes (Utility Room): field-for-field vs api.rs handlers. */
class FamilyAdminTest {

    private val founder = "aa".repeat(32)
    private val superUser = "bb".repeat(32)
    private val kid = "cc".repeat(32)
    private val fledgling = "dd".repeat(32)
    private val sponsor = "ee".repeat(32)

    // -- GET /family/roles --

    @Test
    fun rolesKeepKindSponsorAndRemoteFields() {
        val json = """{"members":[
            {"member_pubkey":"$founder","role":"founder","membership_kind":"resident","remote_added":false,"remote_cleared_at":null},
            {"member_pubkey":"$fledgling","role":"fledgling","membership_kind":"resident","fledgling_sponsor_member_pubkey":"$sponsor","remote_added":true,"remote_cleared_at":null},
            {"member_pubkey":"$kid","role":"user","membership_kind":"helper","remote_added":true,"remote_cleared_at":1764800000}
        ],"residents":[]}"""
        val roles = FamilyAdmin.parseFamilyRoles(json)
        assertEquals(3, roles.size)
        assertEquals("resident", roles[0].membershipKind)
        assertNull(roles[0].sponsorHex)
        assertFalse(roles[0].remoteAdded)
        assertNull(roles[0].remoteClearedAt)
        assertEquals(sponsor, roles[1].sponsorHex)
        assertTrue(roles[1].remoteAdded)
        assertEquals("helper", roles[2].membershipKind)
        assertTrue(roles[2].isHelper)
        assertEquals(1764800000L, roles[2].remoteClearedAt)
        // NodeClient companion delegates to the same parser.
        assertEquals(roles, NodeClient.parseFamilyRoles(json))
    }

    @Test
    fun residentsExcludeHelpers() {
        val json = """{"members":[],"residents":[
            {"member_pubkey":"$kid","role":"user","membership_kind":"resident","remote_added":false,"remote_cleared_at":null}
        ]}"""
        val residents = FamilyAdmin.parseFamilyResidents(json)
        assertEquals(1, residents.size)
        assertEquals(kid, residents[0].memberHex)
    }

    @Test
    fun roleRowsWithoutMemberAreSkipped() {
        val json = """{"members":[{"role":"user","membership_kind":"resident"}]}"""
        assertTrue(FamilyAdmin.parseFamilyRoles(json).isEmpty())
    }

    // -- POST /family/roles --

    @Test
    fun roleSetBodyIsFieldForField() {
        assertEquals(
            """{"member_pubkey":"$kid","role":"user"}""",
            FamilyAdmin.familyRoleSetBody(kid.uppercase(), "user"),
        )
        assertEquals(
            """{"member_pubkey":"$fledgling","role":"fledgling","fledgling_sponsor_member_pubkey":"$sponsor"}""",
            FamilyAdmin.familyRoleSetBody(fledgling, "fledgling", sponsor),
        )
        // A sponsor is never sent for a non-fledgling role (the box rejects it).
        assertEquals(
            """{"member_pubkey":"$kid","role":"user"}""",
            FamilyAdmin.familyRoleSetBody(kid, "user", sponsor),
        )
        assertEquals(
            """{"member_pubkey":"$kid","role":"user","membership_kind":"helper"}""",
            FamilyAdmin.familyRoleSetBody(kid, "user", null, "helper"),
        )
    }

    @Test
    fun roleSetReplyParsesAsOneRow() {
        val json = """{"member_pubkey":"$fledgling","role":"fledgling","membership_kind":"resident","fledgling_sponsor_member_pubkey":"$sponsor"}"""
        val row = FamilyAdmin.parseFamilyRole(json)
        assertEquals(fledgling, row?.memberHex)
        assertEquals("fledgling", row?.role)
        assertEquals(sponsor, row?.sponsorHex)
    }

    // -- /family/monitoring --

    @Test
    fun monitoringRoundTrip() {
        assertEquals("""{"enabled":true}""", FamilyAdmin.familyMonitoringPutBody(true))
        assertEquals("""{"enabled":false}""", FamilyAdmin.familyMonitoringPutBody(false))
        val on = FamilyAdmin.parseFamilyMonitoring("""{"enabled":true,"set_by":"$founder","updated_at":1764800000}""")
        assertTrue(on.enabled)
        assertEquals(founder, on.setBy)
        assertEquals(1764800000L, on.updatedAt)
        val off = FamilyAdmin.parseFamilyMonitoring("""{"enabled":false,"set_by":null,"updated_at":0}""")
        assertFalse(off.enabled)
        assertNull(off.setBy)
    }

    // -- POST /family/remove --

    @Test
    fun removeBodyAndReplies() {
        assertEquals("""{"member_pubkey":"$kid"}""", FamilyAdmin.familyRemoveBody(kid.uppercase()))
        val removed = FamilyAdmin.parseFamilyRemoveResult(
            """{"status":"removed","member_pubkey":"$kid","removed_at":1764800000,"removed_by":"$founder"}""",
        )
        assertEquals("removed", removed.status)
        assertFalse(removed.isAlreadyRemoved)
        assertEquals(1764800000L, removed.removedAt)
        assertEquals(founder, removed.removedBy)
        val again = FamilyAdmin.parseFamilyRemoveResult(
            """{"status":"already_removed","member_pubkey":"$kid","removed_at":1764800000,"removed_by":"$founder"}""",
        )
        assertTrue(again.isAlreadyRemoved)
    }

    // -- Device lists --

    @Test
    fun householdDevicesParse() {
        val json = """{"founder_member_pubkey":"$founder","members":[
            {"member":"$founder","username":"Founder","parents":[],"devices":[
                {"device_pubkey":"${"11".repeat(32)}","label":"iphone","status":"active","issued_at":100,"expires_at":0,"revoked_at":null}
            ]},
            {"member":"$kid","username":"Kid","parents":[],"devices":[
                {"device_pubkey":"${"22".repeat(32)}","label":"android","status":"revoked","issued_at":90,"expires_at":0,"revoked_at":1764800000}
            ]}
        ]}"""
        val reply = FamilyAdmin.parseHouseholdDevices(json)
        assertEquals(founder, reply.founderMemberPubkey)
        assertEquals(2, reply.members.size)
        assertEquals("Founder", reply.members[0].username)
        assertTrue(reply.members[0].devices[0].isActive)
        assertNull(reply.members[0].devices[0].revokedAt)
        assertFalse(reply.members[1].devices[0].isActive)
        assertEquals(1764800000L, reply.members[1].devices[0].revokedAt)
    }

    @Test
    fun singleMemberDeviceListParses() {
        val json = """{"member":"$kid","devices":[
            {"device_pubkey":"${"22".repeat(32)}","label":"android","status":"active","issued_at":90,"expires_at":0,"revoked_at":null}
        ]}"""
        val devices = FamilyAdmin.parseDeviceList(json)
        assertEquals(1, devices.size)
        assertEquals("android", devices[0].label)
    }

    // -- Household config --

    @Test
    fun householdConfigParseAndBodies() {
        val config = FamilyAdmin.parseHouseholdConfig(
            """{"enabled_apps":["messages","calendar"],"household_name":"The Smiths","dataset_kind":"home"}""",
        )
        assertEquals(listOf("messages", "calendar"), config.enabledApps)
        assertEquals("The Smiths", config.householdName)
        assertEquals("home", config.datasetKind)
        assertEquals(
            """{"enabled_apps":["messages","photos"]}""",
            FamilyAdmin.householdConfigSetBody(listOf("messages", "photos"), null),
        )
        assertEquals(
            """{"household_name":"The Smiths"}""",
            FamilyAdmin.householdConfigSetBody(null, " The Smiths "),
        )
        assertEquals(
            """{"enabled_apps":["messages"],"household_name":"The Smiths"}""",
            FamilyAdmin.householdConfigSetBody(listOf("messages"), "The Smiths"),
        )
    }

    // -- Gating (iOS FamilyPermissions) --

    @Test
    fun assignableRolesMatchIos() {
        assertEquals(listOf("super_user", "user", "fledgling"), FamilyPermissions.assignableRoles("founder"))
        assertEquals(listOf("user", "fledgling"), FamilyPermissions.assignableRoles("super_user"))
        assertTrue(FamilyPermissions.assignableRoles("user").isEmpty())
        assertTrue(FamilyPermissions.assignableRoles(null).isEmpty())
    }

    @Test
    fun canManageMatrix() {
        val kidRow = NodeFamilyRole(kid, "user")
        val superRow = NodeFamilyRole(superUser, "super_user")
        val founderRow = NodeFamilyRole(founder, "founder")
        assertTrue(FamilyPermissions.canManage("founder", founder, kidRow))
        assertTrue(FamilyPermissions.canManage("founder", founder, superRow))
        assertFalse(FamilyPermissions.canManage("founder", founder, founderRow))
        assertTrue(FamilyPermissions.canManage("super_user", superUser, kidRow))
        assertFalse(FamilyPermissions.canManage("super_user", superUser, superRow))
        assertFalse(FamilyPermissions.canManage("user", kid, kidRow))
        assertFalse(FamilyPermissions.canManage(null, null, kidRow))
    }

    @Test
    fun canRemoveMatrix() {
        val kidRow = NodeFamilyRole(kid, "user")
        val fledglingRow = NodeFamilyRole(fledgling, "fledgling")
        val founderRow = NodeFamilyRole(founder, "founder")
        assertTrue(FamilyPermissions.canRemove("founder", founder, kidRow))
        assertFalse(FamilyPermissions.canRemove("founder", founder, founderRow))
        assertFalse(FamilyPermissions.canRemove("founder", kid, kidRow))
        assertTrue(FamilyPermissions.canRemove("super_user", superUser, fledglingRow))
        assertFalse(FamilyPermissions.canRemove("super_user", superUser, kidRow))
        assertFalse(FamilyPermissions.canRemove("user", kid, fledglingRow))
    }

    @Test
    fun monitoringSwitchIsFounderOnly() {
        assertTrue(FamilyPermissions.canChangeMonitoring("founder"))
        assertFalse(FamilyPermissions.canChangeMonitoring("super_user"))
        assertFalse(FamilyPermissions.canChangeMonitoring("user"))
        assertFalse(FamilyPermissions.canChangeMonitoring(null))
    }
}
