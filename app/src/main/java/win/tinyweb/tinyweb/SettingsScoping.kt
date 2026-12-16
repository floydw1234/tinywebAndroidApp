package win.tinyweb.tinyweb

/**
 * Scoping rule for Settings and the Front Door (brief
 * `BRIEF-settings-android` / iOS `BRIEF-settings-frontdoor-scoping-ios`):
 * both surfaces show the ACTIVE family/neighborhood only. The family
 * switcher itself and device-level items stay global — the one documented
 * exception. Pure value logic: no Compose, no storage, unit-testable.
 */
enum class SettingsScope {
    /** Data of the active [Family] (its box, roster, config). */
    ACTIVE_FAMILY,
    /** Data of the active neighborhood (the active record is a clan). */
    ACTIVE_NEIGHBORHOOD,
    /** This phone as a whole, across every family on it. */
    GLOBAL,
}

/** One row of the Utility Room (see [SettingsScreen] in MainActivity). */
enum class SettingsItem {
    FAMILY_SWITCHER,
    YOUR_DEVICES,
    BACKUP_KEY,
    BOX_SYNC,
    PEOPLE_PERMISSIONS,
    LOCATION_SHARING,
    PENDING,
    JOIN_OR_SET_UP;

    val scope: SettingsScope
        get() = when (this) {
            FAMILY_SWITCHER, YOUR_DEVICES, JOIN_OR_SET_UP -> SettingsScope.GLOBAL
            BACKUP_KEY, BOX_SYNC, PEOPLE_PERMISSIONS, LOCATION_SHARING, PENDING -> SettingsScope.ACTIVE_FAMILY
        }
}

/** One row of the Front Door (see [FrontDoorScreen] in MainActivity). */
enum class FrontDoorItem {
    FAMILY_SWITCHER,
    JOIN_OR_SET_UP,
    REMOTE_INVITE,
    FOUND_NEIGHBORHOOD,
    NEIGHBORHOOD_INVITE,
    NEIGHBORHOOD_MEMBERS,
    FOUNDER_INBOX,
    APPROVE_JOIN,
    PENDING;

    val scope: SettingsScope
        get() = when (this) {
            FAMILY_SWITCHER, JOIN_OR_SET_UP -> SettingsScope.GLOBAL
            NEIGHBORHOOD_INVITE, NEIGHBORHOOD_MEMBERS -> SettingsScope.ACTIVE_NEIGHBORHOOD
            REMOTE_INVITE, FOUND_NEIGHBORHOOD, FOUNDER_INBOX, APPROVE_JOIN, PENDING -> SettingsScope.ACTIVE_FAMILY
        }
}

/** Node URL helpers for same-box neighborhood ownership (mirrors iOS `NeighborhoodFoundingURLs`). */
object FamilyNodeUrls {
    /** Strip a trailing `/d/<name>` hosted suffix to reach primary routes. */
    fun primaryBase(nodeBaseUrl: String): String {
        val trimmed = nodeBaseUrl.trim().trimEnd('/')
        return try {
            val uri = java.net.URI(trimmed)
            val segments = uri.path.trim('/').split('/').filter { it.isNotEmpty() }
            for (i in 0 until segments.size - 1) {
                if (segments[i] == "d") {
                    val prefix = segments.subList(0, i)
                    val path = if (prefix.isEmpty()) "" else "/" + prefix.joinToString("/")
                    val host = uri.host ?: return trimmed
                    val port = if (uri.port > 0) ":${uri.port}" else ""
                    return "${uri.scheme ?: "https"}://$host$port$path"
                }
            }
            trimmed
        } catch (_: Exception) {
            trimmed
        }
    }
}

/**
 * Whether one family's box is the same box as another's: the primary base
 * matches. A clan record only counts as the active home family's own
 * neighborhood when it lives on that family's box.
 */
object FamilyBoxScope {
    fun isSameBox(lhs: Family, rhs: Family): Boolean =
        FamilyNodeUrls.primaryBase(lhs.identity.nodeBaseUrl) ==
            FamilyNodeUrls.primaryBase(rhs.identity.nodeBaseUrl)

    /** True when [active] is a home family that has its own clan sibling on its box. */
    fun activeFamilyHasOwnNeighborhood(active: Family?, families: List<Family>): Boolean {
        if (active == null || active.kind == FamilyKind.CLAN) return false
        return families.any { it.kind == FamilyKind.CLAN && isSameBox(it, active) }
    }

    /** The active record's own clan sibling on the same box, if any. */
    fun ownClanRecord(active: Family?, families: List<Family>): Family? {
        if (active == null) return null
        if (active.kind == FamilyKind.CLAN) return active
        return families.firstOrNull { it.kind == FamilyKind.CLAN && isSameBox(it, active) }
    }
}

/** Front Door card visibility, scoped to the active family (pure gates for tests and UI). */
object FrontDoorScoping {
    /** "Start a neighborhood": home founders only, active family has no own neighborhood. */
    fun showsFoundNeighborhood(
        isFamilyFounder: Boolean,
        isClanFamily: Boolean,
        activeFamilyHasOwnNeighborhood: Boolean,
    ): Boolean = isFamilyFounder && !isClanFamily && !activeFamilyHasOwnNeighborhood

    fun showsNeighborhoodInviteTools(
        isClanFamily: Boolean,
        isNeighborhoodFounder: Boolean,
        activeFamilyHasOwnNeighborhood: Boolean,
    ): Boolean {
        if (isClanFamily) return isNeighborhoodFounder
        return activeFamilyHasOwnNeighborhood
    }

    fun showsNeighborhoodMembers(isClanFamily: Boolean): Boolean = isClanFamily

    /** Founder inbox: active home founder only; never inside a neighborhood. */
    fun showsFounderInbox(isFamilyFounder: Boolean, isClanFamily: Boolean): Boolean =
        isFamilyFounder && !isClanFamily
}

/** UiState fields cleared on family switch so Settings / Front Door never paint the previous family. */
fun UiState.clearedForFamilySwitch(
    index: Int,
    families: List<Family>,
    missedCalls: Map<String, MissedCallNote>,
    screen: Screen,
): UiState {
    val activeFam = families.getOrNull(index)
    val resolvedNode = win.tinyweb.wire.NodeUrlGate.resolvedBaseUrl(
        activeFam?.identity?.nodeBaseUrl.orEmpty(),
        "",
    )
    val missingNode = activeFam?.identity?.enrolled == true && resolvedNode == null
    return copy(
    activeFamily = index,
    screen = screen,
    nodeUrl = resolvedNode.orEmpty(),
    error = if (missingNode) win.tinyweb.wire.NodeUrlGate.MISSING_MESSAGE else null,
    members = emptyList(),
    groups = emptyList(),
    conversations = emptyList(),
    bulletin = null,
    chatLines = emptyList(),
    replyTo = null,
    locations = emptyList(),
    placeNames = emptyMap(),
    locationMessage = null,
    rsvpsByEvent = emptyMap(),
    rsvpErrorsByEvent = emptyMap(),
    rsvpPostingEventIds = emptySet(),
    chores = emptyList(),
    choresError = null,
    choreNotice = null,
    chorePostingIds = emptySet(),
    familyRoles = emptyList(),
    houseLoadBanner = if (missingNode) win.tinyweb.wire.NodeUrlGate.MISSING_MESSAGE else null,
    wallPosts = emptyList(),
    wallPhotos = emptyList(),
    unseenPhotoCount = 0,
    photoWallError = null,
    wallPhotoPostError = null,
    isPostingWallPhoto = false,
    feedComments = emptyMap(),
    feedCommentErrors = emptyMap(),
    photoImages = emptyMap(),
    wallPhotoFailedIds = emptySet(),
    photoDetailBlobId = "",
    announcements = emptyList(),
    announcementsError = null,
    intercomNotice = null,
    pairingCode = families.getOrNull(index)?.pairingCode,
    parentInviteId = families.getOrNull(index)?.parentInviteId,
    parentInviteCreatedAt = families.getOrNull(index)?.parentInviteCreatedAt ?: 0L,
    expectedJoinerName = null,
    nearbyJoiners = emptyList(),
    syncStatus = null,
    syncStatusError = null,
    familyVisibility = emptyList(),
    familyVisibilityMonitoringEnabled = null,
    familyVisibilityError = null,
    familyVisibilityNotice = null,
    familyPermissionsError = null,
    familyMonitoring = null,
    isChangingFamilyMonitoring = false,
    isFamilyAdminBusy = false,
    householdDevices = emptyList(),
    householdFounderHex = null,
    backupKeyStatus = null,
    backupKeyError = null,
    isBackupKeyBusy = false,
    pendingBackupFileData = null,
    backupRecoveryError = null,
    isRecoveringWithBackup = false,
    remoteAddEnabled = null,
    remoteInviteStatus = null,
    remoteInviteWords = null,
    remoteInviteLink = null,
    remoteInviteError = null,
    isRemoteInviteBusy = false,
    // Joiner-side remote-link state stays global across switches (device-level).
    householdName = families.getOrNull(index)?.displayHouseholdName,
    enabledApps = null,
    datasetKind = null,
    missedCalls = missedCalls,
    )
}