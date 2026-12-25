package win.tinyweb.tinyweb

import win.tinyweb.wire.FrontDoorInvite

/** The buttons a received invitation offers; null where there is none. */
data class InviteAnswers(val accept: String?, val decline: String?) {
    companion object {
        fun of(invite: FrontDoorInvite): InviteAnswers = when {
            invite.isAnswerable -> InviteAnswers("Accept", "Decline")
            invite.awaitsFounder -> InviteAnswers(null, "Take back")
            else -> InviteAnswers(null, null)
        }
    }
}

/** Where an invitation stands, in plain words, for the family that [received] it or the one that sent it. */
internal fun inviteStatusText(invite: FrontDoorInvite, received: Boolean): String? {
    val family = invite.invitedHouseholdName?.trim()?.ifEmpty { null } ?: "The other family"
    return when (invite.status) {
        "delivered" -> if (received) "Waiting for your answer." else "Delivered. Waiting for $family to answer."
        "awaiting_founder" -> if (received) "You accepted. Waiting for the neighborhood's founder to approve your family." else "$family accepted. Approve them to let them in."
        "accepted" -> if (received) "You joined." else "$family joined."
        "declined" -> if (received) "You declined." else "$family declined."
        "expired" -> "Expired."
        "cancelled" -> "Cancelled."
        else -> invite.status
    }
}
