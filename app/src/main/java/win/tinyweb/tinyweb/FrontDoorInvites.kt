package win.tinyweb.tinyweb

import win.tinyweb.wire.FrontDoorInvite

/** The buttons a received invitation offers; null where there is none. */
data class InviteAnswers(val accept: String?, val decline: String?) {
    companion object {
        fun of(invite: FrontDoorInvite, saved: List<NeighborhoodMembership>): InviteAnswers = when {
            invite.isAnswerable -> InviteAnswers("Accept", "Decline")
            // The box took the acceptance but its answer never reached this
            // phone. Accepting again gets the same answer.
            (invite.awaitsFounder || invite.status == "accepted") && saved.none { it.name == invite.neighborhoodName } ->
                InviteAnswers("Add to this phone", if (invite.awaitsFounder) TAKE_BACK else null)
            invite.awaitsFounder -> InviteAnswers(null, TAKE_BACK)
            else -> InviteAnswers(null, null)
        }

        private const val TAKE_BACK = "Take back"
    }
}

/** Where an invitation stands, in plain words, for the family that [received] it or the one that sent it. */
internal fun inviteStatusText(invite: FrontDoorInvite, received: Boolean): String? {
    val family = invite.invitedHouseholdName?.trim()?.ifEmpty { null } ?: "The other family"
    return when (invite.status) {
        "pending" -> if (received) "Waiting for your answer." else "Not delivered yet. Share its link and three words."
        "delivered" -> if (received) "Waiting for your answer." else "Delivered. Waiting for $family to answer."
        "awaiting_founder" -> if (received) "You accepted. Waiting for the neighborhood's founder to approve your family." else "$family accepted. Approve them to let them in."
        "accepted" -> if (received) "You joined." else "$family joined."
        "declined" -> if (received) "You declined." else "$family declined."
        "burned" -> "Closed after too many wrong tries at the words."
        "expired" -> "Expired."
        "cancelled" -> "Cancelled."
        else -> invite.status
    }
}
