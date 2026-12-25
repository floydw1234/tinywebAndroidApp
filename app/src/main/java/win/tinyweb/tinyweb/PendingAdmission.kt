package win.tinyweb.tinyweb

import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.Neighborhood
import win.tinyweb.wire.NeighborhoodMemberRow

/**
 * A family that accepted one of this founder's invites to the neighborhood
 * at [here] and is not in it yet, so the founder's app can approve it.
 * Which family it is comes from its founder key and family id; its name is
 * only a label, and an unnamed family is approved like a named one.
 */
data class PendingAdmission(val neighborhoodId: String, val founderHex: String, val familyId: String, val label: String) {
    companion object {
        fun of(outgoing: List<FrontDoorInvite>, here: String, members: List<NeighborhoodMemberRow>): List<PendingAdmission> =
            outgoing.mapNotNull { invite ->
                // A founder may have several neighborhoods, and all their invites are in one list.
                if (invite.foundingDataset != here) return@mapNotNull null
                val founderHex = invite.invitedHouseholdFounderPubkey?.trim()?.ifEmpty { null } ?: return@mapNotNull null
                val familyId = invite.invitedFamilyId?.trim()?.ifEmpty { null } ?: return@mapNotNull null
                if (invite.status != "delivered" && !invite.awaitsFounder) return@mapNotNull null
                if (members.any { it.householdFounderPubkey.equals(founderHex, ignoreCase = true) }) return@mapNotNull null
                PendingAdmission(invite.neighborhoodId, founderHex, familyId, Neighborhood.familyLabel(invite.invitedHouseholdName))
            }
    }
}
