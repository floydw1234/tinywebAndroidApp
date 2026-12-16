package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EnrollApproveUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
    }

    private fun row(address: String, role: String = "user", kind: String = "resident", sponsor: String? = null) =
        NearbyJoinerUi(
            address = address, code = "CODE", displayName = "Kid",
            bandLabel = "Nearby", isWeak = false, rssi = -65,
            selectedRole = role, selectedMembershipKind = kind, selectedSponsorHex = sponsor,
        )

    @Test
    fun rolePickKeepsSponsorDropsHelperKindAndNonFledglingDropsSponsor() {
        val rows = listOf(row("AA:1", kind = "helper", sponsor = "ab".repeat(32)), row("AA:2"))
        val picked = rows.withApprovalRole("AA:1", "fledgling")
        assertEquals("fledgling", picked[0].selectedRole)
        // Helper+fledgling is refused by the box, so the kind resets to resident.
        assertEquals("resident", picked[0].selectedMembershipKind)
        assertEquals("ab".repeat(32), picked[0].selectedSponsorHex)
        assertEquals(rows[1], picked[1])
        val back = picked.withApprovalSponsor("AA:1", "cd".repeat(32)).withApprovalRole("AA:1", "user")
        assertNull(back[0].selectedSponsorHex)
    }

    @Test
    fun kindAndSponsorPicksStayOnTheirRow() {
        val rows = listOf(row("AA:1"), row("AA:2"))
        val picked = rows.withApprovalKind("AA:1", "helper").withApprovalSponsor("AA:2", "cd".repeat(32))
        assertEquals("helper", picked[0].selectedMembershipKind)
        assertEquals("resident", picked[1].selectedMembershipKind)
        assertEquals("cd".repeat(32), picked[1].selectedSponsorHex)
    }

    @Test
    fun pickErrorsMirrorTheBoxAndIos() {
        // CL-4: the refusal cases live in the wire validator now; the UI
        // passes its pick in and owns no copy (JoinFlow.approvalPickError
        // is deleted, proven by source here and behaviorally in wire tests).
        assertEquals(
            "Only the founder can add a super user.",
            win.tinyweb.wire.EnrollApproval.pickError("super_user", "resident", null, approverIsFounder = false),
        )
        assertNull(win.tinyweb.wire.EnrollApproval.pickError("super_user", "resident", null, approverIsFounder = true))
        assertEquals(
            "Helper members cannot be fledglings.",
            win.tinyweb.wire.EnrollApproval.pickError("fledgling", "helper", "cd".repeat(32), approverIsFounder = true),
        )
        assertEquals(
            "A fledgling needs a sponsor: pick a sponsor first.",
            win.tinyweb.wire.EnrollApproval.pickError("fledgling", "resident", null, approverIsFounder = true),
        )
        assertNull(win.tinyweb.wire.EnrollApproval.pickError("fledgling", "resident", "cd".repeat(32), approverIsFounder = false))
        assertNull(win.tinyweb.wire.EnrollApproval.pickError("user", "helper", null, approverIsFounder = false))
        val joinFlow = source("JoinFlow.kt")
        assertFalse(joinFlow.contains("fun approvalPickError"))
        assertFalse(joinFlow.contains("Only the founder can add a super user."))
    }

    @Test
    fun inviteScreenOffersRoleKindAndSponsorPickersPerRow() {
        val main = source("MainActivity.kt")
        val invite = main.substring(main.indexOf("private fun InviteSomeoneSection"))
        assertTrue(invite.contains("EnrollApproval.offeredRoles"))
        assertTrue(invite.contains("vm.selectApprovalRole(nearby.address, role)"))
        assertTrue(invite.contains("vm.selectApprovalKind(nearby.address, kind)"))
        assertTrue(invite.contains("EnrollApproval.offeredKinds"))
        assertTrue(invite.contains("vm.selectApprovalSponsor(nearby.address, sponsor.memberHex)"))
        assertTrue(invite.contains("EnrollApproval.pickError("))
        assertTrue(invite.contains("nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex, vm.isFamilyFounder()"))
        assertFalse(invite.contains("fun approvalPickError"))
    }

    @Test
    fun viewModelPassesThePickThroughAndDefaultsFromThePending() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("EnrollApproval.defaultRoleFor(info)"))
        assertTrue(vm.contains("EnrollApproval.defaultSponsorFor(info)"))
        assertTrue(vm.contains("role = nearby.selectedRole"))
        assertTrue(vm.contains("membershipKind = nearby.selectedMembershipKind"))
        assertTrue(vm.contains("fledglingSponsorMemberPubkey = nearby.selectedSponsorHex ?: info.fledglingSponsorMemberPubkey"))
        assertTrue(vm.contains("EnrollApproval.pickError("))
        assertTrue(vm.contains("nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex, isFamilyFounder()"))
        assertFalse(vm.contains("fun approvalPickError"))
        // Begin no longer forwards a scanned join code as the box-ignored invite_code.
        assertTrue(vm.contains("c.enrollBegin(id, inviteId = inviteId)"))
    }
}
