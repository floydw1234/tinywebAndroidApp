package win.tinyweb.tinyweb

/** True when the node says this join request can never be approved. */
fun isDeadJoinStatus(status: String?): Boolean = status == "expired" || status == "unknown"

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
