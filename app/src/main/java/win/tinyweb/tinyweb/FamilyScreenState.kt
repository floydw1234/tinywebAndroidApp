package win.tinyweb.tinyweb

import win.tinyweb.wire.NodeUrlGate

/** What one family's screen starts with: its saved record, and nothing loaded yet. */
fun openingState(families: List<Family>, familyId: String?, neighborhoodUrl: String? = null): UiState {
    val family = families.firstOrNull { it.id == familyId }
    val enrolled = family?.identity?.enrolled == true
    val nodeUrl = NodeUrlGate.resolvedBaseUrl(family?.identity?.nodeBaseUrl.orEmpty()).orEmpty()
    val missing = if (enrolled && nodeUrl.isEmpty()) NodeUrlGate.MISSING_MESSAGE else null
    return UiState(
        screen = frontScreen(family, neighborhoodUrl),
        neighborhoodUrl = neighborhoodUrl,
        nodeUrl = nodeUrl,
        pairingCode = family?.pairingCode.takeIf { !enrolled },
        enrollmentStatus = if (family != null && !enrolled) "pending" else null,
        parentInviteId = family?.parentInviteId,
        parentInviteCreatedAt = family?.parentInviteCreatedAt ?: 0L,
        missedCalls = family?.missedCalls?.toMap() ?: emptyMap(),
        householdName = family?.displayHouseholdName,
        error = missing,
        houseLoadBanner = missing,
    ).showingFamilies(families, familyId)
}

/** The phone's family list with [familyId] marked as the one being looked at (-1 at the start gate). */
fun UiState.showingFamilies(all: List<Family>, familyId: String?): UiState =
    copy(families = all, activeFamily = all.indexOfFirst { it.id == familyId })

private fun frontScreen(family: Family?, neighborhoodUrl: String?): Screen = when {
    family == null -> Screen.FIRST_RUN
    !family.identity.enrolled -> Screen.PENDING
    neighborhoodUrl != null || family.kind == FamilyKind.CLAN -> Screen.NEIGHBORHOOD_HOME
    else -> Screen.CHATS
}

/**
 * This family's screen as it goes out of view: back where it opens,
 * with nothing half-typed, half-joined or shown-once left behind.
 * What it has loaded stays, so this is not a list of everything it owns.
 */
fun UiState.offScreen(family: Family?): UiState = copy(
    screen = frontScreen(family, neighborhoodUrl), cameFrom = null,
    nodeUrl = family?.identity?.nodeBaseUrl.orEmpty(),
    error = null, notice = null, foundingError = null, foundingNotice = null, neighborhoodMembersNotice = null,
    chatGroup = null, chatPartner = null, chatOlderLoad = OlderLoad.IDLE, profileMember = null, replyTo = null,
    openGameIdHex = "", tvPlayerItem = null, tvPlayerUrl = null, tvSeated = false,
    inLobby = false, lobbyMuted = false, voiceNoteOffer = null, playingVoiceNoteCallId = null,
    callError = null, callMuted = false, callCameraOn = true, callSpeakerOn = false,
    remoteInviteWords = null, pendingBackupFileData = null,
    remoteJoinLink = null, remoteJoinError = null, remoteJoinOpen = false,
).afterEntryRouteCleared()
