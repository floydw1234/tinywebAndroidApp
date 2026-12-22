package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Capabilities
import win.tinyweb.wire.Capability
import win.tinyweb.wire.NeighborhoodMemberRow
import java.io.File

/**
 * Member-family management lives at the Front Door only (iOS
 * `FoundingTests.testMemberManagementStateOnlyAtFrontDoor`): home
 * state never carries management, Front Door state carries exactly
 * the gated actions, through the one gate owner.
 */
class NeighborhoodMembersViewStateTest {

    private val me = "a".repeat(64)
    private val other = "b".repeat(64)

    private fun row(founder: String, name: String, status: String, vararg can: Capability) =
        NeighborhoodMemberRow(
            householdFounderPubkey = founder,
            householdName = name,
            neighborhoodFounderPubkey = other,
            status = status,
            admittedAt = 1,
            admitSignature = "aa",
            can = Capabilities(can.toSet()),
        )

    private val members = listOf(
        row(me, "Mine", "active", Capability.REMOVE, Capability.WITHDRAW),
        row(other, "Others", "active", Capability.REMOVE),
        row("c".repeat(64), "Gone", "removed", Capability.REMOVE),
        row("d".repeat(64), "Joining", "pending", Capability.REMOVE),
    )

    @Test
    fun homeStateNeverCarriesManagementEvenWithEveryCapability() {
        val home = NeighborhoodMembersViewState.make(
            members = members,
            neighborhoodCan = Capabilities(setOf(Capability.APPROVE_FAMILIES)),
            myPubkeyHex = me,
            canWithdraw = true,
            forgetButtonTitle = "Dissolve neighborhood",
            hasLocalNeighborhood = true,
            surface = NeighborhoodMembersSurface.NEIGHBORHOOD_HOME,
        )
        assertEquals(members.filter { it.status != "removed" }, home.members)
        assertFalse(home.showsManagement)
        assertTrue(home.removableMembers.isEmpty())
        assertFalse(home.canInvite)
        assertFalse(home.canWithdraw)
        assertNull(home.forgetButtonTitle)
        for (row in home.members) assertFalse(home.canRemove(row))
    }

    @Test
    fun frontDoorStateCarriesExactlyTheGatedActions() {
        val door = NeighborhoodMembersViewState.make(
            members = members,
            neighborhoodCan = Capabilities(setOf(Capability.APPROVE_FAMILIES)),
            myPubkeyHex = me,
            canWithdraw = true,
            forgetButtonTitle = "Dissolve neighborhood",
            hasLocalNeighborhood = true,
            surface = NeighborhoodMembersSurface.FRONT_DOOR,
        )
        assertEquals(members.filter { it.status != "removed" }, door.members)
        assertTrue(door.showsManagement)
        // Remove is for other families (active or pending), never
        // your own and never one already removed.
        assertEquals(listOf("Others", "Joining"), door.removableMembers.map { it.householdName })
        assertTrue(door.canRemove(members[1]))
        assertFalse(door.canRemove(members[0]))
        assertFalse(door.canRemove(members[2]))
        assertTrue(door.canInvite)
        assertTrue(door.canWithdraw)
        assertEquals("Dissolve neighborhood", door.forgetButtonTitle)

        val noInvite = NeighborhoodMembersViewState.make(
            members = members,
            neighborhoodCan = Capabilities.NONE,
            myPubkeyHex = me,
            canWithdraw = false,
            forgetButtonTitle = "Delete this neighborhood from this phone",
            hasLocalNeighborhood = true,
            surface = NeighborhoodMembersSurface.FRONT_DOOR,
        )
        assertFalse(noInvite.canInvite)
        assertFalse(noInvite.canWithdraw)
        assertEquals("Delete this neighborhood from this phone", noInvite.forgetButtonTitle)
    }

    @Test
    fun removedFamiliesAreHiddenOnBothSurfaces() {
        val roster = listOf(
            row("e".repeat(64), "Active", "active", Capability.REMOVE),
            row("f".repeat(64), "Pending", "pending", Capability.REMOVE),
            row("0".repeat(64), "Removed", "removed", Capability.REMOVE),
        )
        for (surface in NeighborhoodMembersSurface.entries) {
            val state = NeighborhoodMembersViewState.make(
                members = roster,
                neighborhoodCan = Capabilities(setOf(Capability.APPROVE_FAMILIES)),
                myPubkeyHex = me,
                canWithdraw = true,
                forgetButtonTitle = "Dissolve neighborhood",
                hasLocalNeighborhood = true,
                surface = surface,
            )
            assertEquals(listOf("Active", "Pending"), state.members.map { it.householdName })
            assertTrue(state.members.none { it.status == "removed" })
            assertTrue(state.removableMembers.none { it.status == "removed" })
        }
    }

    @Test
    fun forgetNeedsTheNeighborhoodOnThisPhone() {
        val door = NeighborhoodMembersViewState.make(
            members = members,
            neighborhoodCan = Capabilities(setOf(Capability.APPROVE_FAMILIES)),
            myPubkeyHex = me,
            canWithdraw = true,
            forgetButtonTitle = "Dissolve neighborhood",
            hasLocalNeighborhood = false,
            surface = NeighborhoodMembersSurface.FRONT_DOOR,
        )
        assertNull(door.forgetButtonTitle)
        assertTrue(door.canInvite)
    }

    @Test
    fun streetAndHomeSourcesCarryNoManagementControls() {
        val street = source("StreetScreens.kt")
        for (management in listOf(
            "Withdraw our family", "Dissolve neighborhood", "NeighborhoodInvite",
            "inviteFamilyToNeighborhood", "removeNeighborhoodFamily", "withdrawFromNeighborhood",
        )) {
            assertFalse("Street must stay read-only: $management", street.contains(management))
        }
        val home = source("HouseScreen.kt")
        assertTrue(home.contains("NeighborhoodMemberListCard"))
        assertFalse(home.contains("NeighborhoodMembersCard"))
        val door = source("FrontDoorScreens.kt")
        assertTrue(door.contains("membersViewState(NeighborhoodMembersSurface.FRONT_DOOR)"))
        assertTrue(door.contains("membersViewState(NeighborhoodMembersSurface.NEIGHBORHOOD_HOME)"))
    }

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }
}
