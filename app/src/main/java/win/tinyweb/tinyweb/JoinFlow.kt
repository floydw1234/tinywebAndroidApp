package win.tinyweb.tinyweb

/** True when the node says this join request can never be approved. */
fun isDeadJoinStatus(status: String?): Boolean = status == "expired" || status == "unknown"

/** The one approval action's label: it names the person being let in. */
fun allowButtonLabel(displayName: String): String = "Allow $displayName to join"

/** This row's approval failure, in plain words; every other row is untouched. */
fun List<NearbyJoinerUi>.withApprovalError(address: String, message: String?): List<NearbyJoinerUi> =
    map { if (it.address == address) it.copy(approvalError = message) else it }

/** A retry on this row clears its old failure before the exchange runs again. */
fun List<NearbyJoinerUi>.clearingApprovalError(address: String): List<NearbyJoinerUi> =
    withApprovalError(address, null)

/** Families left after abandoning the pending join at [active]: that not-yet-enrolled entry is dropped, enrolled families are untouched. */
fun familiesAfterAbandoningPending(families: List<Family>, active: Int): List<Family> =
    families.filterIndexed { index, family -> !(index == active && !family.identity.enrolled) }

/**
 * State after abandoning a pending join. An enrolled active family is left
 * alone; otherwise the pending entry is dropped and the UI lands on the
 * enrolled family's house if one remains, else the first-run screen.
 */
fun UiState.afterAbandonJoin(): UiState {
    if (identity?.enrolled == true) return this
    val remaining = familiesAfterAbandoningPending(families, activeFamily)
    val enrolledIndex = remaining.indexOfFirst { it.identity.enrolled }
    val cleared = copy(
        families = remaining,
        pairingCode = null,
        enrollmentStatus = null,
        busy = false,
        error = null,
        notice = null,
        bleJoinerMessage = null,
        entryRoute = null,
        scannedJoinInvite = null,
        scannedInviteId = null,
        scanMessage = null,
    )
    return if (enrolledIndex >= 0) {
        cleared.copy(activeFamily = enrolledIndex, screen = Screen.HOUSE)
    } else {
        cleared.copy(activeFamily = 0, screen = Screen.FIRST_RUN)
    }
}
