package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
    fun rolesPayloadRoundTripsKindSponsorAndRemoteAddedIntact() {
        // Box shape (api.rs handle_family_roles_get): sponsor key is
        // absent for non-fledglings, null for a sponsorless fledgling;
        // remote_cleared_at rides on both members and residents.
        val json = """{"members":[
            {"member_pubkey":"$founder","role":"founder","membership_kind":"resident","remote_added":true,"remote_cleared_at":1764800001},
            {"member_pubkey":"$fledgling","role":"fledgling","membership_kind":"helper","fledgling_sponsor_member_pubkey":null,"remote_added":false,"remote_cleared_at":null},
            {"member_pubkey":"$kid","role":"user"}
        ],"residents":[
            {"member_pubkey":"$founder","role":"founder","membership_kind":"resident","remote_added":true,"remote_cleared_at":1764800001}
        ]}"""
        val roles = FamilyAdmin.parseFamilyRoles(json)
        assertEquals(3, roles.size)
        assertEquals("resident", roles[0].membershipKind)
        assertNull(roles[0].sponsorHex)
        assertTrue(roles[0].remoteAdded)
        assertEquals(1764800001L, roles[0].remoteClearedAt)
        assertEquals("helper", roles[1].membershipKind)
        assertTrue(roles[1].isHelper)
        assertNull(roles[1].sponsorHex)
        assertFalse(roles[1].remoteAdded)
        // Absent fields keep the defaults, never invent values.
        assertEquals("resident", roles[2].membershipKind)
        assertNull(roles[2].sponsorHex)
        assertFalse(roles[2].remoteAdded)
        assertNull(roles[2].remoteClearedAt)
        // Residents retain the same three fields.
        val residents = FamilyAdmin.parseFamilyResidents(json)
        assertEquals(1, residents.size)
        assertEquals(roles[0], residents[0])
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
        // CL-4: the fledgling-sponsor rule lives in EnrollApproval, not here.
        assertThrows(IllegalArgumentException::class.java) {
            FamilyAdmin.familyRoleSetBody(fledgling, "fledgling")
        }
        assertThrows(IllegalArgumentException::class.java) {
            FamilyAdmin.familyRoleSetBody(fledgling, "fledgling", sponsor, "helper")
        }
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

    // -- POST /devices/revoke (settled rule: founder only, founder never a target) --

    @Test
    fun revokeDigestMatchesRustFormula() {
        val member = Hex.decode(kid)
        val device = Hex.decode("22".repeat(32))
        val ts = 1764800000L
        // Independent recomputation from identity.rs device_revocation_digest.
        val expected = Crypto.sha256(
            "TWDEVREVOKE\u0000".toByteArray(Charsets.UTF_8),
            member, device,
            Digests.u64leBytes(ts),
            Crypto.sha256("lost".toByteArray(Charsets.UTF_8)),
        )
        assertTrue(expected.contentEquals(Digests.deviceRevocationDigest(member, device, ts, "lost")))
        // A different reason or timestamp must give a different digest.
        assertFalse(expected.contentEquals(Digests.deviceRevocationDigest(member, device, ts, "")))
        assertFalse(expected.contentEquals(Digests.deviceRevocationDigest(member, device, ts + 1, "lost")))
    }

    @Test
    fun revokeSignatureVerifiesWithFounderDeviceKey() {
        val founderIdentity = Identity.generate("Founder")
        val digest = Digests.deviceRevocationDigest(Hex.decode(kid), Hex.decode("22".repeat(32)), 1764800000L, "")
        val signature = Crypto.ed25519Sign(digest, founderIdentity.deviceSecret)
        assertTrue(Crypto.ed25519Verify(signature, digest, founderIdentity.devicePubkey))
        assertFalse(Crypto.ed25519Verify(signature, digest, founderIdentity.memberPubkey))
    }

    @Test
    fun revokeBodyIsFieldForField() {
        assertEquals(
            """{"member_pubkey":"$kid","device_pubkey":"${"22".repeat(32)}","reason":"","founder_member_pubkey":"$founder","founder_device_pubkey":"${"11".repeat(32)}","timestamp":1764800000,"signature":"${"ab".repeat(64)}"}""",
            FamilyAdmin.revokeDeviceBody(kid.uppercase(), "22".repeat(32), founder, "11".repeat(32), 1764800000L, "ab".repeat(64), ""),
        )
        // Reason is escaped, never raw JSON injection.
        assertTrue(FamilyAdmin.revokeDeviceBody(kid, "22".repeat(32), founder, "11".repeat(32), 1L, "ab".repeat(64), "a\"b").contains("\"reason\":\"a\\\"b\""))
    }

    @Test
    fun revokeReplyParses() {
        val revoked = FamilyAdmin.parseRevokeDeviceResult(
            """{"status":"revoked","member_pubkey":"$kid","device_pubkey":"${"22".repeat(32)}"}""",
        )
        assertEquals("revoked", revoked.status)
        assertFalse(revoked.isAlreadyRevoked)
        assertEquals(kid, revoked.memberHex)
        val again = FamilyAdmin.parseRevokeDeviceResult(
            """{"status":"already_revoked","member_pubkey":"$kid","device_pubkey":"${"22".repeat(32)}"}""",
        )
        assertTrue(again.isAlreadyRevoked)
    }

    @Test
    fun canRevokeDeviceIsFounderOnlyAndNeverFounderTarget() {
        val active = NodeDevice("22".repeat(32), "android", "active")
        val revoked = NodeDevice("22".repeat(32), "android", "revoked")
        val kidRow = NodeFamilyRole(kid, "user")
        val superRow = NodeFamilyRole(superUser, "super_user")
        val founderRow = NodeFamilyRole(founder, "founder")
        // Founder may revoke a kid's or a super user's active device.
        assertTrue(FamilyPermissions.canRevokeDevice("founder", founder, kidRow, active))
        assertTrue(FamilyPermissions.canRevokeDevice("founder", founder, superRow, active))
        // Nobody else may revoke, including a super user and the device's own member (no self-revoke).
        assertFalse(FamilyPermissions.canRevokeDevice("super_user", superUser, kidRow, active))
        assertFalse(FamilyPermissions.canRevokeDevice("user", kid, kidRow, active))
        assertFalse(FamilyPermissions.canRevokeDevice(null, null, kidRow, active))
        // The founder is never a target, including by themself.
        assertFalse(FamilyPermissions.canRevokeDevice("founder", founder, founderRow, active))
        // Already-revoked devices are not offered again.
        assertFalse(FamilyPermissions.canRevokeDevice("founder", founder, kidRow, revoked))
        // Member-hex form (household list, where the target row's role may be the founder hex).
        assertTrue(FamilyPermissions.canRevokeDeviceMember("founder", founder, kid, founder, active))
        assertFalse(FamilyPermissions.canRevokeDeviceMember("founder", founder, founder, founder, active))
        assertFalse(FamilyPermissions.canRevokeDeviceMember("super_user", superUser, kid, founder, active))
        assertFalse(FamilyPermissions.canRevokeDeviceMember("founder", founder, kid, founder, revoked))
    }

    @Test
    fun monitoringSwitchIsFounderOnly() {
        assertTrue(FamilyPermissions.canChangeMonitoring("founder"))
        assertFalse(FamilyPermissions.canChangeMonitoring("super_user"))
        assertFalse(FamilyPermissions.canChangeMonitoring("user"))
        assertFalse(FamilyPermissions.canChangeMonitoring(null))
    }
}
