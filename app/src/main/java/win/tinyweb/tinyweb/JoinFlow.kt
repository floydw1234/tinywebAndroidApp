package win.tinyweb.tinyweb

/** How long the parent's current invite stays usable, matching the node's pending-enrollment lifetime. */
const val PARENT_INVITE_LIFETIME_MS: Long = 10 * 60 * 1000L

/** True while an invite minted at [createdAtMillis] is still within its lifetime at [nowMillis]. */
fun isParentInviteFresh(createdAtMillis: Long, nowMillis: Long): Boolean =
    createdAtMillis > 0L && nowMillis - createdAtMillis < PARENT_INVITE_LIFETIME_MS

/** The invite to show: the reused one, or a freshly minted one when there is none or it has aged out. */
data class ResolvedParentInvite(val id: String, val createdAtMillis: Long, val minted: Boolean)

/** Reuse [existingId] while fresh; mint a new one only when there is none or it has aged past the lifetime. */
fun resolveParentInvite(
    existingId: String?,
    createdAtMillis: Long,
    nowMillis: Long,
    mint: () -> String,
): ResolvedParentInvite =
    if (!existingId.isNullOrBlank() && isParentInviteFresh(createdAtMillis, nowMillis)) {
        ResolvedParentInvite(existingId, createdAtMillis, minted = false)
    } else {
        ResolvedParentInvite(mint(), nowMillis, minted = true)
    }

/** Whole minutes left on an invite minted at [createdAtMillis], rounded up so a fresh code reads 10. */
fun parentInviteMinutesLeft(createdAtMillis: Long, nowMillis: Long): Long {
    val remainingMs = PARENT_INVITE_LIFETIME_MS - (nowMillis - createdAtMillis)
    if (remainingMs <= 0L) return 0L
    return ((remainingMs + 59_999L) / 60_000L).coerceIn(1L, PARENT_INVITE_LIFETIME_MS / 60_000L)
}

/** Plain-words caption for the invite screen; the minutes figure comes from the creation time. */
fun parentInviteCaption(createdAtMillis: Long, nowMillis: Long): String {
    val minutes = parentInviteMinutesLeft(createdAtMillis, nowMillis)
    return if (minutes == 1L) "This code works for about 1 more minute."
    else "This code works for about $minutes more minutes."
}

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

/** The approver's role pick for one row; picking a non-fledgling drops its sponsor pick. */
fun List<NearbyJoinerUi>.withApprovalRole(address: String, role: String): List<NearbyJoinerUi> =
    map {
        if (it.address != address) it
        else it.copy(
            selectedRole = role,
            selectedSponsorHex = if (role == "fledgling") it.selectedSponsorHex else null,
            selectedMembershipKind = if (role == "fledgling") "resident" else it.selectedMembershipKind,
        )
    }

/** The approver's kind pick for one row (`resident` or `helper`). */
fun List<NearbyJoinerUi>.withApprovalKind(address: String, kind: String): List<NearbyJoinerUi> =
    map { if (it.address == address) it.copy(selectedMembershipKind = kind) else it }

/** The approver's sponsor pick for one fledgling row. */
fun List<NearbyJoinerUi>.withApprovalSponsor(address: String, sponsorHex: String?): List<NearbyJoinerUi> =
    map { if (it.address == address) it.copy(selectedSponsorHex = sponsorHex) else it }

/** Plain-words refusal when this row's pick cannot be signed, or null when it can. */
fun approvalPickError(row: NearbyJoinerUi, approverIsFounder: Boolean): String? = when {
    row.selectedRole == "super_user" && !approverIsFounder ->
        "Only the founder can add a super user."
    row.selectedRole == "fledgling" && row.selectedMembershipKind == "helper" ->
        "Helper members cannot be fledglings."
    row.selectedRole == "fledgling" && row.selectedSponsorHex.isNullOrBlank() ->
        "A fledgling needs a sponsor: pick a sponsor first."
    else -> null
}

/** Families left after abandoning the pending join at [active]: that not-yet-enrolled entry is dropped, enrolled families are untouched. */
fun familiesAfterAbandoningPending(families: List<Family>, active: Int): List<Family> =
    families.filterIndexed { index, family -> !(index == active && !family.identity.enrolled) }

/**
 * True when the scanned-code name step is presented as a sheet: the current
 * identity is enrolled and a scan has produced an entry route. Unenrolled
 * scans keep the full-screen first-run flow, so they never show the sheet.
 */
fun UiState.showsNameStepSheet(): Boolean =
    identity?.enrolled == true && entryRoute != null

/** State after dismissing or starting over from the name step: the route is cleared, the screen is unchanged. */
fun UiState.afterEntryRouteCleared(): UiState = copy(
    entryRoute = null, scanMessage = null, setupFresh = null,
    scannedJoinInvite = null, scannedInviteId = null,
)

/**
 * State after a scan produces [route]. An enrolled user stays on their
 * current screen with the name step as a sheet (the transient scanner screen
 * returns to Settings, matching closeScanner's enrolled destination); an
 * unenrolled user goes to the full-screen first-run flow as before. Families
 * and the active family are untouched until the name step completes.
 */
fun UiState.withScannedEntryRoute(route: win.tinyweb.wire.EntryRoute): UiState {
    val nameStepScreen = if (identity?.enrolled == true) {
        if (screen == Screen.SCAN_ENTRY) Screen.SETTINGS else screen
    } else {
        Screen.FIRST_RUN
    }
    return when (route) {
        is win.tinyweb.wire.EntryRoute.Setup -> copy(
            nodeUrl = route.nodeUrl, entryRoute = route, scanMessage = null, screen = nameStepScreen,
        )
        is win.tinyweb.wire.EntryRoute.Join -> copy(
            nodeUrl = route.nodeUrl, entryRoute = route, scannedJoinInvite = route.inviteCode,
            scannedInviteId = null, scanMessage = null, setupFresh = null, screen = nameStepScreen,
            notice = "Nearly there — we just need your name.",
        )
        is win.tinyweb.wire.EntryRoute.Invite -> copy(
            nodeUrl = route.nodeUrl, entryRoute = route, scannedInviteId = route.inviteId,
            scannedJoinInvite = null, scanMessage = null, setupFresh = null, screen = nameStepScreen,
            notice = "Nearly there — we just need your name.",
        )
    }
}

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
