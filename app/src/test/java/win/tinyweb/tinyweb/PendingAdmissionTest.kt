package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Test
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.Neighborhood
import win.tinyweb.wire.NeighborhoodMemberRow

/** Will, Dec 25: "name should not be a requirement" for a family to join a neighborhood. */
class PendingAdmissionTest {
    private fun invite(founder: String?, familyId: String?, name: String?, status: String? = "awaiting_founder", dataset: String? = "hood") =
        FrontDoorInvite(
            inviteId = "i-$founder", neighborhoodName = "Dev", neighborhoodFounderPubkey = "nf", neighborhoodId = "nid",
            neighborhoodDataset = dataset, invitedHouseholdFounderPubkey = founder, invitedFamilyId = familyId,
            invitedHouseholdName = name, status = status,
        )

    private fun member(founder: String) = NeighborhoodMemberRow(founder, "In", "nf", "active", 1, "sig")

    @Test fun unnamedFamilyThatAcceptedIsApprovedUnderTheFallbackLabel() {
        val pending = PendingAdmission.of(listOf(invite("aa", "f1", null), invite("bb", "f2", "  ")), "hood", emptyList())
        assertEquals(listOf("aa", "bb"), pending.map { it.founderHex })
        assertEquals(listOf(Neighborhood.UNKNOWN_FAMILY, Neighborhood.UNKNOWN_FAMILY), pending.map { it.label })
    }

    @Test fun namedFamilyKeepsItsName() {
        val pending = PendingAdmission.of(listOf(invite("aa", "f1", " Floyds ")), "hood", emptyList())
        assertEquals(listOf(PendingAdmission("nid", "aa", "f1", "Floyds")), pending)
    }

    @Test fun whoTheFamilyIsStillDecidesAndOthersAreSkipped() {
        val invites = listOf(
            invite(null, "f1", "No key"),
            invite("aa", null, "No family id"),
            invite("bb", "f2", "Other hood", dataset = "elsewhere"),
            invite("cc", "f3", "Declined", status = "declined"),
            invite("DD", "f4", "Already in"),
            invite("ee", "f5", null, status = "delivered"),
        )
        val pending = PendingAdmission.of(invites, "hood", listOf(member("dd")))
        assertEquals(listOf("ee"), pending.map { it.founderHex })
    }

    @Test fun familyLabelIsTheOnlyFallback() {
        assertEquals(Neighborhood.UNKNOWN_FAMILY, Neighborhood.familyLabel(null))
        assertEquals(Neighborhood.UNKNOWN_FAMILY, Neighborhood.familyLabel(" "))
        assertEquals("Ours", Neighborhood.familyLabel(" Ours "))
    }
}
