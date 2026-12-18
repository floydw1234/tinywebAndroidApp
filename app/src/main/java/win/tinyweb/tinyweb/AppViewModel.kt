package win.tinyweb.tinyweb

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.BuiltNeighborhoodInvite
import win.tinyweb.wire.Chat
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.ChatMediaError
import win.tinyweb.wire.ChatMediaState
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Digests
import win.tinyweb.wire.Announcements
import win.tinyweb.wire.ChoreRepeat
import win.tinyweb.wire.ChoreUpdateAction
import win.tinyweb.wire.Chores
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.ConversationSummary
import win.tinyweb.wire.GroupMessagePayload
import win.tinyweb.wire.HouseAnnouncements
import win.tinyweb.wire.NodeAnnouncement
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.FamilyMonitoring
import win.tinyweb.wire.HouseholdMemberDevices
import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.FrontDoorInbox
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.Hex
import win.tinyweb.wire.NeighborhoodFounding
import win.tinyweb.wire.NeighborhoodMemberFamily
import win.tinyweb.wire.NeighborhoodMemberRow
import win.tinyweb.wire.NeighborhoodUrls
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeTlsPin
import win.tinyweb.wire.NodeEventRsvp
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.FamilyPermissions
import win.tinyweb.wire.FamilyVisibilityPresentation
import win.tinyweb.wire.FamilyVisibilitySetting
import win.tinyweb.wire.FamilyVisibilityWriteResult
import win.tinyweb.wire.Monitoring
import win.tinyweb.wire.MonitoringConversation
import win.tinyweb.wire.MonitoringFlag
import win.tinyweb.wire.MonitoringLogic
import win.tinyweb.wire.MonitoringRecord
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.RefreshRetry
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.VisibilityLevel
import win.tinyweb.wire.RemoteInvite
import win.tinyweb.wire.RemoteInviteLink
import win.tinyweb.wire.RemoteInviteLinkCodec
import win.tinyweb.wire.RemoteInviteRecord
import win.tinyweb.wire.RemoteSealedPayload
import win.tinyweb.wire.NodePhotoComment
import win.tinyweb.wire.NodePhotoPost
import win.tinyweb.wire.NodeWallPhoto
import win.tinyweb.wire.PhotoWallSeen
import win.tinyweb.wire.Photos
import win.tinyweb.wire.BackupBlessing
import win.tinyweb.wire.BackupFileError
import win.tinyweb.wire.BackupKeyError
import win.tinyweb.wire.BackupKeyRegistration
import win.tinyweb.wire.BackupKeyStatus
import win.tinyweb.wire.TinyWebBackupFile
import win.tinyweb.wire.PayloadV2
import win.tinyweb.wire.Records
import win.tinyweb.wire.SenderSession
import win.tinyweb.wire.NodeUrlGate
import win.tinyweb.wire.NodeUrlMissingException
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryCodeException
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.PendingPresenceEnrollment
import win.tinyweb.wire.Presence
import win.tinyweb.wire.PresenceBluetoothState
import win.tinyweb.wire.PresenceFailure
import win.tinyweb.wire.ThreadIds
import win.tinyweb.wire.TinyMessage
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.CallFingerprint
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSignal
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.CallStatsTracker
import win.tinyweb.wire.Calls
import win.tinyweb.wire.TurnCredentialsFetch
import win.tinyweb.wire.TurnIceServer
import win.tinyweb.wire.GroupCallJoinCheck
import win.tinyweb.wire.GroupCallMesh
import win.tinyweb.wire.GroupCallNote
import win.tinyweb.wire.GroupCallRoster
import win.tinyweb.wire.GroupCalls
import win.tinyweb.wire.joinCheck
import win.tinyweb.wire.Checkers
import win.tinyweb.wire.GameChat
import win.tinyweb.wire.GameFold
import win.tinyweb.wire.GameRecord
import win.tinyweb.wire.Games
import win.tinyweb.wire.Neighborhood
import win.tinyweb.wire.NeighborhoodGuestVisit

data class ReactionBadge(val emoji: String, val count: Int, val mine: Boolean, val actors: List<String>)

data class ChatLine(
    val id: String, val text: String?, val mine: Boolean, val senderName: String,
    val timestamp: Long, val undecryptable: Boolean = false,
    val reactions: List<ReactionBadge> = emptyList(),
    val replyToId: String? = null, val replyPreview: String? = null,
    /** Blob id (hex) of attached chat media, when the sealed payload was a DirectMessage carrying media_ref. Direct threads only. */
    val mediaRefHex: String? = null,
)

/** One message's resolved chat media, keyed by blob id hex (mirrors iOS ChatMediaResolution). */
data class ChatMediaResolutionUi(
    val state: ChatMediaState,
    val kind: String? = null,
    val errorMessage: String? = null,
)

enum class Screen {
    FIRST_RUN, PENDING, HOUSE, LIVING_ROOM, KITCHEN, BEDROOM, CHAT, SETTINGS, FRONT_DOOR, ADD_FAMILY,
    SCAN_ENTRY, FAMILY_MAP, TV_PLAYER, GAME_ROOM, GAME_MATCH, TROPHY_SHELF, PERSON, MONITORING_MEMBER,
    MONITORING_THREAD, PHOTO_WALL, PHOTO_DETAIL, STREET, STREET_HOUSE, NEIGHBORHOODS,
}

/** A missed call left at the top of that person's bedroom (persisted per family on this device). */
data class MissedCallNote(val memberHex: String, val atSeconds: Long, val isVideo: Boolean)

/** An offer to leave a voice note, raised when my outgoing call never connected. */
data class VoiceNoteOffer(val callIdHex: String, val partnerHex: String)

/** K30: a live group call in one group conversation, for the room banner. */
data class GroupCallLiveUi(
    val groupIdHex: String, val groupCallIdHex: String,
    val participantHexes: List<String>, val starterHex: String, val isFull: Boolean,
)

/** K30: one voice tile in the group-call grid. */
data class GroupCallTileUi(
    val memberHex: String, val name: String, val isMe: Boolean,
    val phase: String, val reconnecting: Boolean,
)

/** Honest shelf-add progress: copying %, then uploading %, then done or failed. */
data class WatchAddState(
    val phase: String = "idle", // idle | copying | uploading | done | failed
    val percent: Int = 0,
    val message: String? = null,
)

data class NearbyJoinerUi(
    val address: String, val code: String? = null, val displayName: String,
    val bandLabel: String, val isWeak: Boolean, val rssi: Int,
    val approvalError: String? = null,
    val codeHash: String? = null,
    /** The pending began as a fledgling (box `is_fledgling` on the pending entry). */
    val isFledgling: Boolean = false,
    /** The sponsor the pending began with, when it is a fledgling. */
    val fledglingSponsorMemberPubkey: String? = null,
    /** Role the approver picks/confirms for this enrollment. */
    val selectedRole: String = win.tinyweb.wire.EnrollApproval.ROLE_USER,
    /** Kind the approver picks: `resident` or `helper` (helper forces a v3 approval). */
    val selectedMembershipKind: String = win.tinyweb.wire.EnrollApproval.KIND_RESIDENT,
    /** Sponsor the approver picks when the role is fledgling. */
    val selectedSponsorHex: String? = null,
    /** The pending's joining member pubkey, when known. */
    val memberHex: String? = null,
) {
    /** True when this pending is identified by its code hash alone (no raw code). */
    val isHashIdentified: Boolean get() = code.isNullOrBlank() && !codeHash.isNullOrBlank()

    /** Map key for this pending: the raw code when it has one, else its code hash. */
    fun pendingKey(): String? = code?.takeIf { it.isNotBlank() } ?: codeHash?.takeIf { it.isNotBlank() }
}

data class UiState(
    val families: List<Family> = emptyList(), val activeFamily: Int = 0,
    val screen: Screen = Screen.FIRST_RUN, val nodeUrl: String = "",
    val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val pairingCode: String? = null, val enrollmentStatus: String? = null,
    val members: List<NodeUser> = emptyList(), val groups: List<NodeGroup> = emptyList(),
    /** Direct threads from GET /messages/conversations (iOS loadConversations). */
    val conversations: List<ConversationSummary> = emptyList(),
    val bulletin: NodeGroup? = null, val badges: Map<String, Int> = emptyMap(),
    val chatTitle: String = "", val chatContext: String = "", val chatGroup: NodeGroup? = null,
    val chatPartner: NodeUser? = null, val bedroomMember: NodeUser? = null,
    val chatLines: List<ChatLine> = emptyList(), val replyTo: ChatLine? = null,
    val events: List<NodeClient.EventRow> = emptyList(),
    // RSVPs: latest answer per member for each event, by event id hex.
    val rsvpsByEvent: Map<String, List<NodeEventRsvp>> = emptyMap(),
    // Plain-words failure loading or posting answers for one event, by event id hex.
    val rsvpErrorsByEvent: Map<String, String> = emptyMap(),
    // Event ids whose own answer is currently being posted.
    val rsvpPostingEventIds: Set<String> = emptySet(),
    // Chore chart (Kitchen fridge; definitions 181, updates 182): the folded chart from GET /chores, in the box's order.
    val chores: List<NodeChore> = emptyList(),
    // Last chore-chart fetch failure, shown on the chart itself; known-good chores are kept on failure.
    val choresError: String? = null,
    // Plain failure for the last chore action (add, mark done, confirm, send back, delete); null when it went through.
    val choreNotice: String? = null,
    // Chore ids (or "new" for the composer) whose action is currently being posted.
    val chorePostingIds: Set<String> = emptySet(),
    // Flat family roles from GET /family/roles; parents are founders and super users.
    val familyRoles: List<NodeFamilyRole> = emptyList(),
    // House intercom (type 179): newest announcement first, from GET /announcements merged with /content/recent.
    val announcements: List<NodeAnnouncement> = emptyList(),
    // Last announcement-load failure as a house warning; known-good announcements are kept on failure.
    val announcementsError: String? = null,
    // Plain failure for the intercom composer (post refused, etc.); null when the last post went through.
    val intercomNotice: String? = null,
    val enabledApps: List<String>? = null, val configWarning: Boolean = false,
    val configRefusal: String? = null,
    // Non-null when the on-disk FamilyStore could not be opened/parsed:
    // MainActivity blocks on this and nothing is read from or written to
    // an assumed-empty/in-memory store (shim-familystore-fatal-visible).
    val storeFatalMessage: String? = null,
    // Per-step house-load failures in iOS banner wording; null when the last load fully succeeded.
    val houseLoadBanner: String? = null,
    // K3: first-run entry + Bluetooth presence.
    val entryRoute: EntryRoute? = null, val scanMessage: String? = null,
    val setupFresh: Boolean? = null, val scannedJoinInvite: String? = null,
    val scannedInviteId: String? = null,
    val bleJoinerMessage: String? = null, val bleParentMessage: String? = null,
    val nearbyJoiners: List<NearbyJoinerUi> = emptyList(),
    val isPresenceApproving: Boolean = false, val approvingAddress: String? = null, val joinApprovalStatus: String? = null,
    val parentInviteId: String? = null, val parentInviteCreatedAt: Long = 0L, val expectedJoinerName: String? = null,
    // K4: current locations (only members currently sharing), place names, map focus.
    val locations: List<NodeClient.LocationRow> = emptyList(),
    val placeNames: Map<String, String> = emptyMap(),
    val locationMessage: String? = null,
    val mapFocusMemberHex: String? = null,
    // K5 watch: library, own progress, posters (in-memory), player.
    val watchItems: List<win.tinyweb.wire.WatchItem> = emptyList(),
    val watchProgress: Map<String, win.tinyweb.wire.WatchProgressRow> = emptyMap(),
    val watchWarning: String? = null,
    val watchAdd: WatchAddState = WatchAddState(),
    val posters: Map<String, android.graphics.Bitmap> = emptyMap(),
    // K6 Watch Together: the one TV, couch seats, couch chat, TV player.
    val tvState: win.tinyweb.wire.TvStateRow? = null,
    val couchSeats: List<win.tinyweb.wire.CouchSeatRow> = emptyList(),
    val couchChat: List<win.tinyweb.wire.CouchChatRow> = emptyList(),
    val tvRefusal: String? = null,
    val tvNotice: String? = null,
    val tvSeated: Boolean = false,
    val tvPlayerItem: win.tinyweb.wire.WatchItem? = null,
    val tvPlayerUrl: String? = null,
    // K7 calls: live call snapshot, missed-call notes per member, in-call toggles.
    val call: CallSnapshot = CallSnapshot(),
    val missedCalls: Map<String, MissedCallNote> = emptyMap(),
    // K34: missed-call voice notes (fetched records, the offer, playback).
    val missedNotes: List<NodeClient.MissedNoteRow> = emptyList(),
    val voiceNoteOffer: VoiceNoteOffer? = null,
    val playingVoiceNoteCallId: String? = null,
    val callMuted: Boolean = false,
    val callCameraOn: Boolean = true,
    val callSpeakerOn: Boolean = false,
    val callError: String? = null,
    // K29: small quality label + winning path while in a call.
    val callQualityLabel: String = "",
    val callPath: String = "",
    // K30 group calls: live banner per group, ended summary per group, in-call grid.
    val groupCallLiveByGroup: Map<String, GroupCallLiveUi> = emptyMap(),
    val groupCallSummaries: Map<String, String> = emptyMap(),
    val inGroupCall: Boolean = false,
    // Voice lobby (177/178): occupants from GET /lobby/presence, join state, mute, route, plain error.
    val lobbyOccupants: List<win.tinyweb.wire.NodeLobbyOccupant> = emptyList(),
    val inLobby: Boolean = false,
    val lobbyMuted: Boolean = false,
    val lobbyError: String? = null,
    // Lobby audio route: speaker by default, the selector in the lobby bar is the override.
    val lobbyAudioRoute: CallAudioPolicy.LobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE,
    val groupCallGroupIdHex: String = "",
    val groupCallTiles: List<GroupCallTileUi> = emptyList(),
    val groupCallError: String? = null,
    // K36 games: the folded table, the open match, its chat, and the
    // lobby shown without taking over the screen.
    val games: List<win.tinyweb.wire.FoldedGame> = emptyList(),
    val openGameIdHex: String = "",
    val gameChat: List<NodeClient.GameChatRow> = emptyList(),
    val gameError: String? = null,
    val groupCallMinimized: Boolean = false,
    val syncStatus: win.tinyweb.wire.SyncStatus? = null,
    val syncStatusError: String? = null,
    // People & permissions + parent monitoring (A2/A3): visibility rows, flag badges, the open member/thread.
    val familyVisibility: List<FamilyVisibilitySetting> = emptyList(),
    val familyVisibilityMonitoringEnabled: Boolean? = null,
    // Family admin: the real monitoring master switch, the household device list, household name.
    val familyMonitoring: FamilyMonitoring? = null,
    val isChangingFamilyMonitoring: Boolean = false,
    val familyPermissionsError: String? = null,
    val householdDevices: List<HouseholdMemberDevices> = emptyList(),
    val householdFounderHex: String? = null,
    val householdName: String? = null,
    val datasetKind: String? = null,
    val isFamilyAdminBusy: Boolean = false,
    val familyVisibilityError: String? = null,
    val familyVisibilityNotice: String? = null,
    val monitoringFlagCounts: Map<String, Int> = emptyMap(),
    val monitoringPersonHex: String = "",
    val monitoringMemberHex: String = "",
    val monitoringMemberName: String = "",
    val monitoringLevel: VisibilityLevel? = null,
    val monitoringConversations: List<MonitoringConversation> = emptyList(),
    val monitoringFlags: List<MonitoringFlag> = emptyList(),
    val monitoringFeed: List<MonitoringRecord> = emptyList(),
    val monitoringTexts: Map<Long, String> = emptyMap(),
    val monitoringPreviews: Map<String, String> = emptyMap(),
    val monitoringNotViewable: Boolean = false,
    val monitoringError: String? = null,
    val monitoringThreadGroupHex: String = "",
    val monitoringThreadRecords: List<MonitoringRecord> = emptyList(),
    val monitoringThreadTexts: Map<Long, String> = emptyMap(),
    val monitoringThreadReachedStart: Boolean = false,
    val monitoringThreadError: String? = null,
    val monitoringThreadNote: String? = null,
    val monitoringHighlightId: Long? = null,
    val monitoringThreadTargetMessageId: String? = null,
    val monitoringThreadTargetRecordId: Long? = null,
    val monitoringThreadTargetIsJumpable: Boolean = true,
    // Photo wall (types 184 + 165 + 176): the feed from GET /photo-posts, the wall strip from type-165 announcements, per-photo comments and images.
    val wallPosts: List<NodePhotoPost> = emptyList(),
    val wallPhotos: List<NodeWallPhoto> = emptyList(),
    val unseenPhotoCount: Int = 0,
    val photoWallError: String? = null,
    val wallPhotoPostError: String? = null,
    val isPostingWallPhoto: Boolean = false,
    val feedComments: Map<String, List<NodePhotoComment>> = emptyMap(),
    val feedCommentErrors: Map<String, String> = emptyMap(),
    val photoImages: Map<String, android.graphics.Bitmap> = emptyMap(),
    val wallPhotoFailedIds: Set<String> = emptySet(),
    val photoDetailBlobId: String = "",
    // Chat media (direct threads): per-blob resolution, decrypted images, local video files, send flag.
    val chatMediaByBlob: Map<String, ChatMediaResolutionUi> = emptyMap(),
    val chatMediaImages: Map<String, android.graphics.Bitmap> = emptyMap(),
    val chatMediaVideoUris: Map<String, String> = emptyMap(),
    val isSendingChatMedia: Boolean = false,
    // Remote invites (link + 3 words): founder card on the Front Door, joiner card on first run.
    val remoteAddEnabled: Boolean? = null,
    val remoteInviteStatus: RemoteInviteRecord? = null,
    val remoteInviteWords: List<String>? = null,
    val remoteInviteLink: String? = null,
    val remoteInviteError: String? = null,
    val isRemoteInviteBusy: Boolean = false,
    val remoteJoinLink: RemoteInviteLink? = null,
    val remoteJoinError: String? = null,
    val remoteJoinPreview: RemoteSealedPayload? = null,
    val remoteJoinPreviewFailed: Boolean = false,
    // Backup key (Utility Room, BK2): registered state, plain-words error, busy flag.
    val backupKeyStatus: BackupKeyStatus? = null,
    val backupKeyError: String? = null,
    val isBackupKeyBusy: Boolean = false,
    // The newly made backup file (JSON text) that still has to be saved; registration alone is not success.
    val pendingBackupFileData: String? = null,
    // Recovery with a backup (not-enrolled side): plain-words error + busy flag.
    val backupRecoveryError: String? = null,
    val isRecoveringWithBackup: Boolean = false,
    // Street (P6): neighborhood roster, guest visits, knock flow.
    val neighborhoodMembers: List<win.tinyweb.wire.NeighborhoodMemberRow> = emptyList(),
    val cachedClanConfig: win.tinyweb.wire.ClanConfig? = null,
    val neighborhoodMembersError: String? = null,
    val streetFounderHex: String = "",
    val streetVisit: win.tinyweb.wire.NeighborhoodGuestVisit? = null,
    val streetVisitError: String? = null,
    val streetVisitBusy: Boolean = false,
    val hostPendingVisits: List<win.tinyweb.wire.NeighborhoodGuestVisit> = emptyList(),
    val streetVisitNotice: String? = null,
    /** Set on a neighborhood's own model: its base on the family's box. */
    val neighborhoodUrl: String? = null,
    // Starting, inviting to, joining and leaving a neighborhood.
    val neighborhoodMembersNotice: String? = null,
    val isFoundingBusy: Boolean = false,
    val foundingError: String? = null,
    val foundingNotice: String? = null,
    /** An invitation that could not be delivered: its three words and link, to share by hand. */
    val foundingInvite: BuiltNeighborhoodInvite? = null,
    val frontDoorInbox: FrontDoorInbox? = null,
    val frontDoorInboxError: String? = null,
    /** The family changed but a neighborhood was not told; shown with Retry. */
    val rosterPushError: String? = null,
    val isRosterPushing: Boolean = false,
) {
    val identity: Identity? get() = families.getOrNull(activeFamily)?.identity
}

/**
 * The plain-words set-out failure for [gameName], mirroring iOS
 * `surfaceSetOutError` (AppModel.swift): the known friendly lines
 * become a short reason, anything else keeps its first line with
 * the trailing full stop dropped and the first letter lowered.
 */
internal fun setOutErrorMessage(error: Throwable, gameName: String): String {
    val friendly = HumanError.forThrowable(error)
    val reason = when (friendly) {
        HumanError.BOX_NOT_ANSWERING -> "the box didn't answer"
        HumanError.NO_CONNECTION -> "the family box can't be reached"
        HumanError.NOT_A_MEMBER -> "this phone isn't part of the family yet"
        HumanError.SOMETHING_WRONG -> "something went wrong"
        else -> {
            var text = friendly
            while (text.endsWith(".")) text = text.dropLast(1)
            if (text.isNotEmpty()) text = text.first().lowercase() + text.drop(1)
            text
        }
    }
    return "$gameName didn't set out — $reason."
}

/** Box refusal text verbatim when the box sent one, else plain words (iOS `remoteBoxMessage`). */
internal fun remoteBoxMessage(error: Exception): String {
    if (error is NodeHttpException) {
        val trimmed = error.serverError?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed
    }
    return HumanError.forThrowable(error)
}

/**
 * Bedrooms shown in the viewer's House: every member except the viewer
 * (iOS `HouseViewModel.bedrooms`, commit 4ad93a0). The owner never sees
 * their own bedroom tile; every other member still sees it in theirs.
 * Case-insensitive; a null/unknown viewer excludes nothing.
 */
fun bedroomMembers(members: List<NodeUser>, myMemberHex: String?): List<NodeUser> =
    members.filter { !it.pubkeyHex.equals(myMemberHex, ignoreCase = true) }

/** True when [memberHex] is the viewer's own member pubkey (case-insensitive). */
fun isOwnBedroomMember(memberHex: String, myMemberHex: String?): Boolean =
    memberHex.equals(myMemberHex, ignoreCase = true)

/** Enrolled members who can be added to [group]: everyone not already in it (case-insensitive). */
fun groupMemberCandidates(members: List<NodeUser>, group: NodeGroup): List<NodeUser> =
    members.filter { user -> group.membersHex.none { it.equals(user.pubkeyHex, ignoreCase = true) } }

/** True when [group] is the family bulletin (the all-family group selected by [bulletinGroup]). */
fun isBulletinGroup(group: NodeGroup, bulletin: NodeGroup?): Boolean =
    bulletin != null && group.groupIdHex.equals(bulletin.groupIdHex, ignoreCase = true)

/**
 * The family bulletin, matching iOS `House.bulletinGroup`: the first
 * group whose members contain every known member (a subset match —
 * the group may hold extra members), else the first group, else null
 * when there are no groups. With no known members, the first group.
 * Selection only: this never creates a group.
 */
fun bulletinGroup(groups: List<NodeGroup>, users: List<NodeUser>): NodeGroup? {
    if (groups.isEmpty()) return null
    val memberKeys = users.map { it.pubkeyHex.lowercase() }.toSet()
    if (memberKeys.isNotEmpty()) {
        val allFamily = groups.firstOrNull { g -> memberKeys.all { key -> g.membersHex.any { it.equals(key, ignoreCase = true) } } }
        if (allFamily != null) return allFamily
    }
    return groups.first()
}

/**
 * True when the full-screen group-call surface should show. Real
 * group calls keep that surface; the voice lobby (177/178) is a
 * separate session that never opens a call surface.
 */
fun showsGroupCallOverlay(state: UiState): Boolean =
    state.storeFatalMessage == null && state.inGroupCall && !state.groupCallMinimized

/**
 * Member management (add/remove/leave) is offered on ordinary groups only.
 * The bulletin is the group selected by [bulletinGroup], so leave/remove
 * is hidden there. Checked iOS: GroupMembersView
 * has no bulletin exception — this Android hiding is deliberate, see brief.
 */
fun groupAllowsMemberManagement(group: NodeGroup, bulletin: NodeGroup?): Boolean =
    !isBulletinGroup(group, bulletin)

/** Creator-only event gating: edit/delete iff the event's creator is me (case-insensitive). */
fun isEventCreator(event: NodeClient.EventRow, myMemberHex: String?): Boolean =
    myMemberHex != null && event.createdByHex.equals(myMemberHex, ignoreCase = true)

/** The state after leaving a group: conversation closed, back on the Living Room chat list. */
fun leftGroupState(state: UiState, groups: List<NodeGroup>, bulletin: NodeGroup?): UiState =
    state.copy(
        groups = groups, bulletin = bulletin,
        chatGroup = null, chatPartner = null, chatLines = emptyList(), replyTo = null,
        screen = Screen.LIVING_ROOM,
    )

/** Which announcement shows at the top of the House: the newest unless its id was dismissed (iOS `HouseAnnouncements.bannerCandidate`). */
fun houseAnnouncementBanner(announcements: List<NodeAnnouncement>, dismissedId: String?): NodeAnnouncement? =
    HouseAnnouncements.bannerCandidate(announcements, dismissedId)

/**
 * The intercom composer's refusal in plain words, in iOS guard
 * order, or null when the announcement may be posted. The
 * 500-character rule counts the trimmed text's characters.
 */
/** Shown when a knock is tried before the family's founder is known. */
const val FAMILY_NOT_LOADED_FOR_KNOCK = "Your family's details are still loading. Try knocking again in a moment."

fun announcementPostNotice(text: String, isParent: Boolean, hasClient: Boolean, isClan: Boolean = false): String? {
    val trimmed = text.trim()
    return when {
        trimmed.isEmpty() -> "Write something to announce."
        trimmed.length > Announcements.MAX_TEXT_LENGTH -> "That announcement is too long."
        !isParent -> if (isClan) "Only a family's founder can post announcements in the neighborhood." else "Only parents can use the intercom."
        !hasClient -> "Not connected to the family box."
        else -> null
    }
}

/** Author label for the banner: the member's name, or a plain "Announcement" when unknown/empty. */
fun announcementAuthorName(members: List<NodeUser>, announcement: NodeAnnouncement): String {
    if (announcement.memberPubkey.isBlank()) return "Announcement"
    return members.firstOrNull { it.pubkeyHex.equals(announcement.memberPubkey, ignoreCase = true) }?.username
        ?: "Announcement"
}

/** Flag-count badge for one member row; 0 (no badge) when absent. Lookup is case-insensitive. */
fun monitoringBadgeCount(counts: Map<String, Int>, memberHex: String): Int =
    counts.entries.firstOrNull { it.key.equals(memberHex, ignoreCase = true) }?.value ?: 0

/** Newest-feed preview text for one conversation, or null when it is not in the feed (never fetch threads for previews). */
fun monitoringPreviewFor(groupId: String, previews: Map<String, String>): String? =
    previews.entries.firstOrNull { it.key.equals(groupId, ignoreCase = true) }?.value

/** Resolves a DM partner from the enrolled member list (case-insensitive pubkey hex). */
fun memberForDirectChat(members: List<NodeUser>, partnerHex: String): NodeUser? =
    members.firstOrNull { it.pubkeyHex.equals(partnerHex, ignoreCase = true) }

/**
 * Plaintext last-message preview for the conversations list.
 * Null when empty, not strict UTF-8, or not plausible display text (e.g. encrypted preview bytes).
 */
fun conversationLastMessagePreviewText(preview: ByteArray): String? {
    if (preview.isEmpty()) return null
    val text = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(preview))
            .toString()
    } catch (_: Exception) {
        return null
    }
    if (!isPlausibleConversationPreviewText(text)) return null
    return text
}

private fun isPlausibleConversationPreviewText(text: String): Boolean {
    if (text.isEmpty()) return false
    for (ch in text) {
        when (ch) {
            '\n', '\r', '\t' -> continue
        }
        if (Character.isISOControl(ch)) return false
        if (!Character.isDefined(ch)) return false
        when (Character.getType(ch)) {
            Character.PRIVATE_USE.toInt(),
            Character.SURROGATE.toInt(),
            -> return false
        }
    }
    return true
}

/** Decrypted snippet for a flag, from the messages feed; null at metadata level or when not in the feed. */
fun monitoringFlagSnippet(flag: MonitoringFlag, feed: List<MonitoringRecord>, texts: Map<Long, String>): String? =
    MonitoringLogic.targetRecord(flag, feed)?.let { texts[it.id] }

/** Client-side search over the decrypted feed (Full only; the box does no plaintext search). */
fun monitoringSearchResults(query: String, feed: List<MonitoringRecord>, texts: Map<Long, String>): List<MonitoringRecord> =
    MonitoringLogic.search(query, feed, texts)

/** Whether message contents (previews, snippets, search, thread) may be shown at [level]. */
fun monitoringShowsContents(level: VisibilityLevel?): Boolean =
    level != null && MonitoringLogic.showsContents(level)

/** Header banner under "Messages of <name>" (iOS wording). */
fun monitoringLevelBanner(level: VisibilityLevel?): String? = when (level) {
    VisibilityLevel.FULL -> "Full access"
    VisibilityLevel.RECIPIENTS_AND_TIMES -> "People & times only"
    else -> null
}

/** Author label for a photo post/comment: "You" for my own member key, else the member's name (short hex fallback handled by callers with the members list). */
fun photoAuthorLabel(pubkeyHex: String, myMemberHex: String?, members: List<NodeUser>): String {
    if (!myMemberHex.isNullOrBlank() && pubkeyHex.equals(myMemberHex, ignoreCase = true)) return "You"
    return members.firstOrNull { it.pubkeyHex.equals(pubkeyHex, ignoreCase = true) }?.username ?: pubkeyHex.take(8)
}

/** Comment-count wording for a photo detail ("1 comment" / "N comments"). */
fun photoCommentCountLabel(count: Int): String = if (count == 1) "1 comment" else "$count comments"

/** True when a newly registered backup key's file still has to be saved (iOS `backupFileSavePending`). */
fun backupFileSavePending(pendingBackupFileData: String?): Boolean = pendingBackupFileData != null

/** Plain words for backup failures, mirroring iOS `AppModel.backupPlainMessage`. */
fun backupPlainMessage(error: Throwable): String = when (error) {
    is BackupFileError.EmptyPassphrase -> "Enter the passphrase for your backup file."
    is BackupFileError.DecryptionFailed -> "That passphrase doesn't open this backup file. Check it and try again."
    is BackupFileError.MalformedFile, is BackupFileError.UnsupportedKind,
    is BackupFileError.UnsupportedVersion, is BackupFileError.UnsupportedKDF,
    is BackupFileError.UnsupportedCipher, is BackupFileError.KeyMismatch,
    is BackupFileError.InvalidSeed ->
        "That isn't a tinyweb backup file. Pick the backup file you saved and try again."
    is BackupKeyError.BackupKeyEqualsMemberKey -> "That backup key is the same as your member key. Try again."
    else -> HumanError.forThrowable(error)
}

/** Create-flow guard, in plain words; null when the create may proceed. */
fun backupCreateGuardError(passphrase: String, connected: Boolean): String? = when {
    passphrase.isEmpty() -> "Choose a passphrase for your backup file."
    !connected -> "Not connected to the family box."
    else -> null
}

/** Recovery guards, in plain words (iOS order: name first, then passphrase); null when recovery may proceed. */
fun backupRecoveryGuardError(displayName: String, passphrase: String): String? = when {
    displayName.trim().isEmpty() -> "Enter your name."
    !FamilyLineCodec.isStorableText(displayName.trim()) -> DISPLAY_NAME_SEPARATOR_MESSAGE
    passphrase.isEmpty() -> "Enter the passphrase for your backup file."
    else -> null
}

/** Shown when the person's own name contains a character the saved family record cannot store. */
const val DISPLAY_NAME_SEPARATOR_MESSAGE: String =
    "Your name can't contain a vertical bar or a line break. Choose a name without those."

/** Shown when a typed household name contains a character the saved family record cannot store. */
const val ENTERED_HOUSEHOLD_NAME_SEPARATOR_MESSAGE: String =
    "That household name can't be saved on this phone because it contains a vertical bar or a line break. Choose a name without those."

/** Shown when the family box's household name cannot be stored in the saved family record. */
const val BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE: String =
    "The household name from the family box can't be saved on this phone because it contains a vertical bar or a line break. Ask a household admin to rename the household without those."

/**
 * The one ingress gate for the person's own display name entering a
 * [Family]: null when the trimmed name can be stored verbatim, else the
 * plain-words refusal. The separator alphabet is owned by
 * [FamilyLineCodec.isStorableText]; this gate only owns the wording, so
 * encode can never refuse a name this gate admitted.
 */
fun displayNameRefusal(trimmedName: String): String? =
    if (FamilyLineCodec.isStorableText(trimmedName)) null else DISPLAY_NAME_SEPARATOR_MESSAGE

/** Admission outcome for a household name arriving from the box or a typed rename. */
sealed interface HouseholdNameAdmission {
    /** No name (absent or blank): keep the last-good cached name. */
    data object Absent : HouseholdNameAdmission

    /** A storable name, trimmed as stored: may replace the cached name. */
    data class Accepted(val name: String) : HouseholdNameAdmission

    /** A present name the saved record cannot store: keep last-good and surface the refusal. */
    data object Refused : HouseholdNameAdmission
}

/**
 * The one ingress gate for household names entering a [Family] (box fetch,
 * box echo, typed rename): blank reads as [HouseholdNameAdmission.Absent],
 * a storable name as [HouseholdNameAdmission.Accepted], and a name with a
 * separator character as [HouseholdNameAdmission.Refused] — never silently
 * renamed or truncated. Alphabet owned by [FamilyLineCodec.isStorableText].
 */
fun householdNameAdmission(raw: String?): HouseholdNameAdmission {
    val name = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return HouseholdNameAdmission.Absent
    return if (FamilyLineCodec.isStorableText(name)) HouseholdNameAdmission.Accepted(name)
    else HouseholdNameAdmission.Refused
}

/** Short pubkey for display: first/last 12 hex digits with an ellipsis (iOS `TinyWebHex.short`). */
fun backupShortPubkey(hex: String): String =
    if (hex.length > 24) "${hex.take(12)}…${hex.takeLast(12)}" else hex

/** Pending-save transition: the file is held pending, never yet shown as success. */
fun UiState.withPendingBackupFile(data: String): UiState =
    copy(pendingBackupFileData = data, backupKeyError = null)

/** After "I've saved it": pending clears (the caller then reloads the registered state). */
fun UiState.afterConfirmBackupFileSaved(): UiState = copy(pendingBackupFileData = null)

/** After "Save later": pending clears without claiming success (the caller then reloads the state). */
fun UiState.afterDismissPendingBackupFile(): UiState = copy(pendingBackupFileData = null)

/** Plain-words role for the people list. */
fun familyRoleDisplayName(role: String): String = when (role) {
    "founder" -> "Founder"
    "super_user" -> "Super user"
    "user" -> "Member"
    "fledgling" -> "Fledgling"
    else -> role
}

/** Caption shown to a helper in that family's house (P4 helper display). */
const val HELPER_HOUSE_CAPTION: String = "you help run this house"

/** Shown when a family record cannot be saved; the change stays only in this session. */
const val STORE_UNSAVEABLE_MESSAGE: String =
    "Saved families on this phone couldn't be saved. Restart the app to try again."

/**
 * The encode refusal for [families], or null when every record can be
 * saved. [persist] gates on this before enqueueing, so a record that
 * cannot round-trip surfaces [STORE_UNSAVEABLE_MESSAGE] instead of
 * crashing direct persist callers; name ingress keeps stored box state
 * out of this path in the first place.
 */
fun familyEncodeRefusal(families: List<Family>): FamilyCodecException? = try {
    families.forEach { FamilyLineCodec.encode(it) }
    null
} catch (e: FamilyCodecException) {
    e
}

/** Plain-words membership kind (`membership_kind` on the box). */
fun membershipKindDisplayName(kind: String?): String = when (kind?.trim()?.lowercase()) {
    "helper" -> "Helper"
    "resident" -> "Resident"
    null, "" -> "Resident"
    else -> kind
}

/** This member's row in [roles], or null when roles have not loaded (case-insensitive). */
fun myFamilyRoleRow(roles: List<NodeFamilyRole>, myMemberHex: String?): NodeFamilyRole? {
    if (myMemberHex.isNullOrBlank()) return null
    return roles.firstOrNull { it.memberHex.equals(myMemberHex, ignoreCase = true) }
}

/** True when [myMemberHex] helps run this house (P3 helper membership). */
fun isHelperMember(roles: List<NodeFamilyRole>, myMemberHex: String?): Boolean =
    myFamilyRoleRow(roles, myMemberHex)?.isHelper == true

/**
 * Bedrooms a viewer sees: every member except the viewer, and none at
 * all for a helper — a helper has no room tab in that family.
 */
fun bedroomsForViewer(members: List<NodeUser>, myMemberHex: String?, isHelper: Boolean): List<NodeUser> =
    if (isHelper) emptyList() else bedroomMembers(members, myMemberHex)

/**
 * Detail lines for one roles row: membership kind, sponsor and the
 * remote-added mark are never dropped (audit row 19). [nameFor]
 * resolves a member hex to a display name.
 */
fun familyRoleDetailLines(entry: NodeFamilyRole, nameFor: (String) -> String): List<String> = buildList {
    add("Kind: ${membershipKindDisplayName(entry.membershipKind)}")
    entry.sponsorHex?.takeIf { it.isNotBlank() }?.let { add("Sponsor: ${nameFor(it)}") }
    if (entry.remoteAdded) add("Added remotely")
    if (entry.remoteClearedAt != null) add("Remote mark cleared")
}

/**
 * One family, for as long as it is on this phone: its identity, keys,
 * box, house, calls and everything it has loaded. [PhoneModel] makes one
 * per family and puts one on screen; nothing here is ever refilled with
 * another family, so a late answer can only land in the family that
 * asked. With no [familyId] it is the start gate, which founds or joins
 * the first family.
 *
 * With a [neighborhoodUrl] it is one of that family's neighborhoods,
 * made and kept by the family's own model, its [home]: the same identity
 * at another base, with its own rooms. It rings no calls and shares no
 * location; those belong to the family.
 */
class AppViewModel(
    private val phone: PhoneModel,
    val familyId: String?,
    val neighborhoodUrl: String? = null,
    private val home: AppViewModel? = null,
) {
    private val app: Application = phone.app
    /** Everything this family is doing; cancelled when it leaves the phone. */
    private val scope = phone.newModelScope()
    private val _state = MutableStateFlow(openingState(familiesSeenHere(), familyId, neighborhoodUrl))
    val state: StateFlow<UiState> = _state
    /** This family's group keys; in memory only, learned again from its box. */
    private val groupSessions: GroupSessions by lazy { GroupSessions(checkNotNull(identity()) { "no family here" }) }
    private var configRefusalShown = false
    private var pollJob: kotlinx.coroutines.Job? = null
    private val bleAdvertiser by lazy { PresenceAdvertiser(app) }
    private val bleScanner by lazy { PresenceScanner(app) }

    /**
     * The pending enrollment that owns this join's presence answer (its
     * pairing code and the device key that began it). Written at
     * enroll-begin and re-read by the BLE signer at answer time, so a
     * re-begin after advertising started cannot leave the signer holding
     * the first begin's key and code.
     */
    private val pendingPresence = PendingPresenceEnrollment()
    private var sightings: List<BleSighting> = emptyList()
    private val knownPending = LinkedHashMap<String, win.tinyweb.wire.PendingInfo>() // pending key (pairing code or code_hash) -> info

    /** Retry on the blocking error screen. */
    fun retryStoreOpen() = phone.retryStoreOpen()

    /** The store is the phone's: every family stops, whichever one found it unreadable. */
    private fun enterStoreFatal(e: FamilyStoreOpenException) = phone.storeBecameFatal(e)

    /** Blocks this screen; [PhoneModel.storeBecameFatal] has stopped every family. */
    internal fun blockOnUnreadableStore() = _state.update {
        it.copy(
            storeFatalMessage = FamilyStoreOpenException.BLOCKING_MESSAGE,
            families = emptyList(), activeFamily = -1, error = null, houseLoadBanner = null,
        )
    }

    /** The phone's family list as this screen shows it; [PhoneModel] is its only writer. */
    internal fun familiesChanged() {
        _state.update { it.showingFamilies(familiesSeenHere(), familyId) }
        val record = familyId?.let { phone.family(it) } ?: return
        val (left, kept) = synchronized(neighborhoodModels) {
            val left = neighborhoodModels.filterKeys { record.inNeighborhood(it) == null }
            neighborhoodModels.keys.removeAll(left.keys)
            left.values.toList() to neighborhoodModels.values.toList()
        }
        left.forEach { model ->
            if (_openNeighborhood.value === model) _openNeighborhood.value = null
            model.retire()
            FamilyStateManifest.eraseNeighborhoodDurableState(app, record.id, checkNotNull(model.neighborhoodUrl))
        }
        kept.forEach { it.familiesChanged() }
    }

    private fun familiesSeenHere(): List<Family> =
        if (neighborhoodUrl == null) phone.families
        else phone.families.mapNotNull { if (it.id == familyId) it.inNeighborhood(neighborhoodUrl) else it }

    internal fun showNotice(message: String) = _state.update { it.copy(notice = message) }

    internal fun showError(message: String) = _state.update { it.copy(error = message) }

    private val isOnScreen: Boolean get() = phone.current.value === this

    /** This family comes on screen, with whatever it had loaded. */
    internal fun enterScreen() {
        if (_state.value.storeFatalMessage != null || nodeUrlFor() == null) return
        if (identity()?.enrolled == true) {
            startCallPolling()
            loadHouse()
        } else {
            // A pending family is its pending enrollment: hand its code and
            // device key to this family's presence owner, so a challenge
            // after a relaunch or a switch signs for the enrollment the box
            // still holds (main 32addbf; was restoreFromStore before the
            // per-family models).
            val pending = family() ?: return
            val code = pending.pairingCode ?: return
            pendingPresence.begin(pending.identity, code)
            startPolling()
        }
    }

    /**
     * This family goes off screen: everything that runs stops and its
     * live call or lobby ends. What it has loaded stays; the next visit
     * starts at the front of the house.
     */
    internal fun leaveScreen() {
        closeNeighborhood()
        stopEngines()
        _state.update { it.offScreen(family()) }
    }

    /** This family is leaving the phone: nothing may be loaded for it again. */
    internal fun retire() {
        synchronized(neighborhoodModels) { neighborhoodModels.values.toList().also { neighborhoodModels.clear() } }.forEach { it.retire() }
        _openNeighborhood.value = null
        retiredRecord = family()
        stopEngines()
        scope.cancel()
    }

    private fun stopEngines() {
        stopJoinerPresence(); stopPolling(); stopTvPolling(); cancelTvAutoOff(); stopCallPolling(); stopGamePolling()
        invitePollJob?.cancel(); invitePollJob = null
        stopParentPresence(); stopVoiceNotePlayback()
        teardownGroupCallLocal(); groupRosters.clear(); groupCallNotesSeen.clear(); groupPairIds.clear()
        callMachine?.endCall(); callMachine = null; callSince = 0L; closeCallEngine()
        if (lobbySession.isJoined) {
            // Said on the phone's own time: this family may be on its way out.
            phone.scope.launch { try { lobbySession.leave() } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "lobby: leave failed: ${e.message}") } }
        }
        FamilyStateManifest.deleteActiveTempFiles(app)
    }

    /** The record as it was when this family left, so its last goodbyes are still signed as itself. */
    private var retiredRecord: Family? = null
    private fun family(): Family? = familyId?.let { phone.family(it) }
        ?.let { if (neighborhoodUrl == null) it else it.inNeighborhood(neighborhoodUrl) } ?: retiredRecord
    private fun identity(): Identity? = family()?.identity
    private fun nodeUrlFor(fam: Family? = family()): String? {
        val persisted = (fam ?: family())?.identity?.nodeBaseUrl.orEmpty()
        return NodeUrlGate.resolvedBaseUrl(persisted, _state.value.nodeUrl)
    }

    /**
     * The box a family is being added at: the one the scanned code names.
     * Never [nodeUrlFor], which answers with the active family's own box and
     * would send a second family's setup, join or recovery to the first one.
     */
    private fun scannedBoxUrl(): String? = _state.value.entryRoute?.nodeUrl

    /** The neighborhood the scanned code was for, if it was a neighborhood's. */
    private fun scannedNeighborhood(): List<NeighborhoodMembership> =
        listOfNotNull(_state.value.entryRoute?.neighborhoodUrl?.let { NeighborhoodMembership(NeighborhoodUrls.normalize(it)) })

    private fun client(fam: Family? = family()): NodeClient {
        // While the on-disk store is unreadable no wire call may proceed
        // on an in-memory identity (shim-familystore-fatal-visible).
        if (phone.storeIsFatal) throw FamilyStoreOpenException()
        val url = nodeUrlFor(fam) ?: throw NodeUrlMissingException()
        val c = NodeClient(url, BuildConfig.TW_DEV_KEY, fam?.tlsCertSha256)
        // Verified rotation write-back (shim-pin-lifecycle): this is the one
        // traffic construction site, so it is the one place a system-verified
        // rotation reaches the pin record's owner, keyed by family id.
        // Learning a first pin stays at setup; traffic only rotates.
        val famId = fam?.id
        if (famId != null && fam.tlsCertSha256 != null) {
            c.onVerifiedPinRotation = { newPin -> phone.persistVerifiedPin(famId, newPin) }
        }
        return c
    }

    /** This family's client at another base of its own box: the box itself, or a neighborhood on it. */
    private fun clientAt(base: String): NodeClient =
        client(family()?.let { it.copy(identity = it.identity.copy(nodeBaseUrl = base)) })

    private fun persist() = phone.persist()

    private fun updateFamily(transform: (Family) -> Family) {
        val id = familyId ?: return
        phone.updateFamily(id) { if (neighborhoodUrl == null) transform(it) else it.updatedInNeighborhood(neighborhoodUrl, transform) }
    }

    private fun markMissedCall(peerMemberHex: String, isVideo: Boolean) {
        val note = MissedCallNote(peerMemberHex, System.currentTimeMillis() / 1000, isVideo)
        val key = peerMemberHex.lowercase()
        _state.update { it.copy(missedCalls = it.missedCalls + (key to note)) }
        updateFamily { fam -> fam.missedCalls[key] = note; fam }
    }
    fun setNodeUrl(url: String) = _state.update { it.copy(nodeUrl = url.trim()) }

    private fun run(block: suspend () -> Unit) = runWithError(block, null)

    private fun runWithError(block: suspend () -> Unit, onError: ((Exception) -> Unit)?) {
        _state.update { it.copy(busy = true, error = null) }
        scope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: FamilyStoreOpenException) {
                // Store-open failures block the app; they are never a
                // per-action error over an assumed empty store.
                enterStoreFatal(e)
            }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.e("TinyWeb", "action failed: ${HumanError.detail(e)}", e)
                if (onError != null) onError(e) else _state.update { it.copy(error = HumanError.forThrowable(e)) }
            }
            finally { _state.update { it.copy(busy = false) } }
        }
    }

    /**
     * Game set-out failures name the game and the failure in plain
     * words (Game Room redesign, Nov 27, 2026), mirroring iOS
     * `surfaceSetOutError`, e.g. "Chess didn't set out — the box
     * didn't answer." All other failures keep the existing wording.
     */
    private fun surfaceSetOutError(error: Exception, gameName: String) {
        _state.update { it.copy(gameError = setOutErrorMessage(error, gameName)) }
    }

    private fun runSetOut(gameName: String, block: suspend () -> Unit) =
        runWithError(block) { e -> surfaceSetOutError(e, gameName) }

    // ---- first run / enrollment (K1 flow, now per-family) ----

    fun setupFounder(name: String) = run {
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        require(displayNameRefusal(trimmed) == null) { DISPLAY_NAME_SEPARATOR_MESSAGE }
        val nodeUrl = scannedBoxUrl() ?: throw NodeUrlMissingException()
        val id = Identity.generate(trimmed)
        val bootstrap = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
        val (fresh, count) = bootstrap.setupStatus()
        check(fresh && count == 0) { "This box is already set up. Joining happens in person — ask a parent in the family to let you in." }
        var pin = bootstrap.tlsPinFromResponse(null)
        if (pin == null) {
            val info = bootstrap.nodeInfo()
            pin = bootstrap.tlsPinFromResponse("""{"tls_cert_sha256":"${info.tlsCertSha256.orEmpty()}"}""")
        }
        val c = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, pin)
        val (recoveryPub, recoverySec) = Crypto.generateEd25519Keypair()
        c.setupFounder(id, recoveryPub)
        pin = c.tlsPinFromResponse(null) ?: pin
        val fam = Family(
            id.copy(enrolled = true, nodeBaseUrl = nodeUrl), Hex.encode(recoverySec), tlsCertSha256 = pin,
            kind = FamilyKind.fromNodeBase(nodeUrl), neighborhoods = scannedNeighborhood(),
        )
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        phone.addFamily(fam, notice = "Founder setup complete. You are the first member.")
    }

    fun beginJoin(name: String, inviteCode: String?, inviteId: String?) = run {
        android.util.Log.i(BLE_LOG_TAG, "join flow: enroll begin requested name=${name.trim()} inviteIdPrefix=${inviteId?.take(8)} hasInviteCode=${inviteCode != null} inviteCodePrefix=${inviteCode?.take(8)}")
        require(inviteCode != null || inviteId != null) { "Scan a code first." }
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        require(displayNameRefusal(trimmed) == null) { DISPLAY_NAME_SEPARATOR_MESSAGE }
        val nodeUrl = scannedBoxUrl() ?: throw NodeUrlMissingException()
        val id = Identity.generate(trimmed)
        val c = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
        android.util.Log.i(BLE_LOG_TAG, "join flow: calling enroll begin on the family box now inviteIdPrefix=${inviteId?.take(8)} hasInviteCode=${inviteCode != null} name=$trimmed")
        val result = c.enrollBegin(id, inviteId = inviteId)
        // This begin's enrollment now owns the presence answer: a challenge
        // is signed with this identity's device key over this pairing code,
        // even if advertising started under an earlier begin.
        pendingPresence.begin(id, result.code)
        android.util.Log.i(BLE_LOG_TAG, "join flow: enroll begin succeeded inviteIdPrefix=${inviteId?.take(8)} status=${result.status} expiresAt=${result.expiresAt} (pairing code kept off the log)")
        val observedPin = c.tlsPinFromResponse(null)
        val pin = NodeTlsPin.pinAfterReply(observedPin, result.tlsCertSha256) ?: observedPin
        val fam = Family(
            id.copy(enrolled = false, nodeBaseUrl = nodeUrl),
            null,
            pairingCode = result.code,
            pairingCertHex = result.certHex,
            tlsCertSha256 = pin,
            kind = FamilyKind.fromNodeBase(nodeUrl),
            neighborhoods = scannedNeighborhood(),
        )
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        android.util.Log.i(BLE_LOG_TAG, "join flow: enroll begin finished, showing pending waiting screen and starting pending poll (every 2 seconds)")
        phone.addFamily(fam, notice = "Keep this screen open. A parent nearby will let you in.")
    }

    fun pollEnrollment() = run { pollEnrollmentInternal() }

    private suspend fun pollEnrollmentInternal() {
        val code = _state.value.pairingCode ?: family()?.pairingCode ?: error("No pairing in progress.")
        val id = identity() ?: error("No identity.")
        android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll tick, asking the family box for this join's status now")
        val status = client().enrollStatus(code)
        android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll result status=${status.status} expiresAt=${status.expiresAt} (count=1 join checked)")
        _state.update { it.copy(enrollmentStatus = status.status) }
        if (status.status == "approved") {
            android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll says APPROVED, stopping poll and joiner advertising and opening the house")
            stopPolling(); stopJoinerPresence()
            updateFamily { it.copy(identity = id.copy(enrolled = true)) }
            _state.update { it.copy(screen = Screen.HOUSE, notice = "Approved — welcome to the family.", pairingCode = null) }
            PushRegistrar.registerCurrentToken(app); loadHouseInternal()
        } else if (status.status == "expired" || status.status == "unknown") {
            android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll says ${status.status}, stopping poll and joiner advertising")
            stopPolling(); stopJoinerPresence()
            _state.update { it.copy(notice = if (status.status == "expired") "This join request has expired. Join again to get a fresh one." else "This join request is no longer open. Join again to try once more.") }
        } else {
            android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll says ${status.status}, still waiting for a parent to approve")
        }
    }

    private fun startPolling() {
        if (_state.value.storeFatalMessage != null) return
        android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll started (ticks every 2 seconds)")
        pollJob?.cancel()
        pollJob = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(2000)
                try { withContext(Dispatchers.IO) { pollEnrollmentInternal() } } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: pending poll tick failed, will retry on the next tick: ${e.message}", e) /* next tick retries; Check now surfaces errors */ }
                if (_state.value.identity?.enrolled == true) break
            }
        }
    }

    private fun stopPolling() { android.util.Log.i(BLE_LOG_TAG, "join flow: pending poll stopped"); pollJob?.cancel(); pollJob = null }

    /**
     * Escape from a pending join at any stage (live, expired or unknown):
     * stop polling and BLE presence, drop the persisted pending family
     * (pairing code + enrollment state), and return to the first-run
     * screen — or to an enrolled family's house if one remains.
     * Scoped to the pending join, unlike [resetAll]: no enrolled
     * family's data is wiped.
     */
    fun abandonJoin() {
        android.util.Log.i(BLE_LOG_TAG, "join flow: abandon join requested, stopping pending poll and joiner advertising")
        stopPolling(); stopJoinerPresence()
        if (_state.value.identity?.enrolled == true) return
        phone.abandonPendingFamily(this)
    }

    // ---- K3: scanned entry (setup / join), no typed codes ----

    fun openEntryScanner() = _state.update { it.copy(screen = Screen.SCAN_ENTRY, scanMessage = null) }
    fun closeScanner() = _state.update {
        it.copy(screen = if (it.identity?.enrolled == true) Screen.SETTINGS else if (it.families.isEmpty() || it.identity == null) Screen.FIRST_RUN else if (it.identity?.enrolled == true) Screen.HOUSE else Screen.PENDING)
    }
    fun clearEntryRoute() = _state.update { it.afterEntryRouteCleared() }

    fun handleScannedEntryCode(raw: String) {
        val route = try { EntryCode.parse(raw) } catch (e: EntryCodeException) {
            _state.update { it.copy(scanMessage = e.error.plainMessage, entryRoute = null, screen = if (it.identity?.enrolled == true) Screen.SETTINGS else Screen.FIRST_RUN) }
            return
        }
        // Enrolled users keep their screen and get the name step as a sheet;
        // unenrolled users keep the full-screen first-run flow (see JoinFlow).
        _state.update { it.withScannedEntryRoute(route) }
        if (route is EntryRoute.Setup) {
            run {
                val (fresh, _) = NodeClient(route.nodeUrl, BuildConfig.TW_DEV_KEY).setupStatus()
                _state.update {
                    it.copy(setupFresh = fresh, notice = if (fresh) "This box is ready to set up your family." else "This box is already set up. Joining happens in person — ask a parent in the family to let you in.", entryRoute = if (fresh) route else null)
                }
            }
        }
    }

    fun handleSettingsScannedCode(raw: String) = handleScannedEntryCode(raw)

    fun submitScannedEntry(name: String) {
        when (val route = _state.value.entryRoute) {
            is EntryRoute.Setup -> setupFounder(name)
            is EntryRoute.Join -> beginJoin(name, route.inviteCode, null)
            is EntryRoute.Invite -> beginJoin(name, null, route.inviteId)
            null -> Unit // No scanned payload: there is no enrollment to begin.
        }
    }

    /** QR the parent shows a joining person: the invite payload for the invite now on screen. */
    fun parentInvitePayload(): String? {
        val invite = _state.value.parentInviteId ?: return null
        val node = nodeUrlFor() ?: return null
        return EntryCode.inviteString(node, invite)
    }

    // ---- K3: joiner BLE advertising ----

    fun startJoinerPresence() {
        val id = identity()
        if (id == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: joiner presence start skipped, no identity yet"); return }
        val code = _state.value.pairingCode ?: family()?.pairingCode
        if (code == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: joiner presence start skipped, no pairing code (enroll begin has not happened)"); return }
        val identityToken = Presence.serviceDataForCode(code)
        android.util.Log.i(BLE_LOG_TAG, "join flow: joiner presence start requested name=${id.displayName} identityTokenHex=${Hex.encode(identityToken)}")
        bleAdvertiser.onState = { state, detail ->
            android.util.Log.i(BLE_LOG_TAG, "join flow: joiner presence Bluetooth state changed state=$state detail=$detail message=${state.joinerMessage(detail)}")
            _state.update { it.copy(bleJoinerMessage = state.joinerMessage(detail)) }
        }
        bleAdvertiser.onError = { msg -> android.util.Log.e(BLE_LOG_TAG, "join flow: joiner presence error: $msg"); _state.update { it.copy(bleJoinerMessage = msg) } }
        // Advertising starts for the enrollment pending now; the signer
        // below asks that same owner again at answer time, so a re-begin
        // between start and challenge signs the current enrollment.
        pendingPresence.begin(id, code)
        bleAdvertiser.start(id.displayName, identityToken) { nonce, parentPubkey ->
            val answerCode = pendingPresence.currentPairingCode()
            android.util.Log.i(BLE_LOG_TAG, "join flow: joiner signing presence challenge nonceHex=${Hex.encode(nonce)} nonceBytes=${nonce.size} parentPubkeyHex=${Hex.encode(parentPubkey)} pairingCodeHashHex=${answerCode?.let { Hex.encode(Digests.pairingCodeHash(it)) } ?: "<no pending enrollment>"}")
            val signature = pendingPresence.sign(nonce, parentPubkey)
            if (signature == null) {
                android.util.Log.e(BLE_LOG_TAG, "join flow: joiner presence challenge not signed, no pending enrollment at answer time nonceBytes=${nonce.size}")
                ByteArray(0)
            } else {
                android.util.Log.i(BLE_LOG_TAG, "join flow: joiner presence signature created signatureBytes=${signature.size}")
                signature
            }
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: joiner presence start call returned (advertising/GATT callbacks will log what happens next)")
    }

    fun stopJoinerPresence() { android.util.Log.i(BLE_LOG_TAG, "join flow: joiner presence stop requested"); pendingPresence.clear(); try { bleAdvertiser.stop(reason = "stopJoinerPresence() called from AppViewModel (join approved, expired, abandoned, or screen closed)") } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: joiner presence stop threw: ${e.message}", e) } }

    // ---- K3: parent BLE scanning + presence approval ----

    private var invitePollJob: kotlinx.coroutines.Job? = null

    /**
     * "Let someone in" opened: reuse this family's current invite while it
     * is still fresh, minting a new one only when there is none or it has
     * aged past [PARENT_INVITE_LIFETIME_MS]. The invite is persisted per
     * family, so leaving and returning — or relaunching — keeps the same
     * invite while fresh. A successful approval does not consume it;
     * aging out is the only rotation.
     */
    fun openParentInvite() {
        val now = System.currentTimeMillis()
        val fam = family()
        val resolved = resolveParentInvite(fam?.parentInviteId, fam?.parentInviteCreatedAt ?: 0L, now) { EntryCode.newInviteId() }
        if (fam != null && (resolved.minted || fam.parentInviteId != resolved.id || fam.parentInviteCreatedAt != resolved.createdAtMillis)) {
            updateFamily { it.copy(parentInviteId = resolved.id, parentInviteCreatedAt = resolved.createdAtMillis) }
        }
        if (resolved.minted) {
            // Re-key the watched-pending set to the new invite: enrollments
            // tagged with the old invite can no longer be let in from here.
            val staleCodes = knownPending.filterValues { !it.inviteId.equals(resolved.id, ignoreCase = true) }.keys
            staleCodes.forEach { knownPending.remove(it) }
            _state.update { it.copy(nearbyJoiners = emptyList(), expectedJoinerName = null) }
            bleScanner.setWatchedEnrollments(emptyList(), resolved.id)
        }
        _state.update { it.copy(parentInviteId = resolved.id, parentInviteCreatedAt = resolved.createdAtMillis, joinApprovalStatus = null) }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent invite opened inviteIdPrefix=${resolved.id.take(8)} mintedNew=${resolved.minted} createdAt=${resolved.createdAtMillis}")
        startInvitePolling()
    }

    /** Plain-words caption for the invite now on screen, from its creation time. */
    fun parentInviteCaption(nowMillis: Long = System.currentTimeMillis()): String? {
        if (_state.value.parentInviteId == null) return null
        return parentInviteCaption(_state.value.parentInviteCreatedAt, nowMillis)
    }

    /**
     * "Let someone in" closed: stop polling and scanning only. The invite
     * and the watched-pending set keyed to it are kept, so a joiner who
     * scanned the code can still appear when the parent comes back.
     */
    fun closeParentInvite() {
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent invite closed, stopping pending poll and parent scanning")
        invitePollJob?.cancel(); invitePollJob = null
        stopParentPresence()
    }

    private fun startInvitePolling() {
        if (_state.value.storeFatalMessage != null) return
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll started (ticks every 2 seconds) inviteIdPrefix=${_state.value.parentInviteId?.take(8)}")
        invitePollJob?.cancel()
        invitePollJob = scope.launch {
            while (true) {
                try { refreshParentInvitePending() } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll tick failed, will retry on the next tick: ${e.message}", e) /* next tick retries */ }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    /** Key the pending list on the invite now shown: these are the enrollments the BLE matcher watches for. */
    private suspend fun refreshParentInvitePending() {
        val invite = _state.value.parentInviteId
        if (invite == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll skipped, no parent invite on screen"); return }
        val approver = identity()
        if (approver == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll skipped, no approver identity inviteIdPrefix=${invite.take(8)}"); return }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll tick, fetching pending list from the family box inviteIdPrefix=${invite.take(8)}")
        val entries = withContext(Dispatchers.IO) { client().enrollPendingList(approver) }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll result count=${entries.size} total, statuses=${entries.map { it.status }} inviteIds=${entries.map { it.inviteId?.take(8) }} names=${entries.map { it.displayName }}")
        val matched = entries.filter { it.status == "pending" && it.inviteId?.equals(invite, ignoreCase = true) == true }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll matched count=${matched.size} for this invite inviteIdPrefix=${invite.take(8)} names=${matched.map { it.displayName }} (these are now watched for BLE matching)")
        for (entry in matched) {
            val key = entry.pendingKey()
            if (key == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending entry has no code or code_hash, skipping it name=${entry.displayName} inviteIdPrefix=${entry.inviteId?.take(8)}"); continue }
            rememberPending(key, entry)
        }
        bleScanner.setWatchedEnrollments(
            matched.mapNotNull { entry -> entry.watchedEnrollment() },
            invite,
        )
        matched.firstOrNull()?.displayName?.let { name ->
            _state.update { it.copy(expectedJoinerName = name) }
        }
    }

    fun startParentPresence() {
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan start requested inviteIdPrefix=${_state.value.parentInviteId?.take(8)} knownPendingCount=${knownPending.size}")
        bleScanner.onState = { state, detail ->
            android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence Bluetooth state changed state=$state detail=$detail message=${state.parentMessage(detail)}")
            _state.update { it.copy(bleParentMessage = state.parentMessage(detail)) }
        }
        bleScanner.onSightings = { list ->
            android.util.Log.i(BLE_LOG_TAG, "join flow: parent sightings callback count=${list.size} sightings=${list.map { "${it.address} rssi=${it.rssi} name=${it.name} code=${it.code}" }}")
            sightings = list; refreshNearby()
        }
        bleScanner.startScanning()
        refreshNearby()
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan start call returned (scan callbacks will log results)")
    }

    fun stopParentPresence() { android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan stop requested"); try { bleScanner.stopScanning(reason = "stopParentPresence() called from AppViewModel (parent screen closed)") } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent presence scan stop threw: ${e.message}", e) } }

    private fun refreshNearby() {
        // Sightings arrive already identity-matched over GATT: each carries
        // the enrollment code its token matched. No advertisement bytes here.
        // A row's approval failure survives refreshes so it stays retryable.
        val previousErrors = _state.value.nearbyJoiners.associate { it.address to it.approvalError }
        val previousRows = _state.value.nearbyJoiners.associateBy { it.address }
        val matched = sightings.mapNotNull { s ->
            val key = s.pendingKey() ?: return@mapNotNull null
            val info = knownPending[key] ?: return@mapNotNull null
            val previous = previousRows[s.address]
            NearbyJoinerUi(
                address = s.address, code = s.code, codeHash = s.codeHash,
                displayName = s.name ?: info.displayName ?: "Someone nearby",
                bandLabel = s.band.label, isWeak = s.band.isWeak, rssi = s.rssi,
                approvalError = previousErrors[s.address],
                isFledgling = info.isFledgling,
                fledglingSponsorMemberPubkey = info.fledglingSponsorMemberPubkey,
                selectedRole = previous?.selectedRole ?: win.tinyweb.wire.EnrollApproval.defaultRoleFor(info),
                selectedMembershipKind = previous?.selectedMembershipKind ?: win.tinyweb.wire.EnrollApproval.KIND_RESIDENT,
                selectedSponsorHex = previous?.selectedSponsorHex
                    ?: win.tinyweb.wire.EnrollApproval.defaultSponsorFor(info),
                memberHex = info.memberHex,
            )
        }.sortedByDescending { it.rssi }
        android.util.Log.i(BLE_LOG_TAG, "join flow: nearby joiners refreshed count=${matched.size} joiners=${matched.map { "${it.address} name=${it.displayName} rssi=${it.rssi} band=${it.bandLabel}" }} sightingsCount=${sightings.size} knownPendingCount=${knownPending.size}")
        _state.update { it.copy(nearbyJoiners = matched) }
    }

    private fun rememberPending(key: String, info: win.tinyweb.wire.PendingInfo) {
        android.util.Log.i(BLE_LOG_TAG, "join flow: remembering pending joiner name=${info.displayName} status=${info.status} inviteIdPrefix=${info.inviteId?.take(8)} expiresAt=${info.expiresAt} (code kept off the log)")
        knownPending[key] = info
        refreshNearby()
    }

    /**
     * The one approval action: pressing a row's Allow button. Running the
     * presence exchange and submitting the approval happens only from
     * here. A failure is said in plain words on that row, and the button
     * stays available to retry.
     */
    /** The approver picks this row's role before tapping Allow. */
    fun selectApprovalRole(address: String, role: String) =
        _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalRole(address, role)) }

    /** The approver picks this row's kind (`resident`/`helper`) before tapping Allow. */
    fun selectApprovalKind(address: String, kind: String) =
        _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalKind(address, kind)) }

    /** The approver picks this fledgling row's sponsor before tapping Allow. */
    fun selectApprovalSponsor(address: String, sponsorHex: String?) =
        _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalSponsor(address, sponsorHex)) }

    fun approveNearby(address: String) {
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve requested (Allow tapped) address=$address isPresenceApproving=${_state.value.isPresenceApproving} nearbyCount=${_state.value.nearbyJoiners.size}")
        if (_state.value.isPresenceApproving) { android.util.Log.i(BLE_LOG_TAG, "join flow: approve ignored, another approval is already running address=$address"); return }
        val nearby = _state.value.nearbyJoiners.firstOrNull { it.address == address }
        if (nearby == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed, no nearby joiner row for address=$address (row already gone)"); return }
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(
            nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex, isFamilyFounder(),
        )
        if (pickError != null) {
            _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, pickError)) }
            return
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approving nearby joiner address=$address name=${nearby.displayName} rssi=${nearby.rssi} band=${nearby.bandLabel}")
        val approver = identity()
        if (approver == null) {
            android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed, this phone has no finished identity yet address=$address")
            _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, "You need to finish joining before you can let someone else in.")) }
            return
        }
        _state.update {
            it.copy(
                isPresenceApproving = true, approvingAddress = address, error = null,
                nearbyJoiners = it.nearbyJoiners.clearingApprovalError(address),
            )
        }
        scope.launch {
            try {
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve attempt 1 starting address=$address name=${nearby.displayName}")
                withContext(Dispatchers.IO) { presenceApproveAttempt(approver, nearby) }
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve succeeded address=$address name=${nearby.displayName}")
            } catch (e: Exception) {
                // Stale challenge: fetch a fresh one automatically, once.
                val msg = HumanError.serverText(e)
                android.util.Log.e(BLE_LOG_TAG, "join flow: approve attempt 1 failed address=$address error=${HumanError.detail(e)}", e)
                if (PresenceFailure.isStaleChallenge(msg)) {
                    android.util.Log.i(BLE_LOG_TAG, "join flow: approve failure was a stale challenge, fetching a fresh challenge and retrying once address=$address")
                    try {
                        withContext(Dispatchers.IO) { presenceApproveAttempt(approver, nearby) }
                        android.util.Log.i(BLE_LOG_TAG, "join flow: approve retry (fresh challenge) succeeded address=$address name=${nearby.displayName}")
                    } catch (e2: Exception) {
                        val plain = HumanError.forThrowable(e2)
                        android.util.Log.e(BLE_LOG_TAG, "join flow: approve retry failed address=$address error=$plain detail=${HumanError.detail(e2)}", e2)
                        _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, plain)) }
                    }
                } else {
                    val plain = HumanError.forThrowable(e)
                    android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed (not retrying) address=$address error=$plain detail=${HumanError.detail(e)}")
                    _state.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, plain)) }
                }
            } finally {
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve flow finished address=$address, clearing approving state")
                _state.update { it.copy(isPresenceApproving = false, approvingAddress = null) }
            }
        }
    }

    private suspend fun presenceApproveAttempt(approver: Identity, nearby: NearbyJoinerUi) {
        val c = client()
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve attempt fetching pending info from the family box address=${nearby.address} name=${nearby.displayName}")
        val info = if (nearby.isHashIdentified) {
            knownPending[nearby.pendingKey()] ?: error("This join request is no longer open. Ask them to try again.")
        } else {
            withContext(Dispatchers.IO) { c.enrollPending(approver, nearby.code!!) }
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve pending info result address=${nearby.address} status=${info.status} name=${info.displayName} inviteIdPrefix=${info.inviteId?.take(8)} expiresAt=${info.expiresAt} hasCertHash=${info.certHashHex != null} (member/device pubkeys kept off the log)")
        check(info.status == "pending") { "This join request is no longer open. Ask them to try again." }
        val certHash = info.certHashHex ?: error("The family box sent an incomplete join request. Ask them to try again.")
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge fetch started address=${nearby.address}, asking the family box for a fresh challenge nonce now")
        val (nonceHex, challengeExpiresAt) = withContext(Dispatchers.IO) { c.presenceChallenge(approver, nearby.code, nearby.codeHash) }
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge fetch succeeded address=${nearby.address} noncePrefix=${nonceHex.take(16)}... nonceBytes=${nonceHex.length / 2} expiresAt=$challengeExpiresAt")
        val nonce = Hex.decode(nonceHex)
        require(nonce.size == Presence.NONCE_SIZE) { "The family box sent a short presence challenge. Try again." }
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge checked address=${nearby.address} nonceBytes=${nonce.size} expectedNonceBytes=${Presence.NONCE_SIZE}")
        val challengeValue = Presence.challengeWriteValue(nonce, approver.devicePubkey)
            ?: error("This phone could not start the in-person check. Try again.")
        android.util.Log.i(BLE_LOG_TAG, "join flow: running BLE presence exchange address=${nearby.address} challengeBytes=${challengeValue.size} challengePrefix=${Hex.encode(challengeValue.copyOf(minOf(8, challengeValue.size)))}...")
        val expectedToken = win.tinyweb.wire.WatchedEnrollment(nearby.code, codeHash = nearby.codeHash).expectedIdentityToken()
        val exchange = bleScanner.runExchange(nearby.address, challengeValue, expectedToken)
        android.util.Log.i(BLE_LOG_TAG, "join flow: BLE presence exchange succeeded address=${nearby.address} joinerName=${exchange.joinerName} signaturePrefix=${Hex.encode(exchange.signature.copyOf(minOf(8, exchange.signature.size)))}... signatureBytes=${exchange.signature.size}")
        if (exchange.joinerName != null) {
            sightings = sightings.map { if (it.address == nearby.address) it.copy(name = exchange.joinerName) else it }
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve submission started address=${nearby.address} name=${info.displayName ?: nearby.displayName} noncePrefix=${nonceHex.take(16)}... signaturePrefix=${Hex.encode(exchange.signature.copyOf(minOf(8, exchange.signature.size)))}..., sending approve to the family box now")
        val approveResult = withContext(Dispatchers.IO) {
            c.enrollApprove(
                approver, nearby.code, nearby.codeHash, info.memberHex ?: "", info.deviceHex ?: "", certHash, nonceHex, Hex.encode(exchange.signature),
                role = nearby.selectedRole,
                membershipKind = nearby.selectedMembershipKind,
                fledglingSponsorMemberPubkey = nearby.selectedSponsorHex ?: info.fledglingSponsorMemberPubkey,
            )
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve submission succeeded address=${nearby.address} name=${info.displayName ?: nearby.displayName} result=$approveResult")
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve done, removing this joiner from the watched pending list address=${nearby.address} remainingKnownPending=${knownPending.size - 1}")
        knownPending.remove(nearby.pendingKey())
        bleScanner.setWatchedEnrollments(
            knownPending.values.mapNotNull { info -> info.watchedEnrollment() },
            _state.value.parentInviteId,
        )
        refreshNearby()
        _state.update { it.copy(joinApprovalStatus = "${info.displayName ?: nearby.displayName} can now open the app on their phone.", expectedJoinerName = null) }
        loadHouseInternal()
        pushFamilyRosterInternal()
    }

    // ---- K4: location sharing ----

    fun hasFineLocation(): Boolean = phone.hasFineLocation()

    fun hasBackgroundLocation(): Boolean = phone.hasBackgroundLocation()

    /** Permission was refused: sharing stays off, said in plain words. */
    fun onLocationPermissionDenied() {
        _state.update { it.copy(locationMessage = "Location sharing stays off because this phone did not allow TinyWeb to use your location. To share, open Settings, tap Apps, TinyWeb, Permissions, Location, and allow it, then choose sharing again here.") }
    }

    fun setLocationPrecise(precise: Boolean) = updateFamily { it.copy(locationPrecise = precise) }

    fun setLocationMode(mode: String) {
        val fam = family() ?: return
        if (mode == fam.locationMode) return
        if (mode == LocationModes.OFF) {
            // Publish the tombstone once, best effort, then stop.
            val before = fam
            scope.launch {
                withContext(Dispatchers.IO) { try { LocationPublisher(app).publishTombstone(before) } catch (e: Exception) { null } }
                updateFamily { it.copy(locationMode = LocationModes.OFF) }
                phone.applyLocationSharing()
                _state.update { it.copy(locationMessage = "Location sharing is off. Your family can no longer see where you are.") }
                loadLocationsInternal()
            }
            return
        }
        updateFamily { it.copy(locationMode = mode) }
        phone.applyLocationSharing()
        _state.update {
            it.copy(locationMessage = if (mode == LocationModes.WHILE_USING) "Sharing while you use TinyWeb. Your family can see roughly where you are when the app is open."
                else "Sharing is on, even when TinyWeb is in the background. A note stays in your notifications while it is on, and you can turn it off here any time.")
        }
        if (mode == LocationModes.WHILE_USING) phone.requestImmediateFix()
    }

    fun loadLocations() = run { loadLocationsInternal() }

    internal suspend fun loadLocationsInternal() {
        try { loadLocationsThrowing() } catch (e: Exception) { /* best-effort outside the house load */ }
    }

    /** Locations fetch that throws on failure, for the house load's Locations step. */
    private suspend fun loadLocationsThrowing() {
        if (!ClanSpaces.houseLoaderMayRun(isClan())) return
        val id = identity() ?: return; if (!id.enrolled) return
        val rows = client().locations(id)
        _state.update { it.copy(locations = rows) }
        // Reverse-geocode on this phone, lazily, for rows we have not named yet.
        val missing = rows.filter { !_state.value.placeNames.containsKey(it.memberHex.lowercase()) }
        for (row in missing) {
            val name = withContext(Dispatchers.IO) { PlaceNames.reverse(app, row.latitude, row.longitude) }
            if (name != null) _state.update { it.copy(placeNames = it.placeNames + (row.memberHex.lowercase() to name)) }
        }
    }

    fun openFamilyMap(focusMemberHex: String?) {
        if (isClan()) return
        _state.update { it.copy(screen = Screen.FAMILY_MAP, mapFocusMemberHex = focusMemberHex) }
        loadLocations()
    }

    /** True when the active family is a clan (neighborhood) space (P5). */
    fun isClan(): Boolean = _state.value.isClanSpace()

    /**
     * Neighborhood admin for knocks at the family's door: founder or super
     * user of this phone's own family, the box's host approvers
     * (`is_host_approver`). Read from the family's roles, never the
     * neighborhood dataset's, which has no users and so no roles.
     */
    fun iAmClanAdmin(): Boolean = isClan() && FamilyPermissions.isAdminRole(myFamilyRole())

    /**
     * Who may post an announcement here: a parent at home; in a
     * neighborhood only a family's founder, as the box rules (family
     * founders hold the founder role there, every other member the plain
     * member role, and only admins may post).
     */
    fun canPostAnnouncement(): Boolean = if (isClan()) myFamilyRole() == "founder" else iAmHouseholdParent()

    fun neighborhoodName(): String? = _state.value.cachedClanConfig?.neighborhoodName

    fun streetHouses(): List<StreetHouse> {
        if (!isClan()) return emptyList()
        val mine = householdFounder()
        return StreetViewModel.houses(_state.value.neighborhoodMembers, _state.value.cachedClanConfig, mine)
    }

    fun streetHouse(forFounderPubkey: String): StreetHouse? =
        StreetViewModel.house(forFounderPubkey, streetHouses())

    fun loadNeighborhoodMembers() {
        if (!isClan()) {
            _state.update {
                it.copy(neighborhoodMembers = emptyList(), cachedClanConfig = null, neighborhoodMembersError = null)
            }
            return
        }
        val id = identity() ?: return
        val familyId = family()?.id ?: return
        fun currentFamily() = family()?.id == familyId
        scope.launch {
            _state.update { it.copy(neighborhoodMembersError = null) }
            try {
                val membersReply = withContext(Dispatchers.IO) { client().neighborhoodMembers(id) }
                val clanReply = withContext(Dispatchers.IO) { client().neighborhoodClan(id) }
                // Both lists count: either one showing this family proves it is still in.
                if (neighborhoodUrl != null && NeighborhoodFounding.isGone(clanReply.clanConfig, membersReply.members + clanReply.members, householdFounder())) {
                    home?.forgetNeighborhood(
                        neighborhoodUrl,
                        "That neighborhood is no longer on your box, so it has been removed from this phone. You can start a new neighborhood or join one again from the Front Door.",
                    )
                    return@launch
                }
                val members = if (membersReply.members.isEmpty()) {
                    clanReply.members.ifEmpty { membersReply.members }
                } else {
                    membersReply.members
                }
                if (!currentFamily()) return@launch
                _state.update {
                    it.copy(
                        neighborhoodMembers = members,
                        cachedClanConfig = clanReply.clanConfig ?: it.cachedClanConfig,
                        neighborhoodMembersError = null,
                    )
                }
                refreshHostPendingVisits()
            } catch (e: Exception) {
                if (!currentFamily()) return@launch
                _state.update {
                    it.copy(neighborhoodMembersError = remoteBoxMessage(e))
                }
            }
        }
    }

    private fun refreshHostPendingVisits() {
        if (!isClan() || !iAmClanAdmin()) {
            _state.update { it.copy(hostPendingVisits = emptyList()) }
            return
        }
        val id = identity() ?: return
        // Knocks at the door are addressed to the family by its founder's
        // key; with the founder unknown there is no door to ask about.
        val hostFounder = householdFounder()
        if (hostFounder == null) {
            _state.update { it.copy(hostPendingVisits = emptyList()) }
            return
        }
        scope.launch {
            try {
                val visits = withContext(Dispatchers.IO) {
                    client().neighborhoodVisitsByHost(id, hostFounder)
                }
                _state.update {
                    it.copy(hostPendingVisits = visits.filter { v -> v.status == "pending" })
                }
            } catch (_: Exception) {
                _state.update { it.copy(hostPendingVisits = emptyList()) }
            }
        }
    }

    fun openStreet() {
        _state.update { it.copy(screen = Screen.STREET) }
        loadNeighborhoodMembers()
    }

    fun openStreetHouse(founderHex: String) {
        _state.update {
            it.copy(screen = Screen.STREET_HOUSE, streetFounderHex = founderHex, streetVisit = null, streetVisitError = null)
        }
        loadNeighborhoodMembers()
        val house = streetHouse(founderHex)
        if (house != null && house.isVisitable) {
            knockOnHouse(founderHex)
        }
    }

    fun knockOnHouse(hostHouseholdFounderHex: String) {
        val id = identity() ?: return
        // The knock names this family by its founder's key, never this
        // phone's in its place: for a parent or kid that names no family
        // and the box refuses the knock.
        val visitorFounder = householdFounder()
        if (visitorFounder == null) {
            _state.update { it.copy(streetVisitError = FAMILY_NOT_LOADED_FOR_KNOCK) }
            return
        }
        if (hostHouseholdFounderHex.equals(visitorFounder, ignoreCase = true)) return
        _state.update { it.copy(streetVisitBusy = true, streetVisitError = null) }
        scope.launch {
            try {
                val knockedAt = System.currentTimeMillis() / 1000
                val sig = withContext(Dispatchers.Default) {
                    Neighborhood.signKnock(id, id.memberHex(), visitorFounder, hostHouseholdFounderHex, knockedAt)
                }
                val body = Neighborhood.knockBody(id.memberHex(), visitorFounder, hostHouseholdFounderHex, knockedAt, sig)
                val visit = withContext(Dispatchers.IO) { client().neighborhoodVisitKnock(id, body) }
                _state.update { it.copy(streetVisit = visit, streetVisitBusy = false, streetVisitNotice = null) }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitError = HumanError.forThrowable(e),
                    )
                }
            }
        }
    }

    fun admitHostVisit(visit: NeighborhoodGuestVisit) {
        val id = identity() ?: return
        _state.update { it.copy(streetVisitBusy = true, streetVisitNotice = null) }
        scope.launch {
            try {
                val admittedAt = System.currentTimeMillis() / 1000
                val sig = withContext(Dispatchers.Default) { Neighborhood.signAdmit(id, visit, admittedAt, null) }
                val body = Neighborhood.admitBody(visit.visitId, admittedAt, sig, null)
                withContext(Dispatchers.IO) { client().neighborhoodVisitAdmit(id, body) }
                _state.update { it.copy(streetVisitBusy = false, streetVisitNotice = "Guest admitted for the day.") }
                loadNeighborhoodMembers()
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitNotice = HumanError.forThrowable(e),
                    )
                }
            }
        }
    }

    fun denyHostVisit(visit: NeighborhoodGuestVisit) {
        val id = identity() ?: return
        _state.update { it.copy(streetVisitBusy = true, streetVisitNotice = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client().neighborhoodVisitDeny(id, visit.visitId) }
                _state.update { it.copy(streetVisitBusy = false, streetVisitNotice = "Knock declined.") }
                loadNeighborhoodMembers()
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitNotice = HumanError.forThrowable(e),
                    )
                }
            }
        }
    }

    fun openStreetBulletinBoard() {
        openLivingRoom()
    }

    // ---- House ----

    fun loadHouse() = run { loadHouseInternal() }

    /** Injectable backoff seam for house-step retries; tests replace it so they never sleep. */
    internal var houseStepSleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }

    /** One named house-load step plus its idempotent (read-only GET) tag, kept for the post-pass re-run. */
    private class HouseStep(val name: String, val idempotent: Boolean, val run: suspend () -> Unit)

    /** Runs one house step with retry (see [RefreshRetry]); records the final failure in [failures]. */
    private suspend fun runHouseStep(step: HouseStep, failures: LinkedHashMap<String, Throwable>) {
        for (attempt in 0..RefreshRetry.BACKOFF_MS.size) {
            try {
                step.run()
                failures.remove(step.name)
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == RefreshRetry.BACKOFF_MS.size ||
                    !RefreshRetry.isRefreshRetryable(e, step.idempotent)
                ) {
                    failures[step.name] = e
                    return
                }
                houseStepSleep(RefreshRetry.BACKOFF_MS[attempt])
            }
        }
    }

    /** One single attempt of a step, with no retry: the post-pass re-run. */
    private suspend fun runHouseStepOnce(step: HouseStep, failures: LinkedHashMap<String, Throwable>) {
        try {
            step.run()
            failures.remove(step.name)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failures[step.name] = e
        }
    }

    private suspend fun loadHouseInternal() {
        val id = identity() ?: return; if (!id.enrolled) return
        if (nodeUrlFor() == null) {
            _state.update { it.copy(houseLoadBanner = NodeUrlGate.MISSING_MESSAGE, error = NodeUrlGate.MISSING_MESSAGE) }
            return
        }
        val c = client()
        val fam = family() ?: return
        if (!fam.lastEntered.containsKey("__init__")) fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        var users: List<NodeUser>? = null
        var groups: List<NodeGroup>? = null
        var bulletin: NodeGroup? = null
        var householdNameRefusal: String? = null
        // Every step is a read-only GET; Bulletin only selects among the
        // groups already fetched (iOS behavior), so it is idempotent too.
        val steps = listOf(
            HouseStep("Members", idempotent = true) {
                val fetched = c.users(id)
                users = fetched
                _state.update { it.copy(members = fetched) }
            },
            HouseStep("Groups", idempotent = true) {
                val fetched = c.groups(id)
                groups = fetched
                _state.update { it.copy(groups = fetched) }
            },
            HouseStep("Conversations", idempotent = true) {
                val fetched = c.conversations(id, id.memberHex())
                _state.update { it.copy(conversations = fetched) }
            },
            HouseStep("Household config", idempotent = true) config@{
                // Which rooms show is the family's own setting, in its neighborhoods too.
                if (home != null) {
                    _state.update { it.copy(enabledApps = home._state.value.enabledApps) }
                    return@config
                }
                // householdConfig returns null on a non-200 reply (its contract);
                // transport/pin failures still throw and are recorded here.
                val cfg = c.householdConfig(id)
                val full = try { c.householdConfigFull(id) } catch (e: Exception) { null }
                // The box sends "" until a name is set; blank reads as no name.
                // A box name with a separator character is refused at ingress:
                // the last-good cached name stays, and the refusal rides the
                // house-load banner below instead of poisoning every save.
                val admission = householdNameAdmission(full?.householdName)
                val fetchedName = (admission as? HouseholdNameAdmission.Accepted)?.name
                if (admission is HouseholdNameAdmission.Refused) {
                    householdNameRefusal = BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE
                    android.util.Log.w("TinyWeb", "household name from the family box cannot be saved on this phone; keeping the last saved name")
                }
                // P5: a neighborhood dataset makes this family a clan record.
                val clanKind = ClanSpaces.kindForDatasetKind(full?.datasetKind, family()?.kind ?: FamilyKind.HOME)
                if (clanKind == FamilyKind.CLAN && family()?.kind != FamilyKind.CLAN) {
                    updateFamily { it.copy(kind = FamilyKind.CLAN, householdName = fetchedName ?: it.householdName) }
                } else if (fetchedName != null && family()?.displayHouseholdName != fetchedName) {
                    updateFamily { it.copy(householdName = fetchedName) }
                }
                _state.update {
                    it.copy(
                        enabledApps = cfg, configWarning = cfg == null,
                        householdName = fetchedName ?: it.householdName,
                        datasetKind = full?.datasetKind ?: it.datasetKind,
                    )
                }
            },
            HouseStep("Bulletin", idempotent = true) {
                val effUsers = users ?: _state.value.members
                val effGroups = groups ?: _state.value.groups
                val b = bulletinGroup(effGroups, effUsers)
                bulletin = b
                _state.update { it.copy(groups = effGroups, bulletin = b) }
            },
            HouseStep("Badges", idempotent = true) {
                val effUsers = users ?: _state.value.members
                val b = bulletin ?: _state.value.bulletin
                val convs = _state.value.conversations
                val recent = c.recentMessages(id, id.memberHex(), 100)
                val computed = mutableMapOf<String, Int>()
                for (u in effUsers) {
                    if (u.pubkeyHex.equals(id.memberHex(), true)) continue
                    val partnerKey = u.pubkeyHex.lowercase()
                    val fromRoute = convs.firstOrNull { Hex.encode(it.partnerPubkey).equals(u.pubkeyHex, true) }
                    if (fromRoute != null) {
                        computed[partnerKey] = fromRoute.unreadCount
                    } else {
                        val since = fam.lastEntered[partnerKey] ?: fam.lastEntered["__init__"] ?: 0L
                        computed[partnerKey] = recent.count { it.sessionId.isEmpty() && it.header.timestamp > since && (it.header.senderPubkey.contentEquals(Hex.decode(u.pubkeyHex))) }
                    }
                }
                if (b != null) {
                    val since = fam.lastEntered[b.groupIdHex.lowercase()] ?: fam.lastEntered["__init__"] ?: 0L
                    computed[b.groupIdHex.lowercase()] = recent.count { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(b.groupIdHex, true) && it.header.timestamp > since && !it.header.senderPubkey.contentEquals(id.memberPubkey) }
                }
                _state.update { it.copy(badges = computed) }
            },
            // P5: chores and locations are house-only (box 404s them in a clan); clan roles
            // are still fetched so the announcement gate checks the CLAN roster.
            HouseStep("Chores", idempotent = true) { loadChoresThrowing(id) },
            HouseStep("Announcements", idempotent = true) { loadAnnouncementsInternal(id) },
            HouseStep("Locations", idempotent = true) { if (!isClan()) loadLocationsThrowing() },
            HouseStep("Missed-call notes", idempotent = true) { if (home == null) refreshMissedNotesThrowing(id) },
            // Games can post a finish for an open game, so it keeps the non-idempotent tag.
            HouseStep("Games", idempotent = false) { if (ClanSpaces.showsGames(isClan())) refreshGamesInternal() },
        )
        val failures = linkedMapOf<String, Throwable>()
        for (step in steps) {
            runHouseStep(step, failures)
            if (step.name == "Badges") {
                persist()
                startCallPolling()
            }
        }
        // Post-pass: one more single attempt for each idempotent step that
        // still failed, in the same relative order the steps ran.
        for (step in steps) {
            if (step.idempotent && failures.containsKey(step.name)) runHouseStepOnce(step, failures)
        }
        _state.update {
            val banner = RefreshRetry.bannerText(failures.entries.map { e -> e.key to e.value })
            it.copy(houseLoadBanner = listOfNotNull(banner, householdNameRefusal).joinToString(" ").takeIf { text -> text.isNotEmpty() })
        }

    }

    fun enterBedroom(member: NodeUser) {
        // You cannot open your own room (iOS AppModel.selectPerson
        // self-guard, commit 4ad93a0). Defense in depth: the tile is
        // already hidden, but other callers / stale state must not
        // open the own room either.
        if (isOwnBedroomMember(member.pubkeyHex, identity()?.memberHex())) return
        // A helper has no bedroom/room tab in this family (P4).
        if (iAmHelper()) return
        // No bedrooms in a clan (P5).
        if (isClan()) return
        // K33: entering the room no longer clears the unread badge.
        // The badge lives on the room's Message button and clears when
        // the chat itself is opened (openDirectChat marks entered),
        // matching the iPhone room.
        _state.update { it.copy(bedroomMember = member, screen = Screen.BEDROOM) }
        loadLocations()
    }

    fun openLivingRoom() { _state.update { it.copy(screen = Screen.LIVING_ROOM) }; loadHouse(); loadWatch(); loadTv(); startTvPolling(); refreshPhotoPosts() }

    // ---- Photo wall (types 184 + 165 + 176) ----

    private fun photoSeenPrefs() =
        app.getSharedPreferences(FamilyStateManifest.PHOTO_SEEN_PREFS, android.content.Context.MODE_PRIVATE)

    private fun photoSeenKey(familyId: String): String =
        if (neighborhoodUrl == null) FamilyStateManifest.photoSeenKey(familyId)
        else FamilyStateManifest.photoSeenKey(familyId, neighborhoodUrl)

    private fun photoSeenMarker(): String? {
        val fam = family() ?: return null
        return photoSeenPrefs().getString(photoSeenKey(fam.id), null)
    }

    fun recomputeUnseenPhotoCount() {
        val fam = family()
        if (fam == null) { _state.update { it.copy(unseenPhotoCount = 0) }; return }
        val count = PhotoWallSeen.unseenCount(_state.value.wallPosts, identity()?.memberHex(), photoSeenMarker())
        _state.update { it.copy(unseenPhotoCount = count) }
    }

    fun markPhotoWallSeen() {
        val fam = family() ?: return
        val newest = _state.value.wallPosts.firstOrNull() ?: return
        photoSeenPrefs().edit().putString(photoSeenKey(fam.id), PhotoWallSeen.markerString(newest)).apply()
        recomputeUnseenPhotoCount()
    }

    fun openPhotoWall() {
        _state.update { it.copy(screen = Screen.PHOTO_WALL) }
        scope.launch {
            try { refreshPhotoPostsInternal() } catch (e: Exception) { /* already surfaced in state */ }
            markPhotoWallSeen()
        }
    }

    fun openPhotoDetail(post: NodePhotoPost) {
        _state.update { it.copy(photoDetailBlobId = post.blobId.lowercase(), screen = Screen.PHOTO_DETAIL) }
        loadFeedComments(post.blobId)
    }

    fun backToPhotoWall() { _state.update { it.copy(screen = Screen.PHOTO_WALL) } }

    fun refreshPhotoPosts() {
        scope.launch {
            try { refreshPhotoPostsInternal() } catch (e: Exception) { /* surfaced in state */ }
        }
    }

    /** Loads the wall feed + strip. A failure keeps last-good posts and records photoWallError — never renders as "wall is empty". */
    private suspend fun refreshPhotoPostsInternal() {
        val id = identity() ?: return
        if (!id.enrolled) return
        try {
            val fetched = withContext(Dispatchers.IO) { client().photoPosts(id) }
            _state.update { it.copy(wallPosts = Photos.sortedPosts(fetched), photoWallError = null) }
            recomputeUnseenPhotoCount()
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo wall fetch failed; keeping last known wall: ${HumanError.detail(e)}", e)
            _state.update { it.copy(photoWallError = HumanError.forThrowable(e)) }
        }
        loadPhotoWallStripInternal(id)
    }

    /** Wall strip: live photo announcements via GET /content/recent?content_type=165, newest version per blob wins. */
    private suspend fun loadPhotoWallStripInternal(id: Identity) {
        try {
            val fetched = withContext(Dispatchers.IO) { client().contentRecent(id, id.memberHex(), win.tinyweb.wire.ContentTypes.BLOB_ANNOUNCEMENT, 100) }
            val records = fetched.filter { it.contentType == win.tinyweb.wire.ContentTypes.BLOB_ANNOUNCEMENT }
                .map { Photos.blobAnnouncementInEnvelope(it.envelope) }
            _state.update { it.copy(wallPhotos = Photos.wallPhotos(records)) }
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo wall strip fetch failed: ${HumanError.detail(e)}", e)
            if (_state.value.wallPosts.isEmpty()) _state.update { it.copy(photoWallError = HumanError.forThrowable(e)) }
        }
    }

    /** Image bytes for one wall photo, cached as a Bitmap; failures land in wallPhotoFailedIds so the view can retry, never spin forever. */
    fun fetchWallPhotoImage(blobIdHex: String) {
        val idHex = blobIdHex.trim().lowercase()
        if (idHex.isEmpty() || _state.value.photoImages.containsKey(idHex)) return
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { client().getBlob(id, idHex) }
                if (Hex.encode(Crypto.sha256(bytes)) != idHex) throw IllegalStateException("blob $idHex failed its content-hash check")
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IllegalStateException("blob $idHex could not be decoded as an image")
                _state.update { it.copy(photoImages = it.photoImages + (idHex to bmp), wallPhotoFailedIds = it.wallPhotoFailedIds - idHex) }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "wall photo fetch failed for blob ${idHex.take(8)}: ${HumanError.detail(e)}", e)
                _state.update { it.copy(wallPhotoFailedIds = it.wallPhotoFailedIds + idHex) }
            }
        }
    }

    fun wallPhotoFailed(blobIdHex: String): Boolean = _state.value.wallPhotoFailedIds.contains(blobIdHex.lowercase())

    fun feedCommentsFor(blobIdHex: String): List<NodePhotoComment> =
        _state.value.feedComments[blobIdHex.trim().lowercase()] ?: emptyList()

    fun loadFeedComments(blobIdHex: String) {
        val idHex = blobIdHex.trim().lowercase()
        val id = identity() ?: return
        if (!id.enrolled || idHex.isEmpty()) return
        _state.update { it.copy(feedCommentErrors = it.feedCommentErrors - idHex) }
        scope.launch {
            try {
                val fetched = withContext(Dispatchers.IO) { client().photoComments(id, idHex, 0L) }
                _state.update { it.copy(feedComments = it.feedComments + (idHex to fetched)) }
                mergeFeedCommentsFromRecent(id, idHex)
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "photo comments fetch failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(feedCommentErrors = it.feedCommentErrors + (idHex to HumanError.forThrowable(e))) }
            }
        }
    }

    /**
     * Type-176 freshness merge, mirroring iOS: comments for this
     * photo that ride `/content/recent` but that the dedicated read
     * might not have indexed yet are merged in. A failed merge
     * fetch keeps the dedicated list, never an error.
     */
    private suspend fun mergeFeedCommentsFromRecent(id: Identity, idHex: String) {
        try {
            val fetched = withContext(Dispatchers.IO) {
                client().contentRecent(id, id.deviceHex(), ContentTypes.PHOTO_COMMENT, 200)
            }
            var roster = _state.value.householdDevices
            if (roster.isEmpty()) {
                try {
                    val devices = withContext(Dispatchers.IO) { client().householdDevices(id) }
                    roster = devices.members
                    _state.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
                } catch (e: Exception) { /* attribution falls back to my own device only */ }
            }
            val existing = _state.value.feedComments[idHex] ?: emptyList()
            val merged = Photos.mergeCommentsFromRecent(existing, fetched, idHex, roster, id.memberHex(), id.deviceHex())
            _state.update { it.copy(feedComments = it.feedComments + (idHex to merged)) }
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo comment merge fetch failed: ${HumanError.detail(e)}", e)
        }
    }

    fun sendFeedComment(blobIdHex: String, text: String) {
        val trimmed = text.trim()
        val idHex = blobIdHex.trim().lowercase()
        if (trimmed.isEmpty() || idHex.isEmpty()) return
        val id = identity() ?: return
        _state.update { it.copy(feedCommentErrors = it.feedCommentErrors - idHex) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val env = Photos.buildPhotoCommentEnvelope(id, idHex, trimmed, System.currentTimeMillis() / 1000)
                    client().submitPhotoComment(id, env)
                }
                loadFeedComments(idHex)
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "photo comment post failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(feedCommentErrors = it.feedCommentErrors + (idHex to HumanError.forThrowable(e))) }
            }
        }
    }

    /**
     * Prepares a picked photo and posts it: JPEG bytes are
     * announced (165) then uploaded, THEN the signed 184 post
     * carries the caption. Every failure lands in
     * wallPhotoPostError in plain words — never silent.
     */
    fun postWallPhoto(imageData: ByteArray, caption: String) {
        if (_state.value.isPostingWallPhoto) return
        val id = identity()
        if (id == null || !id.enrolled) {
            _state.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${HumanError.NOT_A_MEMBER}") }
            return
        }
        _state.update { it.copy(wallPhotoPostError = null, isPostingWallPhoto = true) }
        val trimmedCaption = caption.trim()
        scope.launch {
            try {
                val blobIdHex = withContext(Dispatchers.IO) {
                    val jpeg = PhotoWallImagePrep.prepareJPEG(imageData)
                    val blobId = Hex.encode(Crypto.sha256(jpeg))
                    val announcement = Photos.buildBlobAnnouncementEnvelope(id, jpeg, kind = "photo", filename = "", now = System.currentTimeMillis() / 1000)
                    client().submitContent(id, announcement)
                    client().putBlob(id, blobId, jpeg)
                    blobId
                }
                try {
                    withContext(Dispatchers.IO) {
                        val env = Photos.buildPhotoPostEnvelope(id, blobIdHex, trimmedCaption, System.currentTimeMillis() / 1000)
                        client().submitPhotoPost(id, env)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("TinyWebPhotos", "photo post submit failed after upload: ${HumanError.detail(e)}", e)
                    _state.update { it.copy(wallPhotoPostError = "Your photo is on the wall, but it was posted without its caption — the caption couldn't be saved. ${HumanError.forThrowable(e)}") }
                }
                refreshPhotoPostsInternal()
            } catch (e: PhotoWallImagePrep.PrepException) {
                android.util.Log.e("TinyWebPhotos", "photo prep failed: ${e.message}", e)
                _state.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${e.message}") }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "photo post failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${HumanError.forThrowable(e)}") }
            } finally {
                _state.update { it.copy(isPostingWallPhoto = false) }
            }
        }
    }

    // ---- K5: Watch library, player ----

    fun loadWatch() {
        if (isClan()) return
        val id = identity() ?: return; if (!id.enrolled) return
        scope.launch {
            try {
                val c = client()
                val items = withContext(Dispatchers.IO) { c.watchItems(id) }
                val progress = withContext(Dispatchers.IO) { c.watchProgress(id) }
                _state.update {
                    it.copy(
                        watchItems = items,
                        watchProgress = progress.associateBy { p -> p.itemIdHex.lowercase() },
                        watchWarning = null,
                    )
                }
                // Runtimes may have just become known: re-arm standing-by auto-off.
                _state.value.tvState?.let { reconcileTvAutoOff(it) }
                // Fetch posters lazily into the in-memory cache.
                for (item in items) {
                    val posterHex = item.posterBlobHex.lowercase()
                    if (posterHex.isEmpty() || _state.value.posters.containsKey(posterHex)) continue
                    try {
                        val bytes = withContext(Dispatchers.IO) { c.getBlob(id, posterHex) }
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                        _state.update { it.copy(posters = it.posters + (posterHex to bmp)) }
                    } catch (e: Exception) { /* poster is decorative; the title tile covers it */ }
                }
            } catch (e: Exception) {
                // Library-load failures may warn (progress-save failures stay quiet).
                android.util.Log.e("TinyWebWatch", "watch: library load failed: ${HumanError.detail(e)}", e); _state.update { it.copy(watchWarning = HumanError.forThrowable(e)) }
            }
        }
    }

    /**
     * THE one progress-save path (type 167): every 15 s while playing,
     * on pause, and on stop/close. Mirrors iOS saveWatchProgress: sign
     * with the shared monotonic stamper, mirror the row locally at
     * once, and submit through POST /content/submit. A failure is
     * never silent: it is logged and shown on the shelf (watchWarning),
     * and the next periodic/pause/stop save retries with a newer stamp.
     */
    fun saveWatchProgress(item: win.tinyweb.wire.WatchItem, positionSeconds: Long, playerDurationSeconds: Long = 0L) {
        val id = identity() ?: return
        val position = positionSeconds.coerceAtLeast(0L)
        val watched = win.tinyweb.wire.WatchMath.isWatched(position, item.runtimeSeconds, playerDurationSeconds)
        val stamp = nextWatchStamp()
        _state.update { s ->
            val key = item.itemIdHex.lowercase()
            val prev = s.watchProgress[key]
            if (prev != null && stamp <= prev.updatedAt) s
            else s.copy(watchProgress = s.watchProgress + (key to win.tinyweb.wire.WatchProgressRow(key, id.memberHex(), position, watched, stamp)))
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    client().submitWatchProgress(id, win.tinyweb.wire.Watch.buildWatchProgressEnvelope(id, Hex.decode(item.itemIdHex), position, watched, stamp))
                }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebWatch", "watch: progress save failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(watchWarning = "Your watching progress could not be saved: ${HumanError.forThrowable(e)}") }
            }
        }
    }

    /** Save progress for the item now on the TV, when there is one. */
    private fun saveCurrentTvProgress(positionSeconds: Long) {
        val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        val item = _state.value.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) } ?: return
        saveWatchProgress(item, positionSeconds, item.runtimeSeconds)
    }

    /**
     * Delete one shelf item (DELETE /watch/items/:id): the box is
     * parent-only and wants the signed tombstone from the item's
     * adder, so a refusal (not a parent, not the adder, already gone)
     * is shown on the shelf in plain words, never swallowed.
     */
    fun deleteWatchItem(item: win.tinyweb.wire.WatchItem) {
        val id = identity() ?: return
        val stamp = maxOf(nextWatchStamp(), item.updatedAt + 1)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    client().deleteWatchItem(id, item.itemIdHex, win.tinyweb.wire.Watch.buildWatchItemTombstone(id, item, stamp))
                }
                _state.update { s ->
                    s.copy(
                        watchItems = s.watchItems.filterNot { it.itemIdHex.equals(item.itemIdHex, ignoreCase = true) },
                        watchProgress = s.watchProgress - item.itemIdHex.lowercase(),
                        watchWarning = null,
                    )
                }
                loadWatch()
            } catch (e: Exception) {
                android.util.Log.e("TinyWebWatch", "watch: item delete failed: ${HumanError.detail(e)}", e)
                val plain = when {
                    e is NodeHttpException && e.statusCode == 403 && e.responseBody.contains("parent", ignoreCase = true) ->
                        "Only a parent may delete a video from the shelf."
                    e is NodeHttpException && e.statusCode == 403 ->
                        "Only the person who added \"${item.title}\" can delete it, and only a parent may delete from the shelf."
                    e is NodeHttpException && e.statusCode == 404 ->
                        "\"${item.title}\" is already gone from the shelf."
                    else -> HumanError.forThrowable(e)
                }
                _state.update { it.copy(watchWarning = plain) }
            }
        }
    }

    fun clearWatchAdd() = _state.update { it.copy(watchAdd = WatchAddState()) }

    /**
     * Add a picked video to the shelf (types 165 then 166): MP4 with
     * H.264 video and AAC sound goes up as-is; anything else is
     * refused in plain words before anything is uploaded. The media
     * blob is announced (library, no wraps) and uploaded first,
     * because the box refuses an item whose media it does not hold;
     * a poster frame goes up the same way. The item is submitted
     * last, so the shelf never names bytes the box does not have.
     */
    fun addVideo(uri: android.net.Uri, title: String, kind: String, showTitle: String, season: Int, episode: Int) {
        val id = identity() ?: return
        val ctx = app
        _state.update { it.copy(watchAdd = WatchAddState(phase = "copying", percent = 0, message = "Looking at the video…")) }
        scope.launch {
            try {
                val picked = withContext(Dispatchers.IO) { WatchAdd.probe(ctx, uri) }
                val (decision, why) = win.tinyweb.wire.WatchFormats.decide(picked.probe)
                if (decision == win.tinyweb.wire.FormatDecision.REFUSE) {
                    _state.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = why)) }
                    return@launch
                }
                if (decision == win.tinyweb.wire.FormatDecision.CONVERT) {
                    _state.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "That video is not yet MP4 with H.264 video and AAC sound, so it cannot go on the shelf from this phone. Convert it to MP4 on a computer first, then add it here. Nothing was uploaded.")) }
                    return@launch
                }
                val cleanKind = if (kind == "episode") "episode" else "movie"
                if (cleanKind == "episode" && showTitle.isBlank()) {
                    _state.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "Give the show a name first, so this episode lands on the right shelf.")) }
                    return@launch
                }
                val workDir = java.io.File(ctx.cacheDir, "watch-add").apply { mkdirs() }
                val mediaFile = java.io.File(workDir, "picked.mp4")
                WatchAdd.copyToFile(ctx, uri, mediaFile) { sent, total ->
                    val pct = if (total > 0) (sent * 100 / total).toInt() else 0
                    _state.update { it.copy(watchAdd = WatchAddState(phase = "copying", percent = pct, message = "Copying the video… $pct%")) }
                }
                val posterJpeg = withContext(Dispatchers.IO) { WatchAdd.grabPosterJpeg(ctx, uri) }
                val c = client()
                val now = System.currentTimeMillis() / 1000
                val mediaBytes = withContext(Dispatchers.IO) { mediaFile.readBytes() }
                val mediaBlobId = win.tinyweb.wire.Crypto.sha256(mediaBytes)
                val mediaHex = Hex.encode(mediaBlobId)
                withContext(Dispatchers.IO) {
                    c.submitContent(id, win.tinyweb.wire.Watch.buildLibraryBlobEnvelope(id, mediaBlobId, mediaBytes.size.toLong(), "video", mediaFile.name, now, now))
                }
                _state.update { it.copy(watchAdd = WatchAddState(phase = "uploading", percent = 0, message = "Uploading… 0%")) }
                withContext(Dispatchers.IO) {
                    c.putBlob(id, mediaHex, mediaBytes) { sent, total ->
                        val pct = if (total > 0) (sent * 100 / total).toInt() else 100
                        _state.update { s -> s.copy(watchAdd = WatchAddState(phase = "uploading", percent = pct, message = "Uploading… $pct%")) }
                    }
                }
                var posterBlobId = ByteArray(0)
                if (posterJpeg != null) {
                    posterBlobId = win.tinyweb.wire.Crypto.sha256(posterJpeg)
                    val posterHex = Hex.encode(posterBlobId)
                    withContext(Dispatchers.IO) {
                        c.submitContent(id, win.tinyweb.wire.Watch.buildLibraryBlobEnvelope(id, posterBlobId, posterJpeg.size.toLong(), "photo", "poster.jpg", now, now))
                        c.putBlob(id, posterHex, posterJpeg)
                    }
                }
                val cleanTitle = title.trim().ifEmpty { picked.displayName.substringBeforeLast('.').ifEmpty { "Untitled video" } }
                val item = win.tinyweb.wire.WatchLibraryItem(
                    itemId = win.tinyweb.wire.Crypto.randomBytes(16),
                    title = cleanTitle,
                    kind = cleanKind,
                    showTitle = if (cleanKind == "episode") showTitle.trim() else "",
                    season = if (cleanKind == "episode") season else 0,
                    episode = if (cleanKind == "episode") episode else 0,
                    runtimeSeconds = picked.runtimeSeconds,
                    mediaBlobId = mediaBlobId,
                    posterBlobId = posterBlobId,
                    format = win.tinyweb.wire.WatchFormats.TARGET_FORMAT,
                    createdAt = now, updatedAt = maxOf(now, nextWatchStamp()),
                )
                withContext(Dispatchers.IO) { c.submitWatchItem(id, win.tinyweb.wire.Watch.buildWatchItemEnvelope(id, item)) }
                try { mediaFile.delete() } catch (e: Exception) { }
                _state.update { it.copy(watchAdd = WatchAddState(phase = "done", percent = 100, message = "\"$cleanTitle\" is on the shelf.")) }
                loadWatch()
            } catch (e: Exception) {
                android.util.Log.e("TinyWebWatch", "watch: item add failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(watchAdd = WatchAddState(phase = "failed", message = "That video could not be added: ${HumanError.forThrowable(e)} Nothing was put on the shelf.")) }
            }
        }
    }

    // ---- K6: Watch Together (the living-room TV) ----

    /**
     * THE shared monotonic stamper for every watch publish: TV state,
     * couch seats, couch chat and solo progress all draw strictly
     * increasing stamps from the per-family persisted counter, so a
     * stale or same-clock publish is never produced locally.
     */
    fun nextWatchStamp(): Long {
        val fam = family() ?: return System.currentTimeMillis() / 1000
        val stamper = win.tinyweb.wire.MonotonicStamper(fam.watchStamp)
        val stamp = stamper.next(System.currentTimeMillis() / 1000)
        updateFamily { it.copy(watchStamp = stamp) }
        return stamp
    }

    private var tvPollJob: kotlinx.coroutines.Job? = null
    private var tvAutoOffJob: kotlinx.coroutines.Job? = null
    private var tvAutoOffKey: String? = null
    private var lastSeatHeartbeatAt: Long = 0L

    fun startTvPolling() {
        if (_state.value.storeFatalMessage != null) return
        if (!isOnScreen) return
        if (tvPollJob?.isActive == true) return
        tvPollJob = scope.launch {
            while (true) {
                try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                kotlinx.coroutines.delay(3000)
            }
        }
    }

    fun stopTvPolling() { tvPollJob?.cancel(); tvPollJob = null }

    fun loadTv() { if (isClan()) return; scope.launch { try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { android.util.Log.e("TinyWebTV", "tv: load failed: ${HumanError.detail(e)}", e); _state.update { it.copy(tvRefusal = HumanError.forThrowable(e)) } } } }

    private suspend fun loadTvInternal() {
        val id = identity() ?: return; if (!id.enrolled) return
        val c = client()
        val tv = c.watchTv(id)
        val seats = if (tv.isOn) try { c.watchCouch(id) } catch (e: Exception) { emptyList() } else emptyList()
        val chat = if (tv.isOn && tv.sessionIdHex.isNotEmpty()) try { c.watchChat(id, tv.sessionIdHex, 0L) } catch (e: Exception) { emptyList() } else emptyList()
        val wasOn = _state.value.tvState?.isOn == true
        _state.update {
            it.copy(
                tvState = tv, couchSeats = seats, couchChat = chat,
                tvSeated = if (tv.isOn) seats.any { s -> s.memberHex.equals(id.memberHex(), ignoreCase = true) } else false,
            )
        }
        reconcileTvAutoOff(tv)
        if (!tv.isOn && wasOn) _state.update { it.copy(tvPlayerItem = null, tvPlayerUrl = null) }
        // While the TV player is open, an item change means a new stream.
        if (_state.value.screen == Screen.TV_PLAYER && tv.isOn) {
            val current = _state.value.tvPlayerItem
            if (current == null || !current.itemIdHex.equals(tv.itemIdHex, ignoreCase = true)) {
                val item = _state.value.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) }
                if (item != null) {
                    try {
                        val (token, _) = c.streamToken(id, item.mediaBlobHex)
                        _state.update { it.copy(tvPlayerItem = item, tvPlayerUrl = c.blobStreamUrl(item.mediaBlobHex, token)) }
                    } catch (e: Exception) { /* next poll retries */ }
                }
            }
        }
        // Seat heartbeat (~30 s) while seated and the TV view/player is open.
        val nowSec = System.currentTimeMillis() / 1000
        if (tv.isOn && _state.value.tvSeated && nowSec - lastSeatHeartbeatAt >= 30) {
            lastSeatHeartbeatAt = nowSec
            try { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), true) } catch (e: Exception) { }
        }
    }

    private fun cancelTvAutoOff() {
        tvAutoOffJob?.cancel(); tvAutoOffJob = null; tvAutoOffKey = null
    }

    /**
     * Standing-by auto-off, re-evaluated on every TV state load. When
     * the playing TV's live position has reached the item's runtime,
     * the remote holder's app turns the TV off at endTime + 60 s (right
     * away when first observed after that deadline). The cancellable
     * timer is keyed to (session + updated_at + item), so any new state
     * whose live position is back under the runtime — seek back,
     * replay, item change, manual off — cancels or re-arms it.
     * Followers never publish; they derive standing by for display.
     * The timer outlives leaving the Living Room screen; only a family
     * switch or reset cancels it outside a TV state change.
     */
    private fun reconcileTvAutoOff(tv: win.tinyweb.wire.TvStateRow) {
        // Only the family being watched turns its own TV off.
        if (!isOnScreen) return
        if (!tv.isOn) { cancelTvAutoOff(); return }
        val id = identity()
        if (id == null) { cancelTvAutoOff(); return }
        val runtime = _state.value.watchItems.firstOrNull {
            it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true)
        }?.runtimeSeconds ?: 0L
        val nowSec = System.currentTimeMillis() / 1000
        if (!win.tinyweb.wire.TvMath.isStandingBy(tv, runtime, nowSec)) { cancelTvAutoOff(); return }
        if (!win.tinyweb.wire.TvMath.isRemoteHolder(tv, id.memberHex(), id.deviceHex())) { cancelTvAutoOff(); return }
        val deadline = win.tinyweb.wire.TvMath.autoOffDeadlineSeconds(tv, runtime)
        if (deadline == null) { cancelTvAutoOff(); return }
        val key = "${tv.sessionIdHex}:${tv.updatedAt}:${tv.itemIdHex}"
        if (tvAutoOffJob?.isActive == true && tvAutoOffKey == key) return // already counting to this deadline
        cancelTvAutoOff()
        tvAutoOffKey = key
        tvAutoOffJob = scope.launch {
            val waitMs = (deadline - System.currentTimeMillis() / 1000).coerceAtLeast(0L) * 1000
            if (waitMs > 0) kotlinx.coroutines.delay(waitMs)
            // Deadline reached (or already past on first observation):
            // publish only if the same state is still standing by.
            val cur = _state.value.tvState ?: return@launch
            if ("${cur.sessionIdHex}:${cur.updatedAt}:${cur.itemIdHex}" != key) return@launch
            val actor = identity() ?: return@launch
            val curRuntime = _state.value.watchItems.firstOrNull {
                it.itemIdHex.equals(cur.itemIdHex, ignoreCase = true)
            }?.runtimeSeconds ?: 0L
            if (!win.tinyweb.wire.TvMath.isStandingBy(cur, curRuntime, System.currentTimeMillis() / 1000)) return@launch
            if (!win.tinyweb.wire.TvMath.isRemoteHolder(cur, actor.memberHex(), actor.deviceHex())) return@launch
            try { turnOffTvInternal() } catch (e: Exception) {
                android.util.Log.e("TinyWebTV", "tv: auto-off failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(tvRefusal = HumanError.forThrowable(e)) }
            }
        }
    }

    /** Publish through submitContentRaw so a 403 refusal is surfaced in plain words, never silently dropped. */
    private suspend fun publishTvEnvelope(id: Identity, envelope: win.tinyweb.wire.Envelope): Boolean {
        val (code, body) = client().submitContentRaw(id, envelope)
        if (code == 202 || code == 200) { _state.update { it.copy(tvRefusal = null) }; return true }
        android.util.Log.w("TinyWebTV", "tv: publish refused: ${HumanError.detail(code, body)}")
        _state.update { it.copy(tvRefusal = plainTvRefusal(code, body)) }
        return false
    }

    /**
     * Every couch/TV tap publish runs through here: a failure in the
     * publish (bad session hex, stamper/persist, signing, transport)
     * is logged and shown in plain words on the TV card, never left
     * to escape the coroutine and kill the app, and never swallowed.
     */
    private fun launchTvAction(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (e: Exception) {
                android.util.Log.e("TinyWebTV", "tv: action failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(tvRefusal = HumanError.forThrowable(e)) }
            }
        }
    }

    private fun plainTvRefusal(code: Int, body: String): String {
        val reason = HumanError.safeServerReason(body) ?: ""
        return when {
            reason.contains("remote holder", ignoreCase = true) ->
                "Only the person holding the remote (or a parent) can control the TV right now. Ask for the remote below."
            reason.contains("stale", ignoreCase = true) ->
                "That change arrived too late — the TV has already moved on. We have refreshed what is on; try again."
            reason.contains("not enrolled", ignoreCase = true) || reason.contains("not registered", ignoreCase = true) ->
                "That person's phone is not part of this family box, so the remote cannot go to them."
            else -> HumanError.forHttp(code, body)
        }
    }

    /** One-shot player notice (mirrors iOS tvNotice); the player clears it after showing it. */
    fun showTvNotice(text: String) { _state.update { it.copy(tvNotice = text) } }

    fun clearTvNotice() { _state.update { it.copy(tvNotice = null) } }

    /**
     * Where the TV should start [item] for the acting member: their
     * saved resume position when a valid one exists, via the Watch
     * data layer's helper over the loaded progress rows — no second
     * resume rule (see WatchMath.resumePositionSeconds).
     */
    fun tvStartPositionSeconds(item: win.tinyweb.wire.WatchItem): Long =
        win.tinyweb.wire.WatchMath.resumePositionSeconds(
            _state.value.watchProgress[item.itemIdHex.lowercase()], item.runtimeSeconds,
        )

    fun turnOnTv(item: win.tinyweb.wire.WatchItem) {
        val id = identity() ?: return
        launchTvAction {
            val stamp = nextWatchStamp()
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(item.itemIdHex), status = "playing", positionSeconds = tvStartPositionSeconds(item), stampedAt = stamp,
                sessionId = win.tinyweb.wire.Crypto.randomBytes(16), updatedAt = stamp,
                playbackRate = 0.0,
            )
            val ok = withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            if (ok) { sitOnCouch(); openTvPlayer() }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder (or parent) play/pause toggle at the player's current position. Pausing also saves progress (167). */
    fun tvPlayPause(currentPositionSeconds: Long) {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        if (tv.status == "playing") saveCurrentTvProgress(currentPositionSeconds)
        launchTvAction {
            val stamp = nextWatchStamp()
            val nowSec = System.currentTimeMillis() / 1000
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSec)
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex),
                status = if (tv.status == "playing") "paused" else "playing",
                positionSeconds = if (tv.status == "playing") currentPositionSeconds else live,
                stampedAt = stamp, remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp,
                playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder (or parent) seek to an absolute live position. */
    fun tvSeekTo(positionSeconds: Long) {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        launchTvAction {
            val stamp = nextWatchStamp()
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status,
                positionSeconds = positionSeconds.coerceAtLeast(0L), stampedAt = stamp,
                remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp,
                playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Holder-only: set shared playback speed (TvState field 12). */
    fun tvSetPlaybackRate(rate: Double) {
        val id = identity() ?: return
        val tv = _state.value.tvState ?: return
        if (!tv.isOn) return
        val effective = win.tinyweb.wire.TvMath.playbackRateEffective(rate)
        if (effective == win.tinyweb.wire.TvMath.playbackRateEffective(tv.playbackRate)) return
        if (!win.tinyweb.wire.TvMath.isValidPlaybackRate(rate)) return
        launchTvAction {
            val stamp = nextWatchStamp()
            val nowSec = System.currentTimeMillis() / 1000
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSec)
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status, positionSeconds = live, stampedAt = stamp,
                remoteMemberPubkey = Hex.decode(tv.remoteMemberHex), remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp, playbackRate = effective,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun turnOffTv() { launchTvAction { turnOffTvInternal() } }

    /**
     * The one TV-off publish (manual and standing-by auto-off share it):
     * leave the couch, then publish "off" keeping the current remote
     * keys, stamped from the shared monotonic watch stamper. A server
     * refusal is surfaced in plain words by publishTvEnvelope.
     */
    private suspend fun turnOffTvInternal() {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        // Stopping saves progress (167) at the live position before the TV goes off.
        saveCurrentTvProgress(win.tinyweb.wire.TvMath.livePositionSeconds(tv, System.currentTimeMillis() / 1000))
        // Leave the couch first so the seat does not linger into the next session.
        try { withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), false) } } catch (e: Exception) { }
        val stamp = nextWatchStamp()
        val state = win.tinyweb.wire.TvState(
            status = "off", positionSeconds = 0, stampedAt = stamp,
            remoteMemberPubkey = Hex.decode(tv.remoteMemberHex.ifEmpty { id.memberHex() }),
            remoteDevicePubkey = Hex.decode(tv.remoteDeviceHex.ifEmpty { id.deviceHex() }),
            sessionId = ByteArray(0), updatedAt = stamp,
        )
        val ok = withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
        if (ok) _state.update { it.copy(tvSeated = false, couchSeats = emptyList(), couchChat = emptyList(), tvPlayerItem = null, tvPlayerUrl = null, screen = if (it.screen == Screen.TV_PLAYER) Screen.LIVING_ROOM else it.screen) }
        try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
    }

    /** Pass the remote to another member (holder/parent only on the server); their device is resolved via the bulletin group. */
    fun passRemoteTo(member: NodeUser) {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        launchTvAction {
            val stamp = nextWatchStamp()
            val nowSec = System.currentTimeMillis() / 1000
            val live = win.tinyweb.wire.TvMath.livePositionSeconds(tv, nowSec)
            val deviceHex = withContext(Dispatchers.IO) {
                val bulletin = _state.value.bulletin ?: return@withContext null
                try { client().groupShareRecipients(id, bulletin.groupIdHex).devices.firstOrNull { it.first.equals(member.pubkeyHex, ignoreCase = true) }?.second } catch (e: Exception) { null }
            }
            if (deviceHex == null) {
                _state.update { it.copy(tvRefusal = "We could not find ${member.username}'s phone in this family, so the remote cannot go to them yet.") }
                return@launchTvAction
            }
            val state = win.tinyweb.wire.TvState(
                itemId = Hex.decode(tv.itemIdHex), status = tv.status, positionSeconds = live, stampedAt = stamp,
                remoteMemberPubkey = Hex.decode(member.pubkeyHex), remoteDevicePubkey = Hex.decode(deviceHex),
                sessionId = Hex.decode(tv.sessionIdHex), updatedAt = stamp, playbackRate = tv.playbackRate,
            )
            withContext(Dispatchers.IO) { publishTvEnvelope(id, win.tinyweb.wire.Tv.buildTvStateEnvelope(id, state)) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    private suspend fun publishSeatInternal(id: Identity, sessionId: ByteArray, seated: Boolean): Boolean {
        if (sessionId.size != 16) return false
        val stamp = nextWatchStamp()
        return publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchSeatEnvelope(id, sessionId, seated, stamp))
    }

    fun sitOnCouch() {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        lastSeatHeartbeatAt = System.currentTimeMillis() / 1000
        launchTvAction {
            val ok = withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), true) }
            if (ok) _state.update { it.copy(tvSeated = true) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun leaveCouch() {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        launchTvAction {
            val ok = withContext(Dispatchers.IO) { publishSeatInternal(id, Hex.decode(tv.sessionIdHex), false) }
            if (ok) _state.update { it.copy(tvSeated = false) }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun sendCouchChat(text: String) {
        val trimmed = text.trim(); if (trimmed.isEmpty()) return
        if (trimmed.length > win.tinyweb.wire.Tv.MAX_CHAT_CHARS) {
            _state.update { it.copy(tvRefusal = "Couch chat lines are at most ${win.tinyweb.wire.Tv.MAX_CHAT_CHARS} characters — that one is ${trimmed.length}.") }
            return
        }
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        launchTvAction {
            val stamp = nextWatchStamp()
            withContext(Dispatchers.IO) {
                publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchChatEnvelope(id, Hex.decode(tv.sessionIdHex), win.tinyweb.wire.Crypto.randomBytes(16), win.tinyweb.wire.Tv.KIND_TEXT, trimmed, stamp))
            }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    /** Ask-for-remote is a couch chat line of kind remote_request. */
    fun askForRemote() {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        launchTvAction {
            val stamp = nextWatchStamp()
            withContext(Dispatchers.IO) {
                publishTvEnvelope(id, win.tinyweb.wire.Tv.buildCouchChatEnvelope(id, Hex.decode(tv.sessionIdHex), win.tinyweb.wire.Crypto.randomBytes(16), win.tinyweb.wire.Tv.KIND_REMOTE_REQUEST, "Can I have the remote?", stamp))
            }
            try { withContext(Dispatchers.IO) { loadTvInternal() } } catch (e: Exception) { }
        }
    }

    fun openTvPlayer() {
        val id = identity() ?: return; val tv = _state.value.tvState ?: return; if (!tv.isOn) return
        val item = _state.value.watchItems.firstOrNull { it.itemIdHex.equals(tv.itemIdHex, ignoreCase = true) }
        if (item == null) { _state.update { it.copy(tvRefusal = "That video is no longer on the shelf, so it cannot be joined here.") }; return }
        _state.update { it.copy(screen = Screen.TV_PLAYER, tvPlayerItem = item, tvPlayerUrl = null) }
        startTvPolling()
        scope.launch {
            try {
                val (token, _) = withContext(Dispatchers.IO) { client().streamToken(id, item.mediaBlobHex) }
                _state.update { it.copy(tvPlayerUrl = client().blobStreamUrl(item.mediaBlobHex, token)) }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebTV", "tv: join failed: ${HumanError.detail(e)}", e); _state.update { it.copy(tvRefusal = HumanError.forThrowable(e), screen = Screen.LIVING_ROOM, tvPlayerItem = null) }
            }
        }
    }

    fun closeTvPlayer() {
        _state.update { it.copy(screen = Screen.LIVING_ROOM, tvPlayerItem = null, tvPlayerUrl = null) }
    }

    // ---- K7: voice/video calls (app-open only; no push/lock-screen ringing) ----

    private var callMachine: CallStateMachine? = null
    private var callEngine: WebRtcCallEngine? = null
    private var callPollJob: kotlinx.coroutines.Job? = null
    /** The call [ActiveCallRegistry] names on this family's behalf. */
    private var presentedCallIdHex: String? = null
    /** In a 1:1 or a group call; the voice lobby is not one. */
    val isInAnyCall: Boolean get() = _state.value.let { it.call.phase != CallPhase.IDLE || it.inGroupCall }
    private var callSince: Long = 0L
    private var pendingCandidates: MutableList<String> = mutableListOf()
    private val turnCaches = FamilyStateManifest.TurnCaches()
    private var callStatsTracker: CallStatsTracker? = null
    private var callStatsJob: kotlinx.coroutines.Job? = null
    private var callStatsPosted: Boolean = false
    private var lastCallEndedReason: String = "ended"

    private fun ensureCallMachine(): CallStateMachine? {
        callMachine?.let { return it }
        val id = identity() ?: return null
        var outgoingRingingCall: Pair<String, String>? = null
        val machine = CallStateMachine(id.memberPubkey, id.devicePubkey, object : CallStateMachine.Listener {
            override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
                val actor = identity() ?: return
                val now = System.currentTimeMillis() / 1000
                // On the phone's own time: hanging up must still reach the
                // other side when this family is leaving the phone.
                phone.scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            client().submitContent(actor, Calls.buildCallSignalEnvelope(actor, CallSignal(
                                callId = callId, kind = kind,
                                toMemberPubkey = toMember, toDevicePubkey = toDevice,
                                mediaFingerprint = mediaFingerprint, payload = payload, createdAt = now,
                            )))
                        }
                    } catch (e: Exception) {
                        android.util.Log.w(CALL_LOG_TAG, "signal $kind failed: ${e.message}")
                        if (kind == Calls.KIND_INVITE) _state.update { it.copy(callError = HumanError.forThrowable(e)) }
                    }
                }
            }
            override fun onIncomingCall(snapshot: CallSnapshot) { /* snapshot already published below */ }
            override fun onRemoteAnswer(sdp: String) {
                try { callEngine?.setRemoteAnswer(sdp) } catch (e: Exception) {
                    // Terminal SDP failure (synchronous throw before the
                    // engine's async observer): same single owner surface as
                    // engine onMediaFailure — failOneToOneCall below.
                    android.util.Log.e(CALL_LOG_TAG, "call: applying remote answer failed: ${e.message}", e)
                    failOneToOneCall("Could not apply the other phone's call setup. Try again.")
                    return
                }
                flushPendingCandidates()
            }
            override fun onRemoteCandidate(payloadJson: String) {
                val engine = callEngine
                if (engine == null) synchronized(pendingCandidates) { pendingCandidates.add(payloadJson) }
                // Non-terminal: a single candidate failure is logged by the
                // engine (its owner); this guard only catches a throw
                // escaping the engine. Terminal ICE failure ends/restarts
                // via onMediaFailed, never from one candidate.
                else try { engine.addRemoteCandidate(payloadJson) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: adding remote ICE candidate failed: ${e.message}", e) }
            }
            override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {
                markMissedCall(peerMemberHex, isVideo)
            }
            override fun onCallEnded(reason: String) {
                lastCallEndedReason = reason
                finishCallStats(reason)
                closeCallEngine()
                // An outgoing call that never connected offers a
                // voice note for their room (mirrors the iPhone).
                val ringing = outgoingRingingCall; outgoingRingingCall = null
                if (ringing != null && (reason == "no-answer" || reason == "declined" || reason == "remote-ended")) {
                    _state.update { it.copy(voiceNoteOffer = VoiceNoteOffer(ringing.first, ringing.second)) }
                }
            }
            override fun onRequestRestart() {
                // Hang-up is independent: an idle/closed call never restarts.
                val m = callMachine ?: return
                if (m.snapshot.phase == CallPhase.IDLE) return
                android.util.Log.i(CALL_LOG_TAG, "reconnecting: requesting ICE restart offer attempt=${m.snapshot.restartAttempts}")
                // Non-terminal per attempt: the call machine owns bounded
                // restart retries (MAX_RESTART_ATTEMPTS, then it ends the
                // call as connection-lost). Failing the call here would
                // break that owner; the failed attempt is logged instead.
                try { callEngine?.createRestartOffer() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "reconnecting: create restart offer failed: ${e.message}", e) }
            }
            override fun onRemoteRestart(sdp: String) {
                android.util.Log.i(CALL_LOG_TAG, "reconnecting: remote restart offer received, applying and answering")
                // Non-terminal per attempt for a synchronous throw here:
                // async SDP failures inside the engine surface via
                // onMediaFailure/failOneToOneCall, and the machine's
                // reconnect grace bounds retries before ending the call.
                try { callEngine?.setRemoteOfferAndAnswer(sdp) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "reconnecting: applying restart offer failed: ${e.message}", e) }
            }
            override fun onSnapshot(snapshot: CallSnapshot) {
                _state.update { it.copy(call = snapshot) }
                if (snapshot.phase != CallPhase.IDLE && snapshot.callIdHex.isNotEmpty()) ensureCallStatsTracker(snapshot)
                if (snapshot.phase == CallPhase.OUTGOING) outgoingRingingCall = snapshot.callIdHex to snapshot.peerMemberHex
                if (snapshot.phase == CallPhase.IN_CALL) { outgoingRingingCall = null; startCallStatsPolling() }
                if (snapshot.phase == CallPhase.IDLE) {
                    stopCallStatsPolling()
                    // Stats are posted from onCallEnded, which fires right
                    // after this snapshot with the real ended_reason (the
                    // machine publishes IDLE before calling it). Missed /
                    // declined ringing calls have no onCallEnded and post
                    // nothing; their tracker is replaced by the next call.
                    _state.update { it.copy(callQualityLabel = "", callPath = "") }
                }
                // K24 no-double-ring + notification dismissal: whichever
                // path (foreground polling or push) presented the call,
                // the registry names it once, and the wake notification
                // goes away as soon as the call is answered or ends.
                // Only this family's own call: another family may be ringing.
                if (snapshot.phase == CallPhase.IDLE) {
                    presentedCallIdHex?.let { CallWakeNotifier.cancel(app, it); ActiveCallRegistry.clear(it) }
                    presentedCallIdHex = null
                } else {
                    presentedCallIdHex = snapshot.callIdHex
                    ActiveCallRegistry.markActive(snapshot.callIdHex)
                    if (snapshot.phase != CallPhase.INCOMING) CallWakeNotifier.cancel(app, snapshot.callIdHex)
                }
                phone.callChanged(this@AppViewModel)
                if (snapshot.phase == CallPhase.IDLE) closeCallEngine()
            }
        }, logger = { msg -> android.util.Log.i(CALL_LOG_TAG, msg) })
        callMachine = machine
        return machine
    }

    /** Relay servers for one call setup: cache, then box; failure or empty → no ICE servers (host only). */
    private suspend fun fetchRelayServers(): List<TurnIceServer> {
        val id = identity() ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        return when (val result = withContext(Dispatchers.IO) {
            TurnCredentialsFetch.resolve(turnCaches.cacheFor(id.memberHex()), now) { client().turnCredentials(id) }
        }) {
            is TurnCredentialsFetch.Result.Relay -> {
                val servers = result.credentials.allIceServers()
                android.util.Log.i(CALL_LOG_TAG, "relay: ICE servers included count=${servers.size} (turn=${result.credentials.iceServers.size} stun=${if (result.credentials.stunUrl.isNullOrBlank()) 0 else 1})")
                servers
            }
            is TurnCredentialsFetch.Result.HostOnly -> {
                android.util.Log.i(CALL_LOG_TAG, "relay: relay servers included count=0 (host candidates only, reason=${result.reason})")
                emptyList()
            }
        }
    }

    private fun ensureCallStatsTracker(snapshot: CallSnapshot) {
        val existing = callStatsTracker
        if (existing != null && existing.callIdHex.equals(snapshot.callIdHex, ignoreCase = true)) return
        val role = when (snapshot.phase) {
            CallPhase.OUTGOING -> "caller"
            CallPhase.INCOMING -> "callee"
            else -> if (callMachine?.isOriginalCaller == true) "caller" else "callee"
        }
        callStatsTracker = CallStatsTracker(snapshot.callIdHex, role, System.currentTimeMillis() / 1000)
        callStatsPosted = false
        lastCallEndedReason = "ended"
    }

    private fun startCallStatsPolling() {
        if (callStatsJob?.isActive == true) return
        callStatsJob = scope.launch {
            while (true) {
                val engine = callEngine
                val machine = callMachine
                if (engine == null || machine == null || machine.snapshot.phase == CallPhase.IDLE) break
                try {
                    engine.requestStats { sample ->
                        callStatsTracker?.addSample(sample)
                        _state.update { it.copy(callQualityLabel = sample.label.text, callPath = sample.path) }
                    }
                } catch (e: Exception) {
                    android.util.Log.e(CALL_LOG_TAG, "stats: sampling failed: ${e.message}", e)
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    private fun stopCallStatsPolling() {
        callStatsJob?.cancel()
        callStatsJob = null
    }

    /** Best-effort end-of-call stats post; failure never affects the call or hang-up. */
    private fun finishCallStats(reason: String) {
        val tracker = callStatsTracker ?: return
        if (callStatsPosted) return
        callStatsPosted = true
        stopCallStatsPolling()
        val id = identity()
        val summary = tracker.summary(reason, System.currentTimeMillis() / 1000, id?.deviceHex() ?: "")
        callStatsTracker = null
        android.util.Log.i(CALL_LOG_TAG, summary.logLine())
        if (id == null) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client().postCallStats(id, summary) }
            } catch (e: Exception) {
                android.util.Log.w(CALL_LOG_TAG, "stats: posting call stats failed (best-effort): ${e.message}")
            }
        }
    }

    /**
     * The one 1:1 terminal-failure surface: the session owner (call machine)
     * ends the call and the UI renders [UiState.callError]. Every terminal
     * ICE/SDP failure — engine async `onMediaFailure` or a synchronous throw
     * applying remote SDP — routes here; no call site invents its own error
     * state or string beyond the message the engine already chose.
     */
    private fun failOneToOneCall(message: String) {
        _state.update { it.copy(callError = message) }
        callMachine?.endCall()
    }

    private fun flushPendingCandidates() {
        val engine = callEngine ?: return
        val queued = synchronized(pendingCandidates) { pendingCandidates.toList().also { pendingCandidates.clear() } }
        // Non-terminal per candidate (see onRemoteCandidate): the engine
        // logs candidate failures at the peer-connection owner.
        queued.forEach { try { engine.addRemoteCandidate(it) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: adding queued remote ICE candidate failed: ${e.message}", e) } }
    }

    private fun closeCallEngine() {
        stopCallStatsPolling()
        val engine = callEngine
        callEngine = null
        if (engine != null) {
            // Teardown must never block hang-up; the engine logs each
            // per-step close failure itself. This guard only catches a
            // throw escaping close() wholesale.
            try { engine.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: closing call engine failed: ${e.message}", e) }
        }
        _state.update { it.copy(callMuted = false, callCameraOn = true, callSpeakerOn = false) }
    }

    /** Bind the overlay's renderers to the live engine (called by the call UI). */
    fun bindCallLocalRenderer(local: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal: a failed attach leaves audio-only video; the UI
        // rebinds when either side appears, and the engine logs sink
        // removal failures at its owner.
        try { callEngine?.setLocalRenderer(local) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: binding local renderer failed: ${e.message}", e) }
    }

    fun bindCallRemoteRenderer(remote: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal, same ownership as bindCallLocalRenderer above.
        try { callEngine?.setRemoteRenderer(remote) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "call: binding remote renderer failed: ${e.message}", e) }
    }

    fun callEngineEglContext(): org.webrtc.EglBase.Context? = callEngine?.eglContext

    private fun newCallEngine(onLocal: (sdp: String, isOffer: Boolean) -> Unit): WebRtcCallEngine {
        closeCallEngine()
        val engine = WebRtcCallEngine(app, object : WebRtcCallEngine.Listener {
            override fun onLocalDescription(sdp: String, isOffer: Boolean) = onLocal(sdp, isOffer)
            override fun onLocalCandidate(payloadJson: String) { callMachine?.onLocalCandidate(payloadJson) }
            override fun onMediaConnected() { callMachine?.onMediaConnected(System.currentTimeMillis() / 1000) }
            override fun onMediaDisconnected() {
                // DISCONNECTED shows Reconnecting; the call is not ended.
                callMachine?.onMediaDisconnected(System.currentTimeMillis() / 1000)
            }
            override fun onMediaFailed() {
                callMachine?.onMediaFailed(System.currentTimeMillis() / 1000)
            }
            override fun onMediaFailure(message: String) {
                failOneToOneCall(message)
            }
        })
        callEngine = engine
        return engine
    }

    /**
     * Start a voice/video call to [member]. Their phone is resolved
     * through the bulletin group's share recipients (same lookup as
     * passing the TV remote). Permissions are requested by the UI
     * before this is called.
     */
    fun startCall(member: NodeUser, video: Boolean) {
        if (!canCall) return
        val id = identity() ?: return
        val machine = ensureCallMachine() ?: return
        if (machine.snapshot.phase != CallPhase.IDLE) { _state.update { it.copy(callError = "You are already in a call.") }; return }
        _state.update { it.copy(callError = null) }
        dismissMissed(member.pubkeyHex)
        scope.launch {
            try {
                val deviceHex = withContext(Dispatchers.IO) {
                    val bulletin = _state.value.bulletin ?: client().groups(id).firstOrNull { g ->
                        g.membersHex.map { h -> h.lowercase() }.sorted() == _state.value.members.map { u -> u.pubkeyHex.lowercase() }.sorted()
                    }
                    val group = bulletin ?: _state.value.bulletin ?: return@withContext null
                    client().groupShareRecipients(id, group.groupIdHex).devices
                        .firstOrNull { it.first.equals(member.pubkeyHex, ignoreCase = true) }?.second
                }
                if (deviceHex == null) {
                    _state.update { it.copy(callError = "We could not find ${member.username}'s phone in this family, so the call cannot go through yet. Ask them to open TinyWeb, then try again.") }
                    return@launch
                }
                phone.leaveLobbies("outgoing")
                val relayServers = fetchRelayServers()
                val engine = newCallEngine { sdp, isOffer ->
                    if (!isOffer) return@newCallEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) { _state.update { it.copy(callError = "This phone could not set up a safe call connection.") }; return@newCallEngine }
                    if (machine.snapshot.phase == CallPhase.IDLE) {
                        machine.startOutgoing(Calls.newCallId(), Hex.decode(member.pubkeyHex), Hex.decode(deviceHex), video, sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        machine.sendRestartOffer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                }
                android.util.Log.i(CALL_LOG_TAG, "audio: starting outgoing call video=$video (engine will set MODE_IN_COMMUNICATION, hold focus, route speaker=${video})")
                withContext(Dispatchers.Main) { engine.start(video, answering = false, iceServers = relayServers) }
                _state.update { it.copy(callSpeakerOn = video) }
                engine.createOffer()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "call start failed: ${HumanError.detail(e)}", e); _state.update { it.copy(callError = HumanError.forThrowable(e)) }
                closeCallEngine()
            }
        }
    }

    /** Accept the ringing call; the answer SDP carries our signed fingerprint like the invite did. */
    fun acceptCall() {
        val machine = ensureCallMachine() ?: return
        val snapshot = machine.snapshot
        if (snapshot.phase != CallPhase.INCOMING) return
        _state.update { it.copy(callError = null) }
        scope.launch {
            try {
                phone.leaveLobbies("incoming")
                val relayServers = fetchRelayServers()
                val engine = newCallEngine { sdp, isOffer ->
                    if (isOffer) return@newCallEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) { _state.update { it.copy(callError = "This phone could not set up a safe call connection.") }; return@newCallEngine }
                    if (machine.snapshot.phase == CallPhase.INCOMING) {
                        machine.acceptIncoming(sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        machine.sendRestartAnswer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                    flushPendingCandidates()
                }
                android.util.Log.i(CALL_LOG_TAG, "audio: answering incoming call video=${snapshot.isVideo} (engine will set MODE_IN_COMMUNICATION, hold focus, route speaker=${snapshot.isVideo}, enable local audio track)")
                withContext(Dispatchers.Main) { engine.start(snapshot.isVideo, answering = true, iceServers = relayServers) }
                _state.update { it.copy(callSpeakerOn = snapshot.isVideo) }
                engine.setRemoteOfferAndAnswer(snapshot.remoteSdp)
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "call answer failed: ${HumanError.detail(e)}", e); _state.update { it.copy(callError = HumanError.forThrowable(e)) }
                closeCallEngine()
            }
        }
    }

    fun declineCall() { ensureCallMachine()?.declineIncoming() }

    fun endCall() { callMachine?.endCall(); closeCallEngine() }

    fun setCallMuted(muted: Boolean) {
        _state.update { it.copy(callMuted = muted) }
        try { callEngine?.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio: view-model mute=$muted failed: ${e.message}", e) }
    }

    fun setCallCameraOn(on: Boolean) {
        _state.update { it.copy(callCameraOn = on) }
        try { callEngine?.setCameraOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio/video: view-model camera on=$on failed: ${e.message}", e) }
    }

    fun setCallSpeakerOn(on: Boolean) {
        _state.update { it.copy(callSpeakerOn = on) }
        try { callEngine?.setSpeakerOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "audio: view-model speaker on=$on failed: ${e.message}", e) }
    }

    fun dismissMissed(memberHex: String) {
        val key = memberHex.lowercase()
        _state.update { it.copy(missedCalls = it.missedCalls - key) }
        updateFamily { fam -> fam.missedCalls.remove(key); fam }
    }

    // ---- K34: missed-call voice notes ----

    /** Fetches the missed-call notes addressed to me (newest first). Failures are silent: the banner falls back to the plain local note. */
    fun refreshMissedNotes() {
        val id = identity() ?: return
        scope.launch {
            try { refreshMissedNotesThrowing(id) } catch (e: Exception) { /* best-effort, like badges */ }
        }
    }

    /** Missed-notes fetch that throws on failure, for the house load's Missed-call notes step. */
    private suspend fun refreshMissedNotesThrowing(id: Identity) {
        val notes = withContext(Dispatchers.IO) { client().missedNotes(id) }
        _state.update { it.copy(missedNotes = notes) }
    }

    /** The voice note attached to the missed call in this person's room, if the caller left one around the time of the miss. */
    fun voiceNoteFor(memberHex: String): NodeClient.MissedNoteRow? {
        val missed = _state.value.missedCalls[memberHex.lowercase()] ?: return null
        return _state.value.missedNotes.firstOrNull {
            it.callerMemberPubkey.equals(memberHex, true) && it.voiceBlobId.isNotEmpty() &&
                it.createdAt + 300 >= missed.atSeconds && it.createdAt <= missed.atSeconds + 3600
        }
    }

    private var voiceNotePlayer: android.media.MediaPlayer? = null

    fun toggleVoiceNotePlayback(note: NodeClient.MissedNoteRow) {
        if (_state.value.playingVoiceNoteCallId == note.callId) { stopVoiceNotePlayback(); return }
        val id = identity() ?: return
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { client().getBlob(id, note.voiceBlobId) }
                val file = java.io.File(app.cacheDir, "voice-note-play.m4a")
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                stopVoiceNotePlayback()
                val mp = android.media.MediaPlayer()
                mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener { stopVoiceNotePlayback() }
                mp.prepare(); mp.start()
                voiceNotePlayer = mp
                _state.update { it.copy(playingVoiceNoteCallId = note.callId) }
            } catch (e: Exception) { _state.update { it.copy(callError = HumanError.forThrowable(e)) } }
        }
    }

    fun stopVoiceNotePlayback() {
        try { voiceNotePlayer?.stop() } catch (e: Exception) { }
        voiceNotePlayer?.release(); voiceNotePlayer = null
        if (_state.value.playingVoiceNoteCallId != null) _state.update { it.copy(playingVoiceNoteCallId = null) }
    }

    /** Uploads the recording as a blob and posts the signed missed-call note that carries it. The offer clears either way. */
    fun sendVoiceNote(offer: VoiceNoteOffer, audio: ByteArray, durationSeconds: Long) {
        val id = identity()
        if (id == null) { dismissVoiceNoteOffer(); return }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val blobId = win.tinyweb.wire.Hex.encode(win.tinyweb.wire.Crypto.sha256(audio))
                    client().putBlob(id, blobId, audio)
                    val env = win.tinyweb.wire.MissedNotes.buildEnvelope(id, win.tinyweb.wire.MissedCallRecord(
                        callId = win.tinyweb.wire.Hex.decode(offer.callIdHex),
                        calleeMemberPubkey = win.tinyweb.wire.Hex.decode(offer.partnerHex),
                        createdAt = System.currentTimeMillis() / 1000,
                        voiceBlobId = win.tinyweb.wire.Hex.decode(blobId),
                        voiceDurationSeconds = durationSeconds,
                        voiceFormat = "m4a",
                    ))
                    client().submitContent(id, env)
                }
                android.util.Log.i(CALL_LOG_TAG, "voice note left call=${offer.callIdHex.take(8)}")
            } catch (e: Exception) { _state.update { it.copy(callError = HumanError.forThrowable(e)) } }
            dismissVoiceNoteOffer()
        }
    }

    fun dismissVoiceNoteOffer() = _state.update { it.copy(voiceNoteOffer = null) }

    fun clearCallError() = _state.update { it.copy(callError = null) }

    fun callPeerName(): String {
        val hex = _state.value.call.peerMemberHex.lowercase()
        return _state.value.members.firstOrNull { it.pubkeyHex.lowercase() == hex }?.username ?: "Family member"
    }

    /** Poll GET /calls/signals while the app is open (about every 2 s) and drive ring timeouts. */
    fun startCallPolling() {
        if (_state.value.storeFatalMessage != null) return
        // Off screen, a family listens only while it has a call of its own.
        if (!isOnScreen && phone.callModel.value !== this) return
        if (callPollJob?.isActive == true) return
        val id = identity() ?: return
        if (!id.enrolled) return
        ensureCallMachine()
        if (callSince == 0L) callSince = System.currentTimeMillis() / 1000
        callPollJob = scope.launch {
            while (true) {
                // One call at a time: whoever rings here meanwhile is
                // picked up when the other family's call is over.
                if (phone.hasCall(outside = this@AppViewModel)) { kotlinx.coroutines.delay(2000); continue }
                try {
                    val rows = withContext(Dispatchers.IO) { client().callSignals(id, callSince) }
                    val machine = ensureCallMachine()
                    if (machine != null) {
                        val now = System.currentTimeMillis() / 1000
                        for (row in rows) {
                            // Group pair signals go to their pair machine only:
                            // they must never ring (or be missed-noted) as 1:1 calls.
                            if (!routeGroupSignalRow(row, now)) machine.onSignalRow(row, now)
                            if (row.createdAt > callSince) callSince = row.createdAt
                        }
                        machine.tick(now)
                        // Non-terminal: a throwing pair tick must not kill the
                        // shared call poll; the next tick retries the machine.
                        groupPairs.values.forEach { pair -> try { pair.machine.tick(now) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: pair tick failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
                    }
                    // Non-terminal: group-call notes refresh retries on the next poll tick.
                    try { refreshGroupCallNotesSuspending() } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "group call: refreshing call notes failed, will retry on next poll: ${e.message}") }
                    val myGroup = myGroupCallGroupHex
                    if (_state.value.inGroupCall && myGroup != null) {
                        val roster = groupRosters[myGroup.lowercase()]
                        if (roster != null && (roster.ended || !roster.isLive)) teardownGroupCallLocal()
                        else if (roster != null) reconcileGroupMesh()
                    }
                } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { /* next tick retries; calls are best-effort while open */ }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    fun stopCallPolling() { callPollJob?.cancel(); callPollJob = null }

    /**
     * K24: the full-screen wake intent opened the app for [callIdHex].
     * Fetch the box's signals for this device and feed them to the same
     * call state machine the foreground polling drives, so the existing
     * incoming-call UI rings — once. If that call is already being
     * shown (foreground polling beat the push), do not ring it again;
     * if another call is active, leave it alone.
     */
    fun handleCallWake(callIdHex: String?) {
        if (callIdHex.isNullOrBlank()) return
        val id = identity() ?: return
        if (!id.enrolled) return
        val machine = ensureCallMachine() ?: return
        // The in-app UI is taking over presentation from the notification.
        CallWakeNotifier.cancel(app, callIdHex)
        val current = machine.snapshot
        if (phone.hasCall(outside = this)) {
            android.util.Log.i(PUSH_LOG_TAG, "push: wake opened the app during another family's call; leaving it alone")
            ActiveCallRegistry.clear(callIdHex)
            return
        }
        if (current.phase != CallPhase.IDLE) {
            if (!current.callIdHex.equals(callIdHex, ignoreCase = true)) {
                android.util.Log.i(PUSH_LOG_TAG, "push: wake opened the app during a different call; leaving it alone")
            }
            return
        }
        scope.launch {
            try {
                // Full list without the poll cursor (see TinyWebMessagingService).
                val rows = withContext(Dispatchers.IO) { client().callSignals(id, 0L) }
                android.util.Log.i(
                    PUSH_LOG_TAG,
                    "push: wake open check saw ${rows.size} signal(s), ${rows.count { it.kind == Calls.KIND_INVITE }} invite(s) for call=${callIdHex.take(8)}",
                )
                val m = ensureCallMachine() ?: return@launch
                if (m.snapshot.phase != CallPhase.IDLE || phone.hasCall(outside = this@AppViewModel)) return@launch
                // K31: never replay the box's full signal history into
                // the state machine here. An earlier invite in that
                // history can claim the machine first, and the machine
                // then busy-declines the very call this screen was
                // opened for — tapping the notification hung up the
                // caller. Feed only this call's own live invite (plus
                // its candidates); when it is no longer waiting, show
                // nothing and send nothing.
                val feed = CallWake.wakeOpenRows(rows, callIdHex, System.currentTimeMillis() / 1000)
                if (feed.isEmpty()) {
                    android.util.Log.i(
                        PUSH_LOG_TAG,
                        "push: wake open check found no live invite for call=${callIdHex.take(8)}; showing nothing and sending nothing",
                    )
                    ActiveCallRegistry.clear(callIdHex)
                    return@launch
                }
                // A family that has not been on screen listens from here,
                // so a hang-up that has already been sent is not missed.
                if (callSince == 0L) callSince = rows.maxOf { it.createdAt }
                // Its people's names, for the call screen.
                if (_state.value.members.isEmpty()) loadHouse()
                android.util.Log.i(
                    PUSH_LOG_TAG,
                    "push: wake open check handing call=${callIdHex.take(8)} to the incoming-call screen",
                )
                for (row in feed) m.onSignalRow(row, System.currentTimeMillis() / 1000)
                m.tick(System.currentTimeMillis() / 1000)
            } catch (e: Exception) {
                android.util.Log.w(PUSH_LOG_TAG, "push: wake could not load the waiting call: ${e.message}")
            }
        }
    }

    // ---- K30: group calls (mesh v1) ----

    private val groupRosters = mutableMapOf<String, GroupCallRoster>()
    private val groupCallNotesSeen = mutableSetOf<String>()
    private var myGroupCallGroupHex: String? = null
    private val groupPairs = mutableMapOf<String, GroupPair>()
    private val groupPairPeerByCallId = mutableMapOf<String, String>()
    private val groupPairIds = mutableSetOf<String>()
    private val groupPairEndedPeers = mutableSetOf<String>()
    private var groupCallRelayServers: List<TurnIceServer> = emptyList()

    /** Group/lobby mesh pairs are always voice-only; 1:1 calls may still use video. */
    private val groupPairIsVideo: Boolean = false

    private class GroupPair(
        val peerMemberHex: String,
        var peerDeviceHex: String,
        val machine: CallStateMachine,
        var engine: WebRtcCallEngine? = null,
        val pendingCandidates: MutableList<String> = mutableListOf(),
    )

    private fun rosterFor(groupIdHex: String): GroupCallRoster =
        groupRosters.getOrPut(groupIdHex.lowercase()) { GroupCallRoster(groupIdHex.lowercase()) }

    /** Live group call for [group] (for the room banner), or null. */
    fun groupCallLiveFor(group: NodeGroup): GroupCallLiveUi? =
        _state.value.groupCallLiveByGroup[group.groupIdHex.lowercase()]

    private fun publishGroupCallUi() {
        val live = mutableMapOf<String, GroupCallLiveUi>()
        val summaries = mutableMapOf<String, String>()
        for ((groupHex, roster) in groupRosters) {
            if (roster.isLive) {
                live[groupHex] = GroupCallLiveUi(
                    groupHex, roster.groupCallIdHex, roster.participants.toList(), roster.starterMemberHex,
                    roster.participants.size >= GroupCalls.MAX_PARTICIPANTS,
                )
            }
            roster.summaryLine()?.let { summaries[groupHex] = it }
        }
        _state.update { it.copy(groupCallLiveByGroup = live, groupCallSummaries = summaries) }
        updateGroupCallTiles()
    }

    private fun updateGroupCallTiles() {
        val meHex = identity()?.memberHex()?.lowercase()
        if (!_state.value.inGroupCall || meHex == null) {
            if (_state.value.groupCallTiles.isNotEmpty()) _state.update { it.copy(groupCallTiles = emptyList()) }
            return
        }
        val roster = myGroupCallGroupHex?.let { groupRosters[it.lowercase()] }
        val names = _state.value.members.associate { it.pubkeyHex.lowercase() to it.username }
        val tiles = mutableListOf(GroupCallTileUi(meHex, "You", true, CallPhase.IN_CALL.name, false))
        val others = (roster?.participants ?: emptySet()).filter { it != meHex }.sorted()
        for (peer in others) {
            val pair = groupPairs[peer]
            tiles.add(
                GroupCallTileUi(
                    peer, names[peer] ?: "Family member", false,
                    pair?.machine?.snapshot?.phase?.name ?: "CONNECTING",
                    pair?.machine?.snapshot?.reconnecting ?: false,
                ),
            )
        }
        _state.update { it.copy(groupCallTiles = tiles) }
    }

    private suspend fun postGroupCallNote(groupIdHex: String, kind: String, groupCallId: ByteArray, participantCount: Long = 0, durationSeconds: Long = 0, media: String = ""): GroupCallNote? {
        val id = identity() ?: return null
        val now = System.currentTimeMillis() / 1000
        val envelope = GroupCalls.buildNoteEnvelope(
            id,
            GroupCallNote(Hex.decode(groupIdHex), groupCallId, kind, createdAt = now, participantCount = participantCount, durationSeconds = durationSeconds, media = media),
        )
        val record = GroupCallNote.parse(envelope.payloadCiphertext)
        withContext(Dispatchers.IO) { client().submitContent(id, envelope) }
        groupCallNotesSeen.add(noteKey(record))
        rosterFor(groupIdHex).apply(record)
        publishGroupCallUi()
        return record
    }

    private fun noteKey(note: GroupCallNote): String =
        "${Hex.encode(note.groupCallId)}|${note.kind}|${Hex.encode(note.actorMemberPubkey)}|${note.createdAt}"

    /** Fetch and replay group-call notes for every known group; drives banners, summaries and the mesh. */
    fun refreshGroupCallNotes() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            try {
                val fetched = withContext(Dispatchers.IO) {
                    client().contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_CALL_NOTE, 200)
                }
                var changed = false
                val fresh = mutableListOf<GroupCallNote>()
                for (row in fetched) {
                    val note = try { GroupCallNote.parse(row.envelope.payloadCiphertext) } catch (e: Exception) { continue }
                    if (!GroupCalls.verifyNote(note)) continue
                    if (!groupCallNotesSeen.add(noteKey(note))) continue
                    fresh.add(note)
                    changed = true
                }
                if (fresh.isNotEmpty()) {
                    val byGroup = fresh.groupBy { Hex.encode(it.groupId).lowercase() }
                    for ((groupHex, notes) in byGroup) {
                        val roster = rosterFor(groupHex)
                        GroupCalls.sortNotes(notes).forEach { roster.apply(it) }
                    }
                }
                if (changed) publishGroupCallUi()
                // The starter ending the call (or the last leave) ends it for me too.
                val myGroup = myGroupCallGroupHex
                if (_state.value.inGroupCall && myGroup != null) {
                    val roster = groupRosters[myGroup.lowercase()]
                    if (roster != null && (roster.ended || !roster.isLive)) {
                        teardownGroupCallLocal()
                    } else if (roster != null) {
                        reconcileGroupMesh()
                    }
                }
            } catch (e: Exception) { /* next poll retries; banners are best-effort while open */ }
        }
    }

    /** Start a group call in [group]: posts the started note (the roster anchor), then waits in the grid. */
    fun startGroupCall(group: NodeGroup) {
        if (!canCall) return
        val id = identity() ?: return
        if (_state.value.inGroupCall) { _state.update { it.copy(groupCallError = "You are already in a group call.") }; return }
        if (callMachine?.snapshot?.phase != null && callMachine?.snapshot?.phase != CallPhase.IDLE) {
            _state.update { it.copy(groupCallError = "Finish your current call before starting a group call.") }; return
        }
        val roster = rosterFor(group.groupIdHex)
        if (roster.isLive) { joinGroupCall(group); return }
        _state.update { it.copy(groupCallError = null) }
        scope.launch {
            try {
                groupCallRelayServers = fetchRelayServers()
                val callId = GroupCalls.newGroupCallId()
                postGroupCallNote(group.groupIdHex, GroupCalls.KIND_STARTED, callId, media = GroupCalls.MEDIA_VOICE)
                myGroupCallGroupHex = group.groupIdHex.lowercase()
                groupPairEndedPeers.clear()
                _state.update { it.copy(inGroupCall = true, groupCallGroupIdHex = group.groupIdHex.lowercase(), callSpeakerOn = true, callCameraOn = false, groupCallMinimized = false) }
                publishGroupCallUi()
                reconcileGroupMesh()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "group call start failed: ${HumanError.detail(e)}", e); _state.update { it.copy(groupCallError = HumanError.forThrowable(e)) }
            }
        }
    }

    /** Join the live group call in [group]; at the 6-person cap this explains plainly instead. */
    fun joinGroupCall(group: NodeGroup) {
        val id = identity() ?: return
        if (_state.value.inGroupCall) return
        if (callMachine?.snapshot?.phase != null && callMachine?.snapshot?.phase != CallPhase.IDLE) {
            _state.update { it.copy(groupCallError = "Finish your current call before joining a group call.") }; return
        }
        _state.update { it.copy(groupCallError = null) }
        scope.launch {
            try {
                // Non-terminal: notes refresh retries on the call poll; joining proceeds on the roster read below.
                try { refreshGroupCallNotesSuspending() } catch (e: Exception) { android.util.Log.w(CALL_LOG_TAG, "group call: refreshing call notes on join failed, will retry on poll: ${e.message}") }
                val roster = rosterFor(group.groupIdHex)
                when (roster.joinCheck(id.memberHex())) {
                    GroupCallJoinCheck.FULL -> { _state.update { it.copy(groupCallError = GroupCalls.FULL_MESSAGE) }; return@launch }
                    GroupCallJoinCheck.ENDED -> { _state.update { it.copy(groupCallError = "That group call has ended.") }; return@launch }
                    GroupCallJoinCheck.NOT_LIVE -> { _state.update { it.copy(groupCallError = "That group call is no longer going on.") }; return@launch }
                    GroupCallJoinCheck.JOINABLE ->
                        postGroupCallNote(group.groupIdHex, GroupCalls.KIND_JOINED, Hex.decode(roster.groupCallIdHex))
                    GroupCallJoinCheck.ALREADY_IN -> Unit
                }
                groupCallRelayServers = fetchRelayServers()
                myGroupCallGroupHex = group.groupIdHex.lowercase()
                groupPairEndedPeers.clear()
                _state.update { it.copy(inGroupCall = true, groupCallGroupIdHex = group.groupIdHex.lowercase(), callSpeakerOn = true, callCameraOn = false, groupCallMinimized = false) }
                publishGroupCallUi()
                reconcileGroupMesh()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "group call join failed: ${HumanError.detail(e)}", e); _state.update { it.copy(groupCallError = HumanError.forThrowable(e)) }
            }
        }
    }

    private suspend fun refreshGroupCallNotesSuspending() {
        val id = identity() ?: return
        val fetched = withContext(Dispatchers.IO) {
            client().contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_CALL_NOTE, 200)
        }
        val fresh = mutableListOf<GroupCallNote>()
        for (row in fetched) {
            val note = try { GroupCallNote.parse(row.envelope.payloadCiphertext) } catch (e: Exception) { continue }
            if (!GroupCalls.verifyNote(note)) continue
            if (!groupCallNotesSeen.add(noteKey(note))) continue
            fresh.add(note)
        }
        for ((groupHex, notes) in fresh.groupBy { Hex.encode(it.groupId).lowercase() }) {
            val roster = rosterFor(groupHex)
            GroupCalls.sortNotes(notes).forEach { roster.apply(it) }
        }
        if (fresh.isNotEmpty()) publishGroupCallUi()
    }

    /**
     * Leave the group call. The starter leaving ends the call for
     * everyone (posts `ended`); anyone else posts `left`, and the last
     * person out also posts `ended` so the room keeps the summary.
     */
    fun leaveGroupCall() {
        val groupHex: String? = myGroupCallGroupHex
        if (groupHex == null) {
            teardownGroupCallLocal()
            return
        }
        val roster = groupRosters[groupHex]
        val meHex = identity()?.memberHex()?.lowercase()
        scope.launch {
            try {
                if (roster != null && meHex != null && roster.groupCallIdHex.isNotEmpty()) {
                    val callId = Hex.decode(roster.groupCallIdHex)
                    val now = System.currentTimeMillis() / 1000
                    val duration = roster.endedNoteDuration(now)
                    when {
                        roster.starterMemberHex == meHex ->
                            postGroupCallNote(groupHex, GroupCalls.KIND_ENDED, callId, roster.peakParticipants.toLong(), duration)
                        roster.participants.size <= 1 -> {
                            postGroupCallNote(groupHex, GroupCalls.KIND_LEFT, callId)
                            postGroupCallNote(groupHex, GroupCalls.KIND_ENDED, callId, roster.peakParticipants.toLong(), duration)
                        }
                        else -> postGroupCallNote(groupHex, GroupCalls.KIND_LEFT, callId)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w(CALL_LOG_TAG, "group call leave note failed: ${e.message}")
            } finally {
                teardownGroupCallLocal()
            }
        }
    }

    private fun teardownGroupCallLocal() {
        val pairs = groupPairs.values.toList()
        groupPairs.clear()
        groupPairPeerByCallId.clear()
        for (pair in pairs) {
            // Teardown guards: leaving must end every pair locally even if
            // one machine/engine throws; failures are logged per pair.
            try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending pair on leave failed peer=${pair.peerMemberHex}: ${e.message}", e) }
            try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing pair engine on leave failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        }
        myGroupCallGroupHex = null
        groupPairEndedPeers.clear()
        groupCallRelayServers = emptyList()
        _state.update { it.copy(inGroupCall = false, groupCallGroupIdHex = "", groupCallTiles = emptyList(), callMuted = false, callCameraOn = true, groupCallMinimized = false) }
        publishGroupCallUi()
    }

    /** Connect/disconnect pair machines so my pairs match the roster: joining connects to everyone in the call. */
    private fun reconcileGroupMesh() {
        val me = identity() ?: return
        if (!_state.value.inGroupCall) return
        val groupHex = myGroupCallGroupHex ?: return
        val roster = groupRosters[groupHex] ?: return
        if (!roster.isLive || !roster.participants.contains(me.memberHex().lowercase())) return
        val desired = GroupCallMesh.desiredPairs(me.memberHex(), roster.groupCallIdHex, roster.participants)
            .filter { it.peerMemberHex !in groupPairEndedPeers }
        // Every desired pair id is a known group pair: never let it ring the 1:1 machine.
        for (plan in desired) groupPairIds.add(plan.pairCallIdHex.lowercase())
        val diff = GroupCallMesh.diff(desired, groupPairs.keys)
        for (peerHex in diff.toDisconnect) disconnectGroupPair(peerHex)
        for (plan in diff.toConnect) connectGroupPair(groupHex, plan)
        updateGroupCallTiles()
    }

    /**
     * The one group-pair terminal-failure surface: the pair machine (session
     * owner) ends via [CallStateMachine.endCall] — its `onCallEnded` removes
     * the pair and closes the engine — and the UI renders [UiState.groupCallError].
     * Engine async `onMediaFailure` and synchronous remote-SDP throws both
     * route here; no pair call site invents its own error state.
     */
    private fun failGroupPair(pair: GroupPair, message: String) {
        android.util.Log.w(CALL_LOG_TAG, "group call media failure: $message")
        _state.update { it.copy(groupCallError = message) }
        // The pair machine stays the owner of ending: endCall on an active
        // pair publishes IDLE and fires onCallEnded (pair removal + engine
        // close). A throw here is logged, not swallowed — the pair tile
        // refresh still runs so the UI never spins on a stale pair.
        try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending failed pair failed peer=${pair.peerMemberHex}: ${e.message}", e); updateGroupCallTiles() }
        if (groupPairs[pair.peerMemberHex] === pair) {
            // endCall on an active pair fires onCallEnded (removal above).
            // An INCOMING pair declines without onCallEnded and a
            // never-activated pair has nothing to end, so both still sit in
            // the map here: remove them through the same teardown owner
            // (disconnectGroupPair) and record the peer as ended so mesh
            // reconcile does not spin reconnecting a dead engine.
            groupPairEndedPeers.add(pair.peerMemberHex)
            disconnectGroupPair(pair.peerMemberHex)
        }
    }

    private fun disconnectGroupPair(peerHex: String) {
        val pair = groupPairs.remove(peerHex.lowercase()) ?: return
        groupPairPeerByCallId.entries.removeAll { it.value == peerHex.lowercase() }
        // Teardown guards: ending/closing a departing pair must never block
        // mesh reconcile; the engine logs per-step close failures itself.
        try { pair.machine.endCall() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: ending departing pair failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing departing pair engine failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        updateGroupCallTiles()
    }

    private fun connectGroupPair(groupHex: String, plan: GroupCallMesh.PairPlan) {
        val me = identity() ?: return
        if (groupPairs.containsKey(plan.peerMemberHex)) return
        val machine = CallStateMachine(me.memberPubkey, me.devicePubkey, object : CallStateMachine.Listener {
            override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
                val actor = identity() ?: return
                val now = System.currentTimeMillis() / 1000
                // On the phone's own time: hanging up must still reach the
                // other side when this family is leaving the phone.
                phone.scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            client().submitContent(actor, Calls.buildCallSignalEnvelope(actor, CallSignal(
                                callId = callId, kind = kind,
                                toMemberPubkey = toMember, toDevicePubkey = toDevice,
                                mediaFingerprint = mediaFingerprint, payload = payload, createdAt = now,
                            )))
                        }
                    } catch (e: Exception) {
                        android.util.Log.w(CALL_LOG_TAG, "group signal $kind failed: ${e.message}")
                    }
                }
            }
            override fun onIncomingCall(snapshot: CallSnapshot) {
                // Group calls never ring: a pair invite while I am in the
                // group call is answered straight away.
                val pair = groupPairs[plan.peerMemberHex] ?: return
                answerGroupPair(pair, snapshot.remoteSdp)
            }
            override fun onRemoteAnswer(sdp: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                try { pair.engine?.setRemoteAnswer(sdp) } catch (e: Exception) {
                    // Terminal SDP failure (synchronous throw): same single
                    // owner surface as engine onMediaFailure — failGroupPair.
                    android.util.Log.e(CALL_LOG_TAG, "group call: applying remote answer failed peer=${plan.peerMemberHex}: ${e.message}", e)
                    failGroupPair(pair, "Could not apply the other phone's call setup. Try again.")
                    return
                }
                flushGroupPairCandidates(pair)
            }
            override fun onRemoteCandidate(payloadJson: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                val engine = pair.engine
                if (engine == null) synchronized(pair.pendingCandidates) { pair.pendingCandidates.add(payloadJson) }
                // Non-terminal per candidate (see 1:1 onRemoteCandidate):
                // the engine logs candidate failures at its owner.
                else try { engine.addRemoteCandidate(payloadJson) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: adding remote ICE candidate failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {
                // No missed-call notes for group calls: the room summary is the record.
            }
            override fun onCallEnded(reason: String) {
                val pair = groupPairs.remove(plan.peerMemberHex) ?: return
                groupPairEndedPeers.add(plan.peerMemberHex)
                groupPairPeerByCallId.entries.removeAll { it.value == plan.peerMemberHex }
                // Teardown guard: the pair is already removed above; a close
                // failure is logged and never blocks tile refresh.
                try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing ended pair engine failed peer=${plan.peerMemberHex}: ${e.message}", e) }
                updateGroupCallTiles()
            }
            override fun onRequestRestart() {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                // Non-terminal per attempt (see 1:1 onRequestRestart): the
                // pair machine owns bounded restart retries and ending.
                try { pair.engine?.createRestartOffer() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: create restart offer failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onRemoteRestart(sdp: String) {
                val pair = groupPairs[plan.peerMemberHex] ?: return
                // Non-terminal per attempt for a synchronous throw (see 1:1
                // onRemoteRestart): async failures surface via failGroupPair.
                try { pair.engine?.setRemoteOfferAndAnswer(sdp) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: applying restart offer failed peer=${plan.peerMemberHex}: ${e.message}", e) }
            }
            override fun onSnapshot(snapshot: CallSnapshot) { updateGroupCallTiles() }
        }, logger = { msg -> android.util.Log.i(CALL_LOG_TAG, msg) })
        val pair = GroupPair(plan.peerMemberHex, "", machine)
        groupPairs[plan.peerMemberHex] = pair
        groupPairPeerByCallId[plan.pairCallIdHex.lowercase()] = plan.peerMemberHex
        updateGroupCallTiles()
        scope.launch {
            try {
                val deviceHex = withContext(Dispatchers.IO) {
                    client().groupShareRecipients(me, groupHex).devices
                        .firstOrNull { it.first.equals(plan.peerMemberHex, ignoreCase = true) }?.second
                }
                if (deviceHex == null) {
                    android.util.Log.w(CALL_LOG_TAG, "group call: no phone found for a participant; pair not started")
                    return@launch
                }
                pair.peerDeviceHex = deviceHex
                if (plan.iInitiate) {
                    val engine = newGroupPairEngine(pair) { sdp, isOffer ->
                        if (!isOffer) return@newGroupPairEngine
                        val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                        if (fp.isEmpty()) return@newGroupPairEngine
                        if (pair.machine.snapshot.phase == CallPhase.IDLE) {
                            pair.machine.startOutgoing(Hex.decode(plan.pairCallIdHex), Hex.decode(plan.peerMemberHex), Hex.decode(deviceHex), groupPairIsVideo, sdp, fp, System.currentTimeMillis() / 1000)
                        } else {
                            pair.machine.sendRestartOffer(sdp, fp, System.currentTimeMillis() / 1000)
                        }
                    }
                    pair.engine = engine
                    withContext(Dispatchers.Main) { engine.start(groupPairIsVideo, answering = false, iceServers = groupCallRelayServers) }
                    applyGroupCallToggles(pair)
                    engine.createOffer()
                }
                // Non-initiators wait for the pair invite and auto-answer it.
            } catch (e: Exception) {
                // Terminal pair setup failure: surface through the one
                // group-pair owner (failGroupPair) instead of stranding a
                // registered pair on a dead engine that reconcile never retries.
                android.util.Log.e(CALL_LOG_TAG, "group call: pair connect failed peer=${plan.peerMemberHex}: ${e.message}", e)
                failGroupPair(pair, "Could not start voice with someone in the group call.")
            }
        }
    }

    private fun answerGroupPair(pair: GroupPair, remoteSdp: String) {
        if (pair.engine != null || remoteSdp.isEmpty()) return
        scope.launch {
            try {
                val engine = newGroupPairEngine(pair) { sdp, isOffer ->
                    if (isOffer) return@newGroupPairEngine
                    val fp = CallFingerprint.extractFromSdp(sdp) ?: ""
                    if (fp.isEmpty()) return@newGroupPairEngine
                    if (pair.machine.snapshot.phase == CallPhase.INCOMING) {
                        pair.machine.acceptIncoming(sdp, fp, System.currentTimeMillis() / 1000)
                    } else {
                        pair.machine.sendRestartAnswer(sdp, fp, System.currentTimeMillis() / 1000)
                    }
                    flushGroupPairCandidates(pair)
                }
                pair.engine = engine
                withContext(Dispatchers.Main) { engine.start(groupPairIsVideo, answering = true, iceServers = groupCallRelayServers) }
                applyGroupCallToggles(pair)
                engine.setRemoteOfferAndAnswer(remoteSdp)
            } catch (e: Exception) {
                // Terminal pair answer failure: same single owner surface
                // (failGroupPair) — the ringing pair ends/declines and the
                // error renders instead of the pair spinning in INCOMING.
                android.util.Log.e(CALL_LOG_TAG, "group call: pair answer failed peer=${pair.peerMemberHex}: ${e.message}", e)
                failGroupPair(pair, "Could not answer voice with someone in the group call.")
            }
        }
    }

    private fun newGroupPairEngine(pair: GroupPair, onLocal: (sdp: String, isOffer: Boolean) -> Unit): WebRtcCallEngine {
        // Teardown guard: replacing a pair engine must not fail because the
        // old engine's close threw; the engine logs per-step failures.
        try { pair.engine?.close() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: closing replaced pair engine failed peer=${pair.peerMemberHex}: ${e.message}", e) }
        val engine = WebRtcCallEngine(app, object : WebRtcCallEngine.Listener {
            override fun onLocalDescription(sdp: String, isOffer: Boolean) = onLocal(sdp, isOffer)
            override fun onLocalCandidate(payloadJson: String) { pair.machine.onLocalCandidate(payloadJson) }
            override fun onMediaConnected() { pair.machine.onMediaConnected(System.currentTimeMillis() / 1000) }
            override fun onMediaDisconnected() { pair.machine.onMediaDisconnected(System.currentTimeMillis() / 1000) }
            override fun onMediaFailed() { pair.machine.onMediaFailed(System.currentTimeMillis() / 1000) }
            override fun onMediaFailure(message: String) {
                failGroupPair(pair, message)
            }
        })
        pair.engine = engine
        return engine
    }

    private fun flushGroupPairCandidates(pair: GroupPair) {
        val engine = pair.engine ?: return
        val queued = synchronized(pair.pendingCandidates) { pair.pendingCandidates.toList().also { pair.pendingCandidates.clear() } }
        // Non-terminal per candidate (see 1:1 onRemoteCandidate): the engine
        // logs candidate failures at the peer-connection owner.
        queued.forEach { try { engine.addRemoteCandidate(it) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: adding queued remote ICE candidate failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    private fun applyGroupCallToggles(pair: GroupPair) {
        // Non-terminal: mute is re-applied on every toggle and engine start;
        // the engine logs track failures at its owner.
        try { pair.engine?.setMuted(_state.value.callMuted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: applying mute to pair failed peer=${pair.peerMemberHex}: ${e.message}", e) }
    }

    /** Route one polled signal row to a group pair. True when it was a group-call signal. */
    private fun routeGroupSignalRow(row: win.tinyweb.wire.CallSignalRow, nowSeconds: Long): Boolean {
        val callHex = row.callIdHex.lowercase()
        val peerHex = groupPairPeerByCallId[callHex]
        if (peerHex != null) {
            groupPairs[peerHex]?.machine?.onSignalRow(row, nowSeconds)
            return true
        }
        if (callHex !in groupPairIds) return false
        // First signal for a pair not yet built (for example the initiator's
        // invite landed before my roster poll): build the pair, then feed it.
        if (!_state.value.inGroupCall) return true
        val groupHex = myGroupCallGroupHex ?: return true
        val roster = groupRosters[groupHex] ?: return true
        val meHex = identity()?.memberHex() ?: return true
        val plan = GroupCallMesh.desiredPairs(meHex, roster.groupCallIdHex, roster.participants)
            .firstOrNull { it.pairCallIdHex.equals(callHex, ignoreCase = true) } ?: return true
        connectGroupPair(groupHex, plan)
        groupPairs[plan.peerMemberHex]?.let { pair ->
            if (pair.peerDeviceHex.isEmpty()) pair.peerDeviceHex = row.fromDeviceHex
            pair.machine.onSignalRow(row, nowSeconds)
        }
        return true
    }

    // ---- Voice lobby (177/178): the real lobby session, not a group call ----

    private val lobbySession: LobbySession by lazy {
        LobbySession(
            appContext = app,
            scope = scope,
            clientProvider = { client() },
            identityProvider = { identity() },
            iceServersProvider = { fetchRelayServers() },
            audioRouteProvider = { _state.value.lobbyAudioRoute },
            onError = { message -> _state.update { it.copy(lobbyError = message) } },
        )
    }

    /** Step into the standing voice lobby — not a call (iOS `joinGameRoomLobby`). */
    fun joinLobby() {
        if (_state.value.inLobby) return
        if (_state.value.inGroupCall) {
            _state.update { it.copy(lobbyError = "Finish your group call before joining the voice lobby.") }
            return
        }
        if (callMachine?.snapshot?.phase != null && callMachine?.snapshot?.phase != CallPhase.IDLE) {
            _state.update { it.copy(lobbyError = "Finish your current call before joining the voice lobby.") }
            return
        }
        val deviceHex = identity()?.deviceHex()?.lowercase() ?: ""
        val alreadyListed = _state.value.lobbyOccupants.any { it.devicePubkey.equals(deviceHex, ignoreCase = true) }
        if (_state.value.lobbyOccupants.size >= win.tinyweb.wire.Lobby.MAX_OCCUPANTS && !alreadyListed) {
            _state.update { it.copy(lobbyError = "The voice lobby is full — it holds up to ${win.tinyweb.wire.Lobby.MAX_OCCUPANTS} people.") }
            return
        }
        _state.update { it.copy(lobbyError = null) }
        scope.launch {
            try {
                lobbySession.join()
                _state.update { it.copy(inLobby = true, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
                markLobbyJoinedOnce()
                refreshLobbyPresence()
            } catch (e: Exception) {
                android.util.Log.e(CALL_LOG_TAG, "lobby join failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(lobbyError = HumanError.forThrowable(e)) }
            }
        }
    }

    /**
     * Auto-leave the lobby for a 1:1 call (DECIDED Dec 10, 2026):
     * when a call starts while lobby-joined, leave first with no
     * prompt, then proceed exactly as before. A failed 177 leave
     * is logged and never blocks the call.
     */
    internal suspend fun leaveLobbyForCall(callLabel: String) {
        if (!_state.value.inLobby) return
        try {
            lobbySession.leave()
            android.util.Log.i(CALL_LOG_TAG, "lobby: auto-left game-room lobby for $callLabel call")
        } catch (e: Exception) {
            android.util.Log.e(CALL_LOG_TAG, "lobby: auto-leave for $callLabel call failed, proceeding with call: ${e.message}", e)
        } finally {
            _state.update { it.copy(inLobby = false, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
        }
    }

    /** Leave the voice lobby: posts the 177 leave record and tears down the mesh. */
    fun leaveLobby() {
        scope.launch {
            // Teardown guard: leaving must reset lobby UI state even if
            // leave() throws past its own record-failure handling. The
            // failure is logged; LobbySession surfaces record failures via
            // lobbyError at its owner before any throw escapes.
            try { lobbySession.leave() } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: leave failed: ${e.message}", e) }
            _state.update { it.copy(inLobby = false, lobbyMuted = false, lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE) }
            refreshLobbyPresence()
        }
    }

    fun setLobbyMuted(muted: Boolean) {
        _state.update { it.copy(lobbyMuted = muted) }
        // Non-terminal: LobbySession logs per-peer failures at its owner;
        // mute re-applies on the next toggle. This guard never surfaces a
        // second lobby error for a toggle.
        try { lobbySession.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: setting mute=$muted failed: ${e.message}", e) }
    }

    /** Who is in the game-room voice lobby right now; drives the occupant line and, while joined, the mesh. */
    fun refreshLobbyPresence() {
        scope.launch {
            try { refreshLobbyPresenceSuspending() } catch (e: FamilyStoreOpenException) { enterStoreFatal(e) }
        }
    }

    private suspend fun refreshLobbyPresenceSuspending() {
        val id = identity() ?: return
        if (!id.enrolled) return
        try {
            val occupants = withContext(Dispatchers.IO) { client().getLobbyPresence(id) }
            _state.update { it.copy(lobbyOccupants = occupants) }
            if (_state.value.inLobby) lobbySession.poll(occupants)
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: Exception) {
            android.util.Log.w(CALL_LOG_TAG, "lobby presence fetch failed: ${e.message}")
            if (_state.value.inLobby) _state.update { it.copy(lobbyError = HumanError.forThrowable(e)) }
        }
    }

    /** Change where lobby audio plays; applies to every live lobby engine at once. */
    fun setLobbyAudioRoute(route: CallAudioPolicy.LobbyAudioRoute) {
        _state.update { it.copy(lobbyAudioRoute = route) }
        // Non-terminal: route re-applies on the next change/engine start;
        // LobbySession logs per-peer failures at its owner.
        try { lobbySession.setAudioRoute(route) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "lobby: setting audio route=$route failed: ${e.message}", e) }
    }

    /** Mute for the group call: flips my audio track on every pair; remote audio is never degraded. */
    fun setGroupCallMuted(muted: Boolean) {
        _state.update { it.copy(callMuted = muted) }
        // Non-terminal per pair: engines log track failures at their owner;
        // one pair must not block muting the rest.
        groupPairs.values.forEach { pair -> try { pair.engine?.setMuted(muted) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: setting mute=$muted failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    fun setGroupCallCameraOn(on: Boolean) {
        _state.update { it.copy(callCameraOn = on) }
        // Non-terminal per pair, same ownership as setGroupCallMuted above.
        groupPairs.values.forEach { pair -> try { pair.engine?.setCameraOn(on) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: setting camera on=$on failed peer=${pair.peerMemberHex}: ${e.message}", e) } }
    }

    fun bindGroupCallRemoteRenderer(memberHex: String, renderer: org.webrtc.SurfaceViewRenderer?) {
        // Non-terminal: a failed attach leaves that tile audio-only; the UI
        // rebinds when the pair engine appears.
        try { groupPairs[memberHex.lowercase()]?.engine?.setRemoteRenderer(renderer) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: binding remote renderer failed peer=${memberHex.lowercase()}: ${e.message}", e) }
    }

    fun bindGroupCallLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer?) {
        // One local preview, bound to the first pair engine that has local video.
        // Non-terminal: a failed attach loses only the preview; rebinds retry.
        try { groupPairs.values.firstOrNull()?.engine?.setLocalRenderer(renderer) } catch (e: Exception) { android.util.Log.e(CALL_LOG_TAG, "group call: binding local renderer failed: ${e.message}", e) }
    }

    fun groupCallEglContext(): org.webrtc.EglBase.Context? =
        groupPairs.values.firstOrNull { it.engine != null }?.engine?.eglContext

    fun clearGroupCallError() = _state.update { it.copy(groupCallError = null) }

    // ---- K36: games — checkers at the table, the lobby alongside ----

    private var gamePollJob: kotlinx.coroutines.Job? = null

    fun openGameRoom() {
        if (!ClanSpaces.showsGames(isClan())) return
        _state.update { it.copy(screen = Screen.GAME_ROOM, gameError = null) }
        refreshGames()
        refreshGroupCallNotes()
        refreshLobbyPresence()
        startGamePolling()
    }

    fun backToGameRoom() {
        _state.update { it.copy(screen = Screen.GAME_ROOM) }
        refreshGames()
        startGamePolling()
    }

    fun openTrophyShelf() {
        _state.update { it.copy(screen = Screen.TROPHY_SHELF) }
    }

    /**
     * The lobby explanation hides once a join actually lands
     * (iOS `hasJoinedLobbyOnce`, set only after a join succeeds):
     * remembered per family on this device.
     */
    private fun markLobbyJoinedOnce() {
        if (family()?.hasJoinedLobbyOnce == true) return
        updateFamily { it.copy(hasJoinedLobbyOnce = true) }
    }

    fun openGame(gameIdHex: String) {
        _state.update { it.copy(screen = Screen.GAME_MATCH, openGameIdHex = gameIdHex.lowercase(), gameError = null) }
        refreshGames()
        startGamePolling()
        // Sitting down at the table while in the lobby keeps the call
        // but hands the screen back to the board.
        if (_state.value.inGroupCall) setGroupCallMinimized(true)
    }

    fun setGroupCallMinimized(minimized: Boolean) = _state.update { it.copy(groupCallMinimized = minimized) }

    fun startGamePolling() {
        if (_state.value.storeFatalMessage != null) return
        if (!isOnScreen) return
        if (gamePollJob?.isActive == true) return
        gamePollJob = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(3000)
                try { withContext(Dispatchers.IO) { refreshGamesInternal() } } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                // The voice lobby lives on 177 presence: keep it
                // fresh while in the game room so the occupant
                // line (and, while joined, the mesh) follows
                // people stepping in and out.
                try { refreshLobbyPresenceSuspending() } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { /* next tick retries */ }
                // Real group calls still ride their notes: keep
                // their banners fresh while in the game room.
                try { withContext(Dispatchers.IO) { refreshGroupCallNotesSuspending() } } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break } catch (e: Exception) { /* next tick retries */ }
            }
        }
    }

    fun stopGamePolling() { gamePollJob?.cancel(); gamePollJob = null }

    fun refreshGames() {
        scope.launch {
            try { withContext(Dispatchers.IO) { refreshGamesInternal() } }
            catch (e: Exception) { _state.update { it.copy(gameError = HumanError.forThrowable(e)) } }
        }
    }

    private suspend fun refreshGamesInternal() {
        val id = identity() ?: return; if (!id.enrolled) return
        val c = client()
        val folded = GameFold.foldAll(c.games(id))
        val openId = _state.value.openGameIdHex
        val chat = if (openId.isNotEmpty()) {
            try { c.gameChat(id, openId, 0L) } catch (e: Exception) { _state.value.gameChat }
        } else emptyList()
        _state.update { it.copy(games = folded, gameChat = chat) }
        val openGame = folded.firstOrNull { it.gameIdHex == openId }
        var acted = false
        if (openGame != null && openGame.gameKind == "battleship") {
            acted = maybeBattleshipDuties(openGame)
        } else if (openGame != null && openGame.gameKind == "crazyeights") {
            acted = maybeCrazyEightsDuties(openGame)
        }
        if (!acted) maybePostFinish()
    }

    /**
     * When the open game has been decided by the board but no finish
     * record exists yet, exactly one phone posts it — the winner for
     * a win, the player who made the last move for a decided draw —
     * so the two phones never race to close the game. The room shows
     * the decided board either way.
     */
    private suspend fun maybePostFinish() {
        val s = _state.value
        if (s.screen != Screen.GAME_MATCH && s.screen != Screen.GAME_ROOM) return
        val meHex = identity()?.memberHex() ?: return
        val g = s.games.firstOrNull { it.gameIdHex == s.openGameIdHex } ?: return
        if (g.finished || g.gap) return
        val winner = g.decidedWinnerHex
        if (winner != null) {
            if (!winner.equals(meHex, ignoreCase = true)) return
            try { postGameRecord(g, "finish", Hex.decode(winner)) } catch (e: Exception) { /* retried on the next refresh */ }
            return
        }
        if (g.decidedDraw && g.lastMoveActorHex.equals(meHex, ignoreCase = true)) {
            try { postGameRecord(g, "finish", ByteArray(0)) } catch (e: Exception) { /* retried on the next refresh */ }
        }
    }

    private suspend fun postGameRecord(game: win.tinyweb.wire.FoldedGame, kind: String, payload: ByteArray) {
        val id = identity() ?: return
        val record = GameRecord(
            gameId = Hex.decode(game.gameIdHex),
            seq = game.lastSeq + 1,
            kind = kind,
            payload = payload,
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
    }

    /** Set out a new checkers game: I sit at seat 0 (bottom, first move). */
    fun setOutCheckers(opponent: NodeUser) = setOut("checkers", opponent)

    /** Set out a new chess game: I sit at seat 0 (White, bottom, first move). */
    fun setOutChess(opponent: NodeUser) = setOut("chess", opponent)

    /** Set out a new Connect Four game: I sit at seat 0 (red) and drop first. */
    fun setOutConnectFour(opponent: NodeUser) = setOut("connectfour", opponent)

    /** Set out a new dominoes game: I sit at seat 0 and lead.
     *  The deal comes from the game id, the same on both phones. */
    fun setOutDominoes(opponent: NodeUser) = setOut("dominoes", opponent)

    /** Set out a new backgammon game: I sit at seat 0 and take
     *  the first turn. The dice come from the game id, the same
     *  on both phones. */
    fun setOutBackgammon(opponent: NodeUser) = setOut("backgammon", opponent)

    /** Set out a new battleship game: I sit at seat 0 and
     *  shoot first, once both fleets are committed. */
    fun setOutBattleship(opponent: NodeUser) = setOut("battleship", opponent)

    /** Set out a new crazy eights game: I sit at seat 0 and
     *  play first once the deck is dealt. */
    fun setOutCrazyEights(opponent: NodeUser) = setOut("crazyeights", opponent)

    fun postCrazyAction(game: win.tinyweb.wire.FoldedGame, payload: ByteArray) = run {
        postGameRecord(game, "move", payload)
        refreshGamesInternal()
    }

    /** Pass out the books: a telephone game seats 3–6 —
     *  me plus the picked players, in pick order. */
    fun setOutTelephone(opponents: List<NodeUser>) = runSetOut("Drawing Telephone") {
        if (opponents.size + 1 < win.tinyweb.wire.Telephone.MIN_PLAYERS) return@runSetOut
        if (opponents.size + 1 > win.tinyweb.wire.Telephone.MAX_PLAYERS) return@runSetOut
        val id = identity() ?: return@runSetOut
        val gameId = win.tinyweb.wire.Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "telephone",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    /** Trivia night seats 2–6 — me plus the picked
     *  players, in pick order. Played live in the lobby. */
    fun setOutTrivia(opponents: List<NodeUser>) = runSetOut("Trivia night") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = identity() ?: return@runSetOut
        val gameId = win.tinyweb.wire.Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "trivia",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    fun postTriviaAnswer(game: win.tinyweb.wire.FoldedGame, choice: Int) = run {
        val t = game.trivia ?: return@run
        if (t.isOver) return@run
        postGameRecord(game, "move", win.tinyweb.wire.Trivia.encodeAnswer(t.round, choice))
        refreshGamesInternal()
    }

    fun postTriviaClose(game: win.tinyweb.wire.FoldedGame) = run {
        val t = game.trivia ?: return@run
        if (t.isOver) return@run
        postGameRecord(game, "move", win.tinyweb.wire.Trivia.encodeClose(t.round))
        refreshGamesInternal()
    }

    // MARK: - Yahtzee

    /** Yahtzee seats 2–6 — me plus the picked players,
     *  in pick order. Dice arrive in the records; this
     *  phone only claims rolls and categories. */
    fun setOutYahtzee(opponents: List<NodeUser>) = runSetOut("Yahtzee") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = identity() ?: return@runSetOut
        val gameId = win.tinyweb.wire.Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = win.tinyweb.wire.Yahtzee.GAME_KIND,
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    fun rollYahtzee(game: win.tinyweb.wire.FoldedGame, dice: List<Int>, holdMask: Int) = run {
        val y = game.yahtzee ?: return@run
        if (y.status != win.tinyweb.wire.YahtzeeStatus.PLAYING) return@run
        val payload = win.tinyweb.wire.Yahtzee.encodeRoll(dice, holdMask) ?: return@run
        postGameRecord(game, "move", payload)
        refreshGamesInternal()
    }

    fun scoreYahtzee(game: win.tinyweb.wire.FoldedGame, category: Int) = run {
        val y = game.yahtzee ?: return@run
        if (y.status != win.tinyweb.wire.YahtzeeStatus.PLAYING) return@run
        val payload = win.tinyweb.wire.Yahtzee.encodeScore(category) ?: return@run
        postGameRecord(game, "move", payload)
        refreshGamesInternal()
    }

    /** The prompt games seat 3–6 — me plus the picked
     *  players, in pick order. Played live in the lobby. */
    fun setOutPromptGame(kind: String, opponents: List<NodeUser>) = runSetOut(gameKindTitle(kind)) {
        if (opponents.size + 1 < win.tinyweb.wire.PromptGame.MIN_PLAYERS) return@runSetOut
        if (opponents.size + 1 > win.tinyweb.wire.PromptGame.MAX_PLAYERS) return@runSetOut
        val id = identity() ?: return@runSetOut
        val gameId = win.tinyweb.wire.Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = kind,
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    /** Upload the canvas to the blob store, then post the
     *  drawing record naming it. */
    fun postPromptDrawing(game: win.tinyweb.wire.FoldedGame, png: ByteArray) = run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        val id = identity() ?: return@run
        val blobId = Hex.encode(win.tinyweb.wire.Crypto.sha256(png))
        client().putBlob(id, blobId, png)
        postGameRecord(game, "move", win.tinyweb.wire.PromptGame.encodeDrawing(pg.turn, Hex.decode(blobId)))
        refreshGamesInternal()
    }

    fun postPromptGuess(game: win.tinyweb.wire.FoldedGame, text: String) = run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        postGameRecord(game, "move", win.tinyweb.wire.PromptGame.encodeGuess(pg.turn, text))
        refreshGamesInternal()
    }

    fun postPromptGiveUp(game: win.tinyweb.wire.FoldedGame) = run {
        val pg = game.promptGame ?: return@run
        if (pg.isOver) return@run
        postGameRecord(game, "move", win.tinyweb.wire.PromptGame.encodeGiveUp(pg.turn))
        refreshGamesInternal()
    }

    /** Start a family cup: the setout names the bracket
     *  kind in its payload and the seeds in its players
     *  (me first, then the picks in pick order). */
    fun setOutTournament(bracketKind: String, opponents: List<NodeUser>) = runSetOut("Tournament") {
        if (opponents.size + 1 < 2) return@runSetOut
        if (opponents.size + 1 > 6) return@runSetOut
        val id = identity() ?: return@runSetOut
        val gameId = win.tinyweb.wire.Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = "tournament",
            players = listOf(id.memberPubkey) + opponents.map { Hex.decode(it.pubkeyHex) },
            payload = bracketKind.toByteArray(Charsets.UTF_8),
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    fun postTelephonePhrase(game: win.tinyweb.wire.FoldedGame, text: String) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Telephone.encodePhrase(text))
        refreshGamesInternal()
    }

    /** Upload the drawing to the blob store, then post the
     *  entry naming it — pages are PNGs on the box. */
    fun postTelephoneDrawing(game: win.tinyweb.wire.FoldedGame, png: ByteArray) = run {
        val id = identity() ?: return@run
        val blobId = Hex.encode(win.tinyweb.wire.Crypto.sha256(png))
        client().putBlob(id, blobId, png)
        postGameRecord(game, "move", win.tinyweb.wire.Telephone.encodeDrawing(Hex.decode(blobId)))
        refreshGamesInternal()
    }

    suspend fun fetchTelephoneDrawing(blobIdHex: String): ByteArray? {
        val id = identity() ?: return null
        return try {
            client().getBlob(id, blobIdHex)
        } catch (e: Exception) {
            null
        }
    }

    /** Callback form of the drawing fetch, for composables. */
    fun loadTelephoneDrawing(blobIdHex: String, onLoaded: (ByteArray?) -> Unit) = run {
        val id = identity() ?: return@run
        val bytes = try {
            client().getBlob(id, blobIdHex)
        } catch (e: Exception) {
            null
        }
        onLoaded(bytes)
    }

    // ---- Crazy Eights salts and automatic reveals ----

    private fun eightsPrefs() =
        app.getSharedPreferences(FamilyStateManifest.EIGHTS_PREFS, android.content.Context.MODE_PRIVATE)

    /** The salt lives only on this phone, under the owning family
     *  and game id (manifest key), until it is revealed. A
     *  pre-manifest global key is adopted into the owner-keyed name
     *  on this read and deleted. */
    fun crazySalt(gameIdHex: String): ByteArray? {
        val familyId = family()?.id ?: return null
        val hex = FamilyStateManifest.namespacedOrAdoptLegacy(
            eightsPrefs(),
            FamilyStateManifest.crazySaltKey(familyId, gameIdHex),
            FamilyStateManifest.legacyCrazySaltKey(gameIdHex),
        ) ?: return null
        return Hex.decode(hex)
    }

    /** Lock in a fresh salt: store it locally, then post
     *  its commitment hash. The salt itself stays secret
     *  until both sides are locked in. */
    fun commitCrazyEights(game: win.tinyweb.wire.FoldedGame) = run {
        val id = identity() ?: return@run
        val salt = ByteArray(32) { kotlin.random.Random.nextInt(0, 256).toByte() }
        eightsPrefs().edit().putString(FamilyStateManifest.crazySaltKey(id.memberHex(), game.gameIdHex), Hex.encode(salt)).apply()
        val hash = win.tinyweb.wire.CrazyEights.saltCommitment(
            Hex.decode(game.gameIdHex), id.memberPubkey, salt,
        )
        postGameRecord(game, "move", win.tinyweb.wire.CrazyEights.encodeCommit(hash))
        refreshGamesInternal()
    }

    fun playCrazyCard(game: win.tinyweb.wire.FoldedGame, card: Int, declaredSuit: Int?) = run {
        postGameRecord(game, "move", win.tinyweb.wire.CrazyEights.encodePlay(card, declaredSuit))
        refreshGamesInternal()
    }

    fun drawCrazyCard(game: win.tinyweb.wire.FoldedGame) = run {
        postGameRecord(game, "move", win.tinyweb.wire.CrazyEights.encodeDraw())
        refreshGamesInternal()
    }

    fun passCrazy(game: win.tinyweb.wire.FoldedGame) = run {
        postGameRecord(game, "move", win.tinyweb.wire.CrazyEights.encodePass())
        refreshGamesInternal()
    }

    /**
     * Once both salts are locked in, revealing mine is
     * safe — neither side can change theirs anymore — so
     * the phone posts the reveal on its own during the
     * game refresh. Returns true when it posted, so the
     * caller leaves the finish record for the next refresh.
     */
    private suspend fun maybeCrazyEightsDuties(game: win.tinyweb.wire.FoldedGame): Boolean {
        val ce = game.crazyEights ?: return false
        val meHex = identity()?.memberHex() ?: return false
        val mySeat = game.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
        if (mySeat < 0) return false
        if (ce.commits[0] == null || ce.commits[1] == null) return false
        if (ce.salts[mySeat] != null) return false
        val salt = crazySalt(game.gameIdHex) ?: return false
        postGameRecord(game, "move", win.tinyweb.wire.CrazyEights.encodeReveal(salt))
        return true
    }


    private fun setOut(gameKind: String, opponent: NodeUser) = runSetOut(gameKindTitle(gameKind)) {
        val id = identity() ?: return@runSetOut
        // One live match per kind against the same player:
        // if one is already on the table, go back to it
        // instead of setting out a second one.
        refreshGamesInternal()
        val meHex = Hex.encode(id.memberPubkey)
        val existing = _state.value.games.firstOrNull {
            !it.finished && it.gameKind == gameKind && it.players.size == 2 &&
                it.players.map { p -> p.lowercase() }.toSet() ==
                    setOf(meHex.lowercase(), opponent.pubkeyHex.lowercase())
        }
        if (existing != null) {
            _state.update { it.copy(openGameIdHex = existing.gameIdHex, screen = Screen.GAME_MATCH) }
            startGamePolling()
            return@runSetOut
        }
        val gameId = Crypto.randomBytes(16)
        val record = GameRecord(
            gameId = gameId,
            seq = 0L,
            kind = "setout",
            gameKind = gameKind,
            players = listOf(id.memberPubkey, Hex.decode(opponent.pubkeyHex)),
            createdAt = System.currentTimeMillis() / 1000,
        )
        client().submitContent(id, Games.buildRecordEnvelope(id, record))
        _state.update { it.copy(openGameIdHex = Hex.encode(gameId), screen = Screen.GAME_MATCH) }
        startGamePolling()
        refreshGamesInternal()
    }

    fun makeGameMove(game: win.tinyweb.wire.FoldedGame, path: List<Int>) = run {
        postGameRecord(game, "move", Checkers.encodeMove(path))
        refreshGamesInternal()
    }

    fun makeChessMove(game: win.tinyweb.wire.FoldedGame, move: win.tinyweb.wire.Chess.Move) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Chess.encodeMove(move))
        refreshGamesInternal()
    }

    fun makeConnectFourMove(game: win.tinyweb.wire.FoldedGame, column: Int) = run {
        postGameRecord(game, "move", win.tinyweb.wire.ConnectFour.encodeMove(column))
        refreshGamesInternal()
    }

    fun makeDominoMove(game: win.tinyweb.wire.FoldedGame, move: win.tinyweb.wire.Dominoes.Move) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Dominoes.encodeMove(move))
        refreshGamesInternal()
    }

    fun makeBackgammonMove(game: win.tinyweb.wire.FoldedGame, move: win.tinyweb.wire.Backgammon.Move) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Backgammon.encodeMove(move))
        refreshGamesInternal()
    }

    fun endBackgammonTurn(game: win.tinyweb.wire.FoldedGame) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Backgammon.encodeEndTurn())
        refreshGamesInternal()
    }

    fun postBattleshipAction(game: win.tinyweb.wire.FoldedGame, payload: ByteArray) = run {
        postGameRecord(game, "move", payload)
        refreshGamesInternal()
    }

    // ---- Battleship local fleets and automatic answers ----

    private fun battleshipPrefs() =
        app.getSharedPreferences(FamilyStateManifest.BATTLESHIP_PREFS, android.content.Context.MODE_PRIVATE)

    /** The fleet and salt live only on this phone, under the owning
     *  family and game id (manifest keys), until the end-of-game
     *  reveal. Pre-manifest global keys are adopted on this read. */
    fun battleshipLocalFleet(gameIdHex: String): Pair<ByteArray, List<win.tinyweb.wire.Battleship.Ship>>? {
        val familyId = family()?.id ?: return null
        val prefs = battleshipPrefs()
        val saltHex = FamilyStateManifest.namespacedOrAdoptLegacy(
            prefs,
            FamilyStateManifest.battleshipSaltKey(familyId, gameIdHex),
            FamilyStateManifest.legacyBattleshipSaltKey(gameIdHex),
        ) ?: return null
        val fleetHex = FamilyStateManifest.namespacedOrAdoptLegacy(
            prefs,
            FamilyStateManifest.battleshipFleetKey(familyId, gameIdHex),
            FamilyStateManifest.legacyBattleshipFleetKey(gameIdHex),
        ) ?: return null
        val fleet = win.tinyweb.wire.Battleship.decodeFleet(Hex.decode(fleetHex)) ?: return null
        return Hex.decode(saltHex) to fleet
    }

    fun saveBattleshipLocal(
        gameIdHex: String,
        salt: ByteArray,
        fleet: List<win.tinyweb.wire.Battleship.Ship>,
    ) {
        val familyId = family()?.id ?: return
        battleshipPrefs().edit()
            .putString(FamilyStateManifest.battleshipSaltKey(familyId, gameIdHex), Hex.encode(salt))
            .putString(FamilyStateManifest.battleshipFleetKey(familyId, gameIdHex), Hex.encode(win.tinyweb.wire.Battleship.fleetBytes(fleet)))
            .apply()
    }

    /** Commit the drafted fleet: store it locally, then post
     *  the commitment hash as a game action. */
    fun commitBattleship(
        game: win.tinyweb.wire.FoldedGame,
        salt: ByteArray,
        fleet: List<win.tinyweb.wire.Battleship.Ship>,
    ) = run {
        val id = identity() ?: return@run
        saveBattleshipLocal(game.gameIdHex, salt, fleet)
        val hash = win.tinyweb.wire.Battleship.commitment(
            Hex.decode(game.gameIdHex), id.memberPubkey, salt, fleet,
        )
        postGameRecord(game, "move", win.tinyweb.wire.Battleship.encodeCommit(hash))
        refreshGamesInternal()
    }

    fun shootBattleship(game: win.tinyweb.wire.FoldedGame, cell: Int) = run {
        postGameRecord(game, "move", win.tinyweb.wire.Battleship.encodeShot(cell))
        refreshGamesInternal()
    }

    /**
     * When a shot is waiting on me, my phone answers it
     * truthfully from the local fleet — by construction it
     * cannot lie, and the reveal would catch it if it did.
     * When the game is decided, my phone reveals its fleet
     * so the answers can be checked. Returns true when it
     * posted a record — the caller then leaves the finish
     * record for the next refresh, so two posts never spend
     * the same seq.
     */
    private suspend fun maybeBattleshipDuties(game: win.tinyweb.wire.FoldedGame): Boolean {
        val bs = game.battleship ?: return false
        val meHex = identity()?.memberHex() ?: return false
        val mySeat = game.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
        if (mySeat < 0) return false
        val local = battleshipLocalFleet(game.gameIdHex) ?: return false
        val pending = bs.pendingShot
        if (pending != null && pending.first != mySeat) {
            val priorHits = bs.shotsBy[pending.first]
                .filter { (it.result ?: 0) > 0 }
                .map { it.cell }
                .toSet()
            val truth = win.tinyweb.wire.Battleship.trueResult(local.second, pending.second.cell, priorHits)
            postGameRecord(
                game, "move",
                win.tinyweb.wire.Battleship.encodeAnswer(pending.second.cell, truth.first, truth.second),
            )
            return true
        }
        val decided = game.finished || game.decidedWinnerHex != null
        if (decided && bs.commits[mySeat] != null && bs.reveals[mySeat] == null) {
            postGameRecord(
                game, "move",
                win.tinyweb.wire.Battleship.encodeReveal(local.first, local.second),
            )
            return true
        }
        return false
    }


    fun resignGame(game: win.tinyweb.wire.FoldedGame) = run {
        postGameRecord(game, "resign", ByteArray(0))
        refreshGamesInternal()
    }

    fun sendGameChat(gameIdHex: String, text: String) = run {
        val id = identity() ?: return@run
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@run
        val chat = GameChat(
            gameId = Hex.decode(gameIdHex),
            chatId = Crypto.randomBytes(16),
            createdAt = System.currentTimeMillis() / 1000,
            text = trimmed,
        )
        client().submitContent(id, Games.buildChatEnvelope(id, chat))
        refreshGamesInternal()
    }

    fun openKitchen() {
        _state.update { it.copy(screen = Screen.KITCHEN) }; loadEvents()
        if (!isClan()) { loadChores(); loadLocations() }
    }
    fun openSettings() {
        if (isClan()) return
        _state.update { it.copy(screen = Screen.SETTINGS) }; loadHouse(); loadSyncStatus(); loadPeoplePermissions()
    }

    fun loadSyncStatus() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client().syncStatus(id) }
                _state.update { it.copy(syncStatus = status, syncStatusError = null) }
            } catch (e: Exception) {
                _state.update { it.copy(syncStatus = null, syncStatusError = "Couldn't reach the box to check sync.") }
            }
        }
    }
    fun openFrontDoor() {
        _state.update { it.copy(screen = Screen.FRONT_DOOR) }
        loadHouse()
        if (isClan()) loadNeighborhoodMembers()
    }
    fun goHouse() { stopTvPolling(); stopGamePolling(); _state.update { it.copy(screen = Screen.HOUSE, replyTo = null) }; loadHouse() }

    /**
     * One system-back press, routed by [backActionFor] through the same
     * transitions the on-screen back/close buttons use. [BackAction.Exit]
     * and [BackAction.Ignore] do nothing here: Exit leaves the press to
     * the system (the activity finishes), and Ignore swallows it.
     */
    fun onSystemBack() {
        when (backActionFor(_state.value)) {
            BackAction.Exit, BackAction.Ignore -> Unit
            BackAction.GoHouse -> goHouse()
            BackAction.OpenLivingRoom -> openLivingRoom()
            BackAction.OpenKitchen -> openKitchen()
            BackAction.OpenGameRoom -> backToGameRoom()
            BackAction.CloseTvPlayer -> closeTvPlayer()
            BackAction.CloseScanner -> closeScanner()
            BackAction.AbandonJoin -> abandonJoin()
            BackAction.ClearEntryRoute -> clearEntryRoute()
            BackAction.OpenSettings -> goSettings()
            BackAction.OpenPerson -> backToPerson()
            BackAction.OpenMonitoringMember -> backToMonitoringMember()
            BackAction.OpenPhotoWall -> backToPhotoWall()
            BackAction.OpenStreet -> openStreet()
            BackAction.LeaveNeighborhood -> leaveNeighborhood()
        }
    }

    private fun markEntered(key: String) {
        val fam = family() ?: return
        fam.lastEntered[key.lowercase()] = System.currentTimeMillis() / 1000
        _state.update { it.copy(badges = it.badges - key.lowercase()) }; persist()
    }

    // ---- Chat (1:1 + group), reactions, replies ----

    fun openDirectChat(partner: NodeUser) {
        markEntered(partner.pubkeyHex)
        _state.update { it.copy(chatPartner = partner, chatGroup = null, chatTitle = partner.username, chatContext = ThreadIds.dmContext(partner.pubkeyHex), screen = Screen.CHAT, replyTo = null) }
        loadChat()
    }

    /** Opens a direct thread from a conversations() row (partner member hex). */
    fun openDirectChatByHex(partnerHex: String) {
        val partner = memberForDirectChat(_state.value.members, partnerHex)
        if (partner == null) {
            _state.update {
                it.copy(notice = "Couldn't open that chat — refresh the family list and try again.")
            }
            return
        }
        openDirectChat(partner)
    }

    fun openGroupChat(group: NodeGroup) {
        markEntered(group.groupIdHex)
        _state.update { it.copy(chatGroup = group, chatPartner = null, chatTitle = group.name, chatContext = ThreadIds.groupContext(group.groupIdHex), screen = Screen.CHAT, replyTo = null) }
        loadChat()
        refreshGroupCallNotes()
    }

    /** Live copy of a group from the refreshed list (iOS currentGroup), falling back to the copy held. */
    fun currentGroup(group: NodeGroup): NodeGroup =
        _state.value.groups.firstOrNull { it.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } ?: group

    /**
     * Adds an enrolled member to a group (any member may; the box is the
     * gate). Refreshes the group list and the open conversation the way
     * group creation in loadHouse does; failures land in plain words.
     */
    fun addGroupMember(group: NodeGroup, memberHex: String) = run {
        val id = identity() ?: return@run
        val updated = client().addGroupMember(id, group.groupIdHex, memberHex)
        refreshGroupsAfterMembership(id, updated)
        _state.update { it.copy(notice = "Added to ${updated.name}.") }
    }

    /**
     * Removes a member from a group. Removing yourself is leaving: the
     * conversation closes and the chat list (Living Room) comes back.
     */
    fun removeGroupMember(group: NodeGroup, memberHex: String) = run {
        val id = identity() ?: return@run
        val leaving = memberHex.equals(id.memberHex(), ignoreCase = true)
        val updated = client().removeGroupMember(id, group.groupIdHex, memberHex)
        if (leaving) {
            val fresh = try { client().groups(id) } catch (e: Exception) { _state.value.groups.filter { !it.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } }
            val bulletin = fresh.firstOrNull { it.groupIdHex.equals(_state.value.bulletin?.groupIdHex, ignoreCase = true) } ?: _state.value.bulletin
            _state.update { leftGroupState(it, fresh, bulletin).copy(notice = "You left ${group.name}.") }
        } else {
            refreshGroupsAfterMembership(id, updated)
            _state.update { it.copy(notice = "Removed from ${updated.name}.") }
        }
    }

    /** Reloads the group list after a membership change and reopens the refreshed conversation. */
    private suspend fun refreshGroupsAfterMembership(id: Identity, updated: NodeGroup) {
        val fresh = try { client().groups(id) } catch (e: Exception) { listOf(updated) }
        val groups = if (fresh.any { it.groupIdHex.equals(updated.groupIdHex, ignoreCase = true) }) fresh else fresh + updated
        val bulletin = groups.firstOrNull { it.groupIdHex.equals(_state.value.bulletin?.groupIdHex, ignoreCase = true) } ?: _state.value.bulletin
        val open = groups.firstOrNull { it.groupIdHex.equals(updated.groupIdHex, ignoreCase = true) } ?: updated
        _state.update {
            it.copy(
                groups = groups, bulletin = bulletin,
                chatGroup = if (it.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) open else it.chatGroup,
                chatTitle = if (it.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) open.name else it.chatTitle,
            )
        }
        if (_state.value.chatGroup?.groupIdHex?.equals(open.groupIdHex, ignoreCase = true) == true) loadChatInternal()
    }

    fun setReply(line: ChatLine?) = _state.update { it.copy(replyTo = line) }

    fun loadChat() = run { loadChatInternal() }

    /**
     * Chat auto-refresh (William, Nov 20, 2026): reload the
     * open thread quietly - no busy flag, so typing and the
     * Send button never flicker while it polls, and a failed
     * poll stays silent until the next one.
     */
    fun pollChat() {
        scope.launch {
            try { withContext(Dispatchers.IO) { loadChatInternal() } } catch (e: Exception) { }
        }
    }

    private suspend fun loadChatInternal() {
        val id = identity() ?: return; val s = _state.value; val c = client()
        val raw: List<TinyMessage>
        val group = s.chatGroup
        if (group != null) {
            // Accept pending shares, then filter recent by group.
            try {
                for (f in c.contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_KEY_SHARE, 200)) groupSessions.acceptShare(f.envelope)
            } catch (e: Exception) { }
            raw = c.recentMessages(id, id.memberHex(), 100).filter { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(group.groupIdHex, true) }
        } else {
            val partner = s.chatPartner ?: return
            raw = c.conversation(id, id.memberHex(), partner.pubkeyHex).filter { it.sessionId.isEmpty() }
        }
        val sorted = raw.sortedWith(compareBy({ it.header.timestamp }, { it.messageIndex }))
        val tsToItemId = sorted.associate { it.header.timestamp to ThreadIds.itemId(it) }
        val names = _state.value.members.associate { it.pubkeyHex.lowercase() to it.username }
        val byId = mutableMapOf<String, ChatLine>()
        val lines = sorted.map { msg ->
            val mine = msg.header.senderPubkey.contentEquals(id.memberPubkey)
            val line = if (group != null) {
                val groupIdBytes = Hex.decode(group.groupIdHex)
                val payload: GroupMessagePayload? = groupSessions.decryptPayload(msg)
                    ?: if (mine) family()?.ownTexts?.get(ThreadIds.itemId(msg))?.let {
                        GroupMessagePayload(it, groupIdBytes)
                    } else null
                val legacy = payload?.text?.let { PayloadV2.parse(it) }
                val displayText = legacy?.text ?: payload?.text
                val replyToId = when {
                    (payload?.replyToTimestamp ?: 0L) > 0L -> tsToItemId[payload!!.replyToTimestamp]
                    else -> legacy?.replyTo
                }
                val mediaRefHex = payload?.mediaRef?.takeIf { it.isNotEmpty() }?.let { Hex.encode(it) }
                ChatLine(
                    id = ThreadIds.itemId(msg), text = displayText, mine = mine,
                    senderName = if (mine) "You" else names[Hex.encode(msg.header.senderPubkey).lowercase()] ?: Hex.encode(msg.header.senderPubkey).take(8),
                    timestamp = msg.header.timestamp, undecryptable = payload == null,
                    replyToId = replyToId, mediaRefHex = mediaRefHex,
                )
            } else {
                // Media payloads are DirectMessage protobuf (caption
                // + media_ref); legacy payloads are PayloadV2 text.
                val decoded = Chat.decodeDirect(msg, id)
                ChatLine(
                    id = ThreadIds.itemId(msg), text = decoded.text, mine = mine,
                    senderName = if (mine) "You" else names[Hex.encode(msg.header.senderPubkey).lowercase()] ?: Hex.encode(msg.header.senderPubkey).take(8),
                    timestamp = msg.header.timestamp, undecryptable = decoded.text == null && decoded.mediaRef == null,
                    replyToId = decoded.replyTo,
                    mediaRefHex = decoded.mediaRef?.let { Hex.encode(it) },
                )
            }
            byId[line.id] = line; line
        }.map { line -> line.copy(replyPreview = line.replyToId?.let { byId[it]?.let { q -> "${q.senderName}: ${q.text?.take(60) ?: "…"}" } }) }
        // Reactions for this context.
        val badgesByTarget = mutableMapOf<String, MutableList<ReactionBadge>>()
        try {
            val rows = c.reactions(id, s.chatContext).filter { !it.removed }
            for ((target, rs) in rows.groupBy { it.targetId }) {
                badgesByTarget[target] = rs.groupBy { it.emoji }.map { (emoji, rs2) ->
                    ReactionBadge(emoji, rs2.size, rs2.any { it.actorHex.equals(id.memberHex(), true) }, rs2.map { it.actorHex })
                }.toMutableList()
            }
        } catch (e: Exception) { }
        _state.update { it.copy(chatLines = lines.map { l -> l.copy(reactions = badgesByTarget[l.id] ?: emptyList()) }) }
    }

    /**
     * Own sender session for a group send: fetch B4 distribution first (iOS
     * `ensureSession` order), refuse an empty audience, then create the
     * session and distribute shares.
     */
    private fun ensureOwnGroupSessionForSend(
        gs: GroupSessions,
        c: NodeClient,
        id: Identity,
        groupIdHex: String,
    ): SenderSession {
        gs.ownSession(groupIdHex)?.let { return it }
        val recipients = Chat.fetchGroupShareRecipientsForNewSession(c, id, groupIdHex)
        val groupIdBytes = Hex.decode(groupIdHex)
        val now = System.currentTimeMillis() / 1000
        val (created, root) = gs.createOwn(groupIdBytes)
        val shareWarnings = Chat.distributeSessionShares(
            id, recipients, groupIdBytes, created.sessionId, root, now,
        ) { env -> c.submitContent(id, env) }
        for (warning in shareWarnings) android.util.Log.w("TinyWeb", warning)
        return created
    }

    fun sendMessage(text: String) {
        val id = identity() ?: return; val trimmed = text.trim(); if (trimmed.isEmpty()) return
        val s = _state.value; val replyId = s.replyTo?.id; val payload = PayloadV2.encode(trimmed, replyId)
        run {
            val c = client(); val now = System.currentTimeMillis() / 1000
            val group = s.chatGroup
            if (group != null) {
                try {
                    val gs = groupSessions
                    val session = ensureOwnGroupSessionForSend(gs, c, id, group.groupIdHex)
                    val replyTs = s.replyTo?.timestamp ?: 0L
                    val groupIdBytes = Hex.decode(group.groupIdHex)
                    val msg = Chat.buildSessionMessage(
                        id, session, group.membersHex.map { Hex.decode(it) }, trimmed, now,
                        replyToTimestamp = replyTs,
                    )
                    gs.rememberPayload(msg, GroupMessagePayload(trimmed, groupIdBytes, replyToTimestamp = replyTs))
                    family()?.ownTexts?.put(ThreadIds.itemId(msg), trimmed)
                    c.submitMessage(id, msg); persist()
                    _state.update { it.copy(replyTo = null) }
                    loadChatInternal()
                } catch (e: FamilyStoreOpenException) {
                    // Store-open failures block the app; they are never a
                    // per-message error over an assumed empty store.
                    enterStoreFatal(e)
                } catch (e: Exception) {
                    android.util.Log.e("TinyWeb", "group message send failed: ${HumanError.detail(e)}", e)
                    _state.update { it.copy(error = HumanError.forThrowable(e)) }
                }
            } else {
                val partner = s.chatPartner ?: return@run
                c.submitMessage(id, Chat.buildDirectMessage(id, Hex.decode(partner.pubkeyHex), payload, now))
                _state.update { it.copy(replyTo = null) }
                loadChatInternal()
            }
        }
    }

    // ---- Chat media (direct threads only; bench order: prepare ->
    // encrypt -> announce (165) -> PUT -> message with media_ref) ----

    /** Decrypted chat-media bytes in memory only, keyed by owning
     *  family id + blob id hex (FamilyStateManifest.chatMediaCacheKey). */
    private val chatMediaCache = mutableMapOf<String, ByteArray>()

    fun chatMediaResolution(blobIdHex: String): ChatMediaResolutionUi =
        _state.value.chatMediaByBlob[blobIdHex.lowercase()] ?: ChatMediaResolutionUi(ChatMediaState.PENDING)

    /** A pick that could not even be loaded: visible, and nothing was sent (iOS wording). */
    fun noteChatAttachmentLoadFailed() {
        _state.update { it.copy(error = "That photo or video couldn't be loaded. It was not sent.") }
    }

    /**
     * Sends one picked photo/video in the open direct thread. A refused
     * pick (type/size/duration) surfaces a visible reason and sends
     * nothing — never a silent drop. [onSent] runs only after the
     * message landed, so the composer keeps its caption on failure.
     */
    fun sendDirectMedia(
        mediaData: ByteArray, mimeType: String, filename: String,
        caption: String, videoDurationSeconds: Double? = null,
        onSent: () -> Unit = {},
    ) {
        val id = identity() ?: return
        val partner = _state.value.chatPartner ?: return
        if (_state.value.isSendingChatMedia) return
        _state.update { it.copy(isSendingChatMedia = true, error = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val kind = ChatMedia.validate(mimeType, mediaData.size)
                    val prepared: ByteArray = if (kind == "photo") {
                        try {
                            PhotoWallImagePrep.prepareJPEG(mediaData)
                        } catch (e: PhotoWallImagePrep.PrepException) {
                            throw ChatMediaError.UndecodablePhoto()
                        }
                    } else {
                        if (videoDurationSeconds != null && videoDurationSeconds.isFinite() &&
                            videoDurationSeconds > ChatMedia.MAX_VIDEO_SECONDS.toDouble()
                        ) {
                            throw ChatMediaError.VideoTooLong(
                                kotlin.math.round(videoDurationSeconds).toInt(), ChatMedia.MAX_VIDEO_SECONDS,
                            )
                        }
                        mediaData
                    }
                    ChatMedia.assertCiphertextWithinCap(
                        kind, prepared.size + ChatMedia.BLOB_NONCE_BYTES + ChatMedia.SECRETBOX_MAC_BYTES,
                    )
                    val encrypted = ChatMedia.encryptBlob(prepared)
                    ChatMedia.assertCiphertextWithinCap(kind, encrypted.blobBytes.size)
                    val partnerPubkey = Hex.decode(partner.pubkeyHex)
                    val wrapRecipients = mutableListOf(partnerPubkey)
                    if (!partnerPubkey.contentEquals(id.memberPubkey)) wrapRecipients.add(id.memberPubkey)
                    val wraps = ChatMedia.wrapBlobKey(encrypted.blobKey, wrapRecipients)
                    val now = System.currentTimeMillis() / 1000
                    val envelope = ChatMedia.buildAnnouncementEnvelope(
                        encrypted.blobId, encrypted.blobBytes.size, kind, filename, wraps, id, now,
                    )
                    val c = client()
                    c.submitContent(id, envelope)
                    c.putBlob(id, Hex.encode(encrypted.blobId), encrypted.blobBytes)
                    val message = Chat.buildDirectMessageWithMedia(
                        id, partnerPubkey, caption.trim(), encrypted.blobId, System.currentTimeMillis() / 1000,
                    )
                    c.submitMessage(id, message)
                }
                loadChatInternal()
                onSent()
            } catch (e: ChatMediaError) {
                android.util.Log.e("TinyWebChatMedia", "chat media send refused: ${e.plainMessage}", e)
                _state.update { it.copy(error = e.plainMessage) }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebChatMedia", "chat media send failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(error = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(isSendingChatMedia = false) }
            }
        }
    }

    /** Sends photo/video in the open group thread (GroupMessage field 3 media_ref). */
    fun sendGroupMedia(
        mediaData: ByteArray, mimeType: String, filename: String,
        caption: String, videoDurationSeconds: Double? = null,
        onSent: () -> Unit = {},
    ) {
        val id = identity() ?: return
        val group = _state.value.chatGroup ?: return
        if (_state.value.isSendingChatMedia) return
        _state.update { it.copy(isSendingChatMedia = true, error = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val kind = ChatMedia.validate(mimeType, mediaData.size)
                    val prepared: ByteArray = if (kind == "photo") {
                        try {
                            PhotoWallImagePrep.prepareJPEG(mediaData)
                        } catch (e: PhotoWallImagePrep.PrepException) {
                            throw ChatMediaError.UndecodablePhoto()
                        }
                    } else {
                        if (videoDurationSeconds != null && videoDurationSeconds.isFinite() &&
                            videoDurationSeconds > ChatMedia.MAX_VIDEO_SECONDS.toDouble()
                        ) {
                            throw ChatMediaError.VideoTooLong(
                                kotlin.math.round(videoDurationSeconds).toInt(), ChatMedia.MAX_VIDEO_SECONDS,
                            )
                        }
                        mediaData
                    }
                    ChatMedia.assertCiphertextWithinCap(
                        kind, prepared.size + ChatMedia.BLOB_NONCE_BYTES + ChatMedia.SECRETBOX_MAC_BYTES,
                    )
                    val encrypted = ChatMedia.encryptBlob(prepared)
                    ChatMedia.assertCiphertextWithinCap(kind, encrypted.blobBytes.size)
                    val wrapRecipients = group.membersHex.map { Hex.decode(it) }
                    val wraps = ChatMedia.wrapBlobKey(encrypted.blobKey, wrapRecipients)
                    val now = System.currentTimeMillis() / 1000
                    val envelope = ChatMedia.buildAnnouncementEnvelope(
                        encrypted.blobId, encrypted.blobBytes.size, kind, filename, wraps, id, now,
                    )
                    val c = client()
                    c.submitContent(id, envelope)
                    c.putBlob(id, Hex.encode(encrypted.blobId), encrypted.blobBytes)
                    val gs = groupSessions
                    val session = ensureOwnGroupSessionForSend(gs, c, id, group.groupIdHex)
                    val replyTs = _state.value.replyTo?.timestamp ?: 0L
                    val groupIdBytes = Hex.decode(group.groupIdHex)
                    val trimmed = caption.trim()
                    val msg = Chat.buildSessionMessage(
                        id, session, wrapRecipients, trimmed, now,
                        mediaRef = encrypted.blobId, replyToTimestamp = replyTs,
                    )
                    gs.rememberPayload(
                        msg, GroupMessagePayload(trimmed, groupIdBytes, encrypted.blobId, replyTs),
                    )
                    family()?.ownTexts?.put(ThreadIds.itemId(msg), trimmed)
                    c.submitMessage(id, msg)
                    persist()
                }
                _state.update { it.copy(replyTo = null) }
                loadChatInternal()
                onSent()
            } catch (e: ChatMediaError) {
                android.util.Log.e("TinyWebChatMedia", "group chat media send refused: ${e.plainMessage}", e)
                _state.update { it.copy(error = e.plainMessage) }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebChatMedia", "group chat media send failed: ${HumanError.detail(e)}", e)
                _state.update { it.copy(error = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(isSendingChatMedia = false) }
            }
        }
    }

    /** Fetches + decrypts one message's blob into one of the four bench states. Cached successes are not refetched. */
    fun resolveChatMedia(blobIdHex: String) {
        val blobId = blobIdHex.lowercase()
        val id = identity() ?: return
        val familyId = id.memberHex()
        val cacheKey = FamilyStateManifest.chatMediaCacheKey(familyId, blobId)
        if (chatMediaCache.containsKey(cacheKey)) {
            _state.update {
                it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, it.chatMediaByBlob[blobId]?.kind)))
            }
            return
        }
        scope.launch {
            // A switch/forget mid-fetch must not repaint the old
            // family's media into the new family's chat (manifest
            // cleared the projection); the keyed byte cache keeps the
            // result under its owning family either way.
            val stillActiveFamily = { family()?.id?.equals(familyId, ignoreCase = true) == true }
            try {
                // (announcement, plaintext, pending404): a 404 fetch is the pending state, never thrown.
                val (announcement, plaintext, pending404) = withContext(Dispatchers.IO) {
                    val c = client()
                    val announcements = c.blobAnnouncements(id)
                    val ann = announcements.firstOrNull { Hex.encode(it.blobId) == blobId }
                    if (ann != null && ann.deleted) {
                        return@withContext Triple(ann, null, false)
                    }
                    val (status, bytes) = c.fetchChatBlob(id, blobId)
                    if (status == 404) {
                        return@withContext Triple(ann, null, true)
                    }
                    if (ann == null) throw ChatMediaError.NoKeyWrap()
                    if (bytes == null) throw ChatMediaError.DecryptFailed()
                    val blobKey = ChatMedia.unwrapBlobKey(ann.keyWraps, id.memberPubkey, id.memberSecret)
                    Triple(ann, ChatMedia.decryptBlob(bytes, blobKey), false)
                }
                val kind = announcement?.kind
                if (pending404) {
                    if (stillActiveFamily()) _state.update {
                        it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(
                            ChatMedia.resolveMediaState(announcement, 404, false), kind,
                        )))
                    }
                    return@launch
                }
                if (announcement != null && announcement.deleted) {
                    if (stillActiveFamily()) _state.update {
                        it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.REMOVED, announcement.kind)))
                    }
                    return@launch
                }
                if (plaintext == null) throw ChatMediaError.DecryptFailed()
                chatMediaCache[cacheKey] = plaintext
                if (kind == "video") {
                    val file = withContext(Dispatchers.IO) {
                        val ext = if ((announcement?.filename ?: "").lowercase().endsWith(".webm")) "webm" else "mp4"
                        val f = java.io.File(app.cacheDir, FamilyStateManifest.chatMediaFileName(familyId, blobId, ext))
                        if (!f.exists()) f.writeBytes(plaintext)
                        f
                    }
                    if (!stillActiveFamily()) return@launch
                    _state.update {
                        it.copy(
                            chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)),
                            chatMediaVideoUris = it.chatMediaVideoUris + (blobId to android.net.Uri.fromFile(file).toString()),
                        )
                    }
                } else {
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size)
                    if (bmp != null) {
                        if (stillActiveFamily()) _state.update {
                            it.copy(
                                chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)),
                                chatMediaImages = it.chatMediaImages + (blobId to bmp),
                            )
                        }
                    } else {
                        if (stillActiveFamily()) _state.update {
                            it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(ChatMediaState.READY, kind)))
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("TinyWebChatMedia", "chat media resolve failed blob=${blobId.take(8)}: ${HumanError.detail(e)}")
                val message = (e as? ChatMediaError)?.plainMessage ?: e.message
                if (stillActiveFamily()) _state.update {
                    it.copy(chatMediaByBlob = it.chatMediaByBlob + (blobId to ChatMediaResolutionUi(
                        ChatMedia.resolveMediaState(null, 200, true), null, message,
                    )))
                }
            }
        }
    }

    fun toggleReaction(line: ChatLine, emoji: String) {
        val id = identity() ?: return; val s = _state.value
        run {
            val existing = try { client().reactions(id, s.chatContext, line.id) } catch (e: Exception) { emptyList() }
            val mine = existing.firstOrNull { it.actorHex.equals(id.memberHex(), true) && !it.removed }
            val now = maxOf(System.currentTimeMillis() / 1000, (mine?.updatedAt ?: 0L) + 1)
            val env = if (mine != null && mine.emoji == emoji) Records.buildReactionEnvelope(id, line.id, s.chatContext, "", true, now)
                else Records.buildReactionEnvelope(id, line.id, s.chatContext, emoji, false, now)
            client().submitContent(id, env); loadChatInternal()
        }
    }

    // ---- Kitchen ----

    fun loadEvents() = run {
        val id = identity() ?: return@run
        val evs = client().events(id)
        _state.update { it.copy(events = evs) }
        loadRsvpsForEvents(id, evs)
    }

    private fun rsvpKey(eventIdHex: String): String = eventIdHex.trim().lowercase()

    /** Resolved answers (latest per member) already loaded for one event. */
    fun rsvpsForEvent(eventIdHex: String): List<NodeEventRsvp> =
        _state.value.rsvpsByEvent[rsvpKey(eventIdHex)] ?: emptyList()

    /** This phone's current answer for one event: "yes", "no", or null when there is no response yet. */
    fun myRsvpStatus(eventIdHex: String): String? =
        EventRsvps.myStatus(rsvpsForEvent(eventIdHex), identity()?.memberHex())

    /**
     * Fetches answers for one event and folds them latest-per-member.
     * A failure is recorded on that event in plain words and the
     * last good answers are kept — it never reads as an empty list.
     */
    private suspend fun loadRsvpsForEvent(id: Identity, eventIdHex: String) {
        val key = rsvpKey(eventIdHex)
        try {
            val fetched = client().eventRsvps(id, key)
            _state.update {
                it.copy(
                    rsvpsByEvent = it.rsvpsByEvent + (key to EventRsvps.resolve(fetched)),
                    rsvpErrorsByEvent = it.rsvpErrorsByEvent - key,
                )
            }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "event answers fetch failed event=${key.take(8)}: ${HumanError.detail(e)}")
            _state.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to HumanError.forThrowable(e))) }
        }
    }

    /** Refreshes answers for every loaded event, one event at a time. */
    private suspend fun loadRsvpsForEvents(id: Identity, evs: List<NodeClient.EventRow>) {
        for (event in evs) loadRsvpsForEvent(id, event.eventIdHex)
    }

    /**
     * Posts this phone's answer for one event ("yes" or "no") as a
     * newer type-180 RSVP, then reloads that event's answers so the
     * screen shows the box's answer, not just the tap. A failure is
     * recorded on that event's answer section.
     */
    fun postRsvp(eventIdHex: String, status: String) {
        val key = rsvpKey(eventIdHex)
        if (status != EventRsvps.GOING_STATUS && status != EventRsvps.NOT_GOING_STATUS) {
            _state.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to "That answer could not be sent. Please try again.")) }
            return
        }
        val id = identity() ?: return
        if (_state.value.rsvpPostingEventIds.contains(key)) return
        // Tapping your current answer again posts nothing new.
        if (myRsvpStatus(key) == status) return
        _state.update { it.copy(rsvpPostingEventIds = it.rsvpPostingEventIds + key) }
        scope.launch {
            try {
                val now = System.currentTimeMillis() / 1000
                val envelope = withContext(Dispatchers.IO) {
                    EventRsvps.buildEnvelope(id, key, status, now)
                }
                withContext(Dispatchers.IO) { client().submitEventRsvp(id, envelope) }
                loadRsvpsForEvent(id, key)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "event answer post failed event=${key.take(8)}: ${HumanError.detail(e)}")
                _state.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to HumanError.forThrowable(e))) }
            } finally {
                _state.update { it.copy(rsvpPostingEventIds = it.rsvpPostingEventIds - key) }
            }
        }
    }

    // ---- House intercom (type 179) ----

    /** Newest announcement to show at the top of the House, or null when dismissed / none. */
    fun houseAnnouncementBanner(): NodeAnnouncement? =
        houseAnnouncementBanner(_state.value.announcements, family()?.dismissedAnnouncementId)

    /** The banner author's name, from the loaded members; "Announcement" when unknown. */
    fun announcementAuthorName(announcement: NodeAnnouncement): String =
        announcementAuthorName(_state.value.members, announcement)

    fun clearIntercomNotice() = _state.update { it.copy(intercomNotice = null) }

    fun loadAnnouncements() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch { loadAnnouncementsInternal(id) }
    }

    /**
     * Mirrors iOS `loadAnnouncements`: (1) GET /announcements,
     * newest first; (2) /content/recent type 179 envelopes via
     * [Announcements.nodeAnnouncement], with the member resolved
     * from the household roster by device pubkey; (3)
     * merge. Any failure keeps the last-good list and surfaces
     * "Could not load announcements. <plain error>" as the house
     * warning in [UiState.announcementsError] (the Android
     * equivalent of iOS's refresh-step warning, following how
     * chores surface `choresError`).
     */
    private suspend fun loadAnnouncementsInternal(id: Identity) {
        var firstError: Exception? = null
        var fromEndpoint: List<NodeAnnouncement> = emptyList()
        try {
            val listed = withContext(Dispatchers.IO) { client().announcements(id) }
            fromEndpoint = listed.sortedByDescending { it.createdAt }
        } catch (e: Exception) {
            firstError = e
        }
        var fromRecent: List<NodeAnnouncement> = emptyList()
        try {
            val envelopes = withContext(Dispatchers.IO) {
                client().contentRecent(id, id.deviceHex(), ContentTypes.ANNOUNCEMENT, 20)
            }
            var roster = _state.value.householdDevices
            if (roster.isEmpty()) {
                try {
                    val devices = withContext(Dispatchers.IO) { client().householdDevices(id) }
                    roster = devices.members
                    _state.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
                } catch (e: Exception) { /* recent members stay empty when the roster cannot be read */ }
            }
            fromRecent = envelopes
                .filter { it.contentType == ContentTypes.ANNOUNCEMENT }
                .mapNotNull { Announcements.nodeAnnouncement(it.envelope) }
                .map { Announcements.withResolvedMember(it, roster) }
        } catch (e: Exception) {
            if (firstError == null) firstError = e
        }
        val error = firstError
        if (error != null) {
            android.util.Log.w("TinyWeb", "announcements fetch failed: ${HumanError.detail(error)}")
            _state.update { it.copy(announcementsError = "Could not load announcements. ${HumanError.forThrowable(error)}") }
            return
        }
        _state.update {
            it.copy(announcements = Announcements.merge(fromEndpoint, fromRecent), announcementsError = null)
        }
    }

    /** Posts one house-wide announcement (parents only on the box). */
    fun postAnnouncement(text: String, onSuccess: () -> Unit = {}) {
        val id = identity()
        val notice = announcementPostNotice(text, canPostAnnouncement(), id != null, isClan())
        if (notice != null) {
            _state.update { it.copy(intercomNotice = notice) }
            return
        }
        val identity = id ?: return
        _state.update { it.copy(intercomNotice = null) }
        val trimmed = text.trim()
        scope.launch {
            try {
                val now = System.currentTimeMillis() / 1000
                val envelope = withContext(Dispatchers.IO) {
                    Announcements.buildEnvelope(identity, trimmed, now)
                }
                withContext(Dispatchers.IO) { client().submitAnnouncement(identity, envelope) }
                updateFamily { it.copy(dismissedAnnouncementId = null) }
                _state.update { it.copy(intercomNotice = null) }
                loadAnnouncementsInternal(identity)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "announcement post failed: ${HumanError.detail(e)}")
                _state.update { it.copy(intercomNotice = HumanError.forThrowable(e)) }
            }
        }
    }

    /** Dismisses the banner: the announcement's id is kept per family on this device. */
    fun dismissHouseAnnouncement(announcement: NodeAnnouncement) {
        updateFamily { it.copy(dismissedAnnouncementId = announcement.id) }
    }

    // ---- Chore chart (Kitchen fridge; definitions 181, updates 182) ----

    /** True when this phone belongs to a household parent (founder or super user in the flat roles). */
    fun iAmHouseholdParent(): Boolean =
        Chores.isParent(identity()?.memberHex(), _state.value.familyRoles)

    /** True when this phone helps run this house (helper membership, P3/P4). */
    fun iAmHelper(): Boolean =
        isHelperMember(_state.value.familyRoles, identity()?.memberHex())

    /** True when this phone belongs to the kid a chore is assigned to. */
    fun isMyChore(chore: NodeChore): Boolean =
        Chores.isMyChore(chore, identity()?.memberHex())

    /** The assigned kid's name, from the loaded family members. */
    fun choreKidName(chore: NodeChore): String =
        _state.value.members.firstOrNull { it.pubkeyHex.lowercase() == chore.kidPubkey.lowercase() }?.username
            ?: "Family member"

    fun clearChoreNotice() = _state.update { it.copy(choreNotice = null) }

    /**
     * Fetches `GET /chores` (and the flat roles that gate the parent
     * controls). A failure keeps the last-good chart and records
     * `choresError` — never an empty chart that looks like no chores.
     */
    fun loadChores() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch { loadChoresInternal(id) }
    }

    private suspend fun loadChoresInternal(id: Identity) {
        try { loadChoresThrowing(id) } catch (e: Exception) { /* choresError already recorded */ }
    }

    /** Chores fetch that rethrows the chart failure (after recording `choresError`), for the house load's Chores step. */
    private suspend fun loadChoresThrowing(id: Identity) {
        // House-only on a clan model: fetch the CLAN roster (the announcement
        // gate checks it) and never issue the house-only chores route.
        try {
            val roles = withContext(Dispatchers.IO) { client().familyRoles(id) }
            _state.update { it.copy(familyRoles = roles) }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "family roles fetch failed: ${HumanError.detail(e)}")
        }
        if (!ClanSpaces.houseLoaderMayRun(isClan())) return
        try {
            val fetched = withContext(Dispatchers.IO) { client().chores(id) }
            _state.update { it.copy(chores = fetched, choresError = null) }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "chores fetch failed: ${HumanError.detail(e)}")
            _state.update { it.copy(choresError = HumanError.forThrowable(e)) }
            throw e
        }
    }

    /** Adds a chore for one kid (parents only — the box enforces it too, and a refusal lands in `choreNotice`). */
    fun createChore(title: String, kidPubkeyHex: String, repeat: ChoreRepeat) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) { _state.update { it.copy(choreNotice = "Give the chore a name first.") }; return }
        if (trimmed.toByteArray(Charsets.UTF_8).size > 512) { _state.update { it.copy(choreNotice = "That chore name is too long.") }; return }
        if (kidPubkeyHex.isBlank()) { _state.update { it.copy(choreNotice = "Choose who the chore is for.") }; return }
        if (!iAmHouseholdParent()) { _state.update { it.copy(choreNotice = "Only parents can add chores.") }; return }
        val id = identity()
        if (id == null) { _state.update { it.copy(choreNotice = "Not connected to the family box.") }; return }
        if (_state.value.chorePostingIds.contains("new")) return
        _state.update { it.copy(choreNotice = null, chorePostingIds = it.chorePostingIds + "new") }
        scope.launch {
            try {
                val now = System.currentTimeMillis() / 1000
                val envelope = withContext(Dispatchers.IO) {
                    Chores.buildDefinitionEnvelope(id, trimmed, kidPubkeyHex, repeat, now)
                }
                withContext(Dispatchers.IO) { client().submitChoreDefinition(id, envelope) }
                loadChoresInternal(id)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "chore add failed: ${HumanError.detail(e)}")
                _state.update { it.copy(choreNotice = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(chorePostingIds = it.chorePostingIds - "new") }
            }
        }
    }

    /** The assigned kid says the chore is done; a parent checks it. */
    fun markChoreDone(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.MARK_DONE)

    /** A parent confirms a chore that is waiting to be checked. */
    fun confirmChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.CONFIRM)

    /** A parent sends a chore back to "to do". */
    fun reopenChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.REOPEN)

    /** A parent takes a chore off the chart. */
    fun deleteChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.DELETE)

    /**
     * Posts one type-182 update and refreshes the chart. The UI only
     * offers each action to the member the box allows, but the box is
     * the real gate: any refusal surfaces in plain words.
     */
    private fun postChoreUpdate(chore: NodeChore, action: ChoreUpdateAction) {
        when (action) {
            ChoreUpdateAction.MARK_DONE -> if (!isMyChore(chore)) {
                _state.update { it.copy(choreNotice = "Only ${choreKidName(chore)} can mark this chore done.") }
                return
            }
            ChoreUpdateAction.CONFIRM, ChoreUpdateAction.REOPEN, ChoreUpdateAction.DELETE ->
                if (!iAmHouseholdParent()) {
                    _state.update { it.copy(choreNotice = "Only parents can check chores.") }
                    return
                }
        }
        val id = identity()
        if (id == null) { _state.update { it.copy(choreNotice = "Not connected to the family box.") }; return }
        if (_state.value.chorePostingIds.contains(chore.choreId)) return
        _state.update { it.copy(choreNotice = null, chorePostingIds = it.chorePostingIds + chore.choreId) }
        scope.launch {
            try {
                val now = System.currentTimeMillis() / 1000
                val envelope = withContext(Dispatchers.IO) {
                    Chores.buildUpdateEnvelope(id, chore.choreId, action, now)
                }
                withContext(Dispatchers.IO) { client().submitChoreUpdate(id, envelope) }
                loadChoresInternal(id)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "chore update failed chore=${chore.choreId.take(8)}: ${HumanError.detail(e)}")
                _state.update { it.copy(choreNotice = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(chorePostingIds = it.chorePostingIds - chore.choreId) }
            }
        }
    }

    fun createEvent(title: String, startUnix: Long, endUnix: Long) {
        val id = identity() ?: return
        run {
            require(title.trim().isNotEmpty()) { "Event needs a title." }
            require(endUnix >= startUnix) { "Event end is before its start." }
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventEnvelope(id, Records.newEvent(id, title.trim(), startUnix, endUnix, now))
            client().submitEvent(id, env)
            _state.update { it.copy(notice = "Event created.") }
            val evs = client().events(id); _state.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }

    /** True when this phone created [event] (the only viewer offered Edit/Delete). */
    fun isMyEvent(event: NodeClient.EventRow): Boolean = isEventCreator(event, identity()?.memberHex())

    /**
     * Saves a new version of an existing event: same id/creator/creation
     * time, updatedAt strictly later, stored notes/location/timezone/
     * all_day/rrule carried unchanged. A box refusal surfaces in plain words.
     */
    fun updateEvent(event: NodeClient.EventRow, title: String, startUnix: Long, endUnix: Long) {
        val id = identity() ?: return
        run {
            require(title.trim().isNotEmpty()) { "Event needs a title." }
            require(endUnix >= startUnix) { "Event end is before its start." }
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventVersionEnvelope(id, Records.existingRecord(event), title.trim(), startUnix, endUnix, now)
            client().updateEvent(id, event.eventIdHex, env)
            _state.update { it.copy(notice = "Event updated.") }
            val evs = client().events(id); _state.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }

    /**
     * Deletes an event via its signed tombstone version. RSVPs are
     * separate records keyed by event id, so there is no RSVP cleanup.
     */
    fun deleteEvent(event: NodeClient.EventRow) {
        val id = identity() ?: return
        run {
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventTombstoneEnvelope(id, Records.existingRecord(event), now)
            client().deleteEvent(id, event.eventIdHex, env)
            _state.update { it.copy(notice = "Event deleted.") }
            val evs = client().events(id); _state.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }

    // ---- Families + household config ----

    // ---- People & permissions + parent monitoring (A2/A3) ----

    /**
     * This phone's flat role in its own family, or null when the family's
     * roles have not loaded. A neighborhood model reads its family's roles:
     * a neighborhood dataset has no users, so its own roles list is empty,
     * and the box judges neighborhood actions by family role too.
     */
    fun myFamilyRole(): String? {
        val me = identity()?.memberHex() ?: return null
        val roles = home?._state?.value?.familyRoles ?: _state.value.familyRoles
        return roles.firstOrNull { it.memberHex.equals(me, ignoreCase = true) }?.role
    }

    fun isFamilyAdminViewer(): Boolean = FamilyPermissions.isAdminRole(myFamilyRole())

    fun memberDisplayName(memberHex: String): String =
        _state.value.members.firstOrNull { it.pubkeyHex.equals(memberHex, ignoreCase = true) }?.username
            ?: memberHex.lowercase().take(8)

    fun visibilityPresentationFor(memberHex: String): FamilyVisibilityPresentation =
        FamilyPermissions.presentation(memberHex, _state.value.familyVisibility, _state.value.familyVisibilityMonitoringEnabled ?: false)

    fun canChangeVisibilityFor(target: NodeFamilyRole): Boolean =
        FamilyPermissions.canChangeVisibility(myFamilyRole(), target)

    /** In a neighborhood too this is about the family: the role it gives you, not the neighborhood's. */
    fun isFamilyFounder(): Boolean = home?.isFamilyFounder() ?: (myFamilyRole() == "founder")

    /** This family's founder, by whose key neighborhoods know it; null until this family's roles have loaded. */
    private fun householdFounder(): String? {
        if (home != null) return home.householdFounder()
        _state.value.householdFounderHex?.ifEmpty { null }?.let { return it }
        // A neighborhood saved as its own record has the neighborhood's roles, not a family's.
        return if (isClan()) identity()?.memberHex()?.takeIf { isFamilyFounder() }
            else _state.value.familyRoles.firstOrNull { it.role == "founder" }?.memberHex
    }

    /** True when the active home family has its own neighborhood on the same box (scoping brief). */
    fun activeFamilyHasNeighborhood(): Boolean =
        FamilyBoxScope.activeFamilyHasOwnNeighborhood(family(), _state.value.families)

    /** True in a neighborhood this member founded, by the neighborhood's own record. */
    fun isNeighborhoodFounder(): Boolean {
        val me = identity()?.memberHex() ?: return false
        if (!isClan()) return false
        val s = _state.value
        return s.cachedClanConfig?.neighborhoodFounderPubkey.equals(me, ignoreCase = true) ||
            s.neighborhoodMembers.any {
                it.isCurrent && it.householdFounderPubkey.equals(me, ignoreCase = true) && it.neighborhoodFounderPubkey.equals(me, ignoreCase = true)
            }
    }

    fun showsNeighborhoodInviteTools(): Boolean =
        FrontDoorScoping.showsNeighborhoodInviteTools(
            isClanFamily = isClan(),
            isNeighborhoodFounder = isNeighborhoodFounder(),
            activeFamilyHasOwnNeighborhood = activeFamilyHasNeighborhood(),
        )

    fun canManagePerson(target: NodeFamilyRole): Boolean =
        FamilyPermissions.canManage(myFamilyRole(), identity()?.memberHex(), target)

    fun canRemovePerson(target: NodeFamilyRole): Boolean =
        FamilyPermissions.canRemove(myFamilyRole(), identity()?.memberHex(), target)

    fun assignableRoles(): List<String> = FamilyPermissions.assignableRoles(myFamilyRole())

    /** Settled revoke rule: founder only, and the founder (by role or by household founder hex) is never a target. */
    fun canRevokeDeviceFor(target: NodeFamilyRole, device: win.tinyweb.wire.NodeDevice): Boolean {
        val founderHex = _state.value.householdFounderHex
        if (!founderHex.isNullOrBlank() && target.memberHex.equals(founderHex, ignoreCase = true)) return false
        return FamilyPermissions.canRevokeDevice(myFamilyRole(), identity()?.memberHex(), target, device)
    }

    // ---- Neighborhoods: each has its own model, kept here ----

    private val neighborhoodModels = LinkedHashMap<String, AppViewModel>()
    private val _openNeighborhood = MutableStateFlow<AppViewModel?>(null)
    /** The neighborhood on screen in place of this house, if any. */
    val openNeighborhood: StateFlow<AppViewModel?> = _openNeighborhood

    fun neighborhoods(): List<NeighborhoodMembership> =
        if (home == null) family()?.neighborhoods.orEmpty() else emptyList()

    /** The model of one of this family's neighborhoods, made on first use; null when it is not in it. */
    fun neighborhoodModel(hoodBaseUrl: String): AppViewModel? {
        if (neighborhoods().none { it.hoodBaseUrl == hoodBaseUrl }) return null
        return synchronized(neighborhoodModels) {
            neighborhoodModels.getOrPut(hoodBaseUrl) { AppViewModel(phone, familyId, hoodBaseUrl, home = this) }
        }
    }

    fun openNeighborhoodList() = _state.update { it.copy(screen = Screen.NEIGHBORHOODS) }

    fun openNeighborhood(hoodBaseUrl: String) {
        val model = neighborhoodModel(hoodBaseUrl) ?: return
        _openNeighborhood.value = model
        model.enterScreen()
        model.loadNeighborhoodMembers()
    }

    /** Back to the family's house, which nothing in the neighborhood has touched. */
    private fun closeNeighborhood() {
        val open = _openNeighborhood.value ?: return
        _openNeighborhood.value = null
        open.leaveScreen()
    }

    fun leaveNeighborhood() { home?.closeNeighborhood() }

    /** Nobody listens for calls on a neighborhood, so none can be placed from one. */
    val canCall: Boolean get() = neighborhoodUrl == null

    /** The one place a neighborhood leaves this phone; the family's own data was never in it. */
    private fun forgetNeighborhood(hoodBaseUrl: String, notice: String) {
        updateFamily { it.leaving(hoodBaseUrl) }
        _state.update { it.copy(foundingError = null, foundingNotice = null, notice = notice) }
    }

    // ---- Starting, inviting to, joining and leaving a neighborhood ----

    /** Runs one neighborhood action; [onError] puts a refusal where that action's card shows it. */
    private fun neighborhoodAction(onError: UiState.(String) -> UiState, work: suspend (Identity) -> Unit) {
        val id = identity() ?: return
        if (_state.value.isFoundingBusy) return
        _state.update {
            it.copy(isFoundingBusy = true, foundingError = null, foundingNotice = null, neighborhoodMembersError = null, neighborhoodMembersNotice = null)
        }
        scope.launch {
            try {
                work(id)
            } catch (e: FamilyStoreOpenException) {
                enterStoreFatal(e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: NeighborhoodRefusal) {
                _state.update { it.onError(e.message) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "neighborhood action failed: ${HumanError.detail(e)}")
                _state.update { it.onError(remoteBoxMessage(e)) }
            } finally {
                _state.update { it.copy(isFoundingBusy = false) }
            }
        }
    }

    /** Plain words for this screen, from this phone's own checks or the box's answer. */
    private class NeighborhoodRefusal(override val message: String) : Exception(message)
    private fun refuse(message: String): Nothing = throw NeighborhoodRefusal(message)
    private fun refuseIf(error: String?) { if (error != null) refuse(error) }

    private fun now(): Long = System.currentTimeMillis() / 1000
    private fun primaryBase(): String = NeighborhoodUrls.primaryBase(nodeUrlFor() ?: throw NodeUrlMissingException())

    /**
     * Starts a neighborhood on this family's box. A family with no name is
     * named first, with [typedFamilyName]; if the box refuses the name,
     * nothing is founded.
     */
    fun foundNeighborhood(rawName: String, typedFamilyName: String?) = neighborhoodAction({ copy(foundingError = it) }) { id ->
        val name = rawName.trim().ifEmpty { refuse("Enter a neighborhood name.") }
        if (!isFamilyFounder() || isClan()) refuse("Only a family founder can start a neighborhood from the front door.")
        val familyName = when (val plan = FoundingName.plan(_state.value.householdName, typedFamilyName)) {
            is FoundingName.Saved -> plan.name
            is FoundingName.Refused -> refuse(plan.message)
            is FoundingName.SaveFirst -> saveFamilyName(id, plan.name)
        }
        val hoodBase = NeighborhoodUrls.hoodBase(primaryBase())
        val (config, error) = withContext(Dispatchers.IO) {
            clientAt(hoodBase).foundNeighborhood(id, NeighborhoodFounding.foundBody(id, name, familyName, now()))
        }
        refuseIf(error)
        if (config == null) refuse("The box did not confirm the neighborhood was created.")
        updateFamily { it.joining(hoodBase, name) }
        _state.update { it.copy(foundingNotice = "“$name” is ready.") }
        neighborhoodModel(hoodBase)?.loadNeighborhoodMembers()
    }

    private suspend fun saveFamilyName(id: Identity, name: String): String {
        val stored = try {
            withContext(Dispatchers.IO) { clientAt(primaryBase()).setHouseholdConfigFull(id, null, name) }
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            refuse("Could not save your family name: ${remoteBoxMessage(e)}")
        }
        val saved = (householdNameAdmission(stored.householdName) as? HouseholdNameAdmission.Accepted)?.name ?: name
        updateFamily { it.copy(householdName = saved) }
        _state.update { it.copy(householdName = saved) }
        return saved
    }

    /**
     * Invites the family whose box is [rawTarget] to THIS neighborhood. Only
     * the address is asked for; the neighborhood's own record decides who
     * may invite, whatever their role in their family.
     */
    fun inviteFamilyToNeighborhood(rawTarget: String) = neighborhoodAction({ copy(foundingError = it) }) { id ->
        val target = NeighborhoodUrls.normalize(rawTarget).ifEmpty { refuse("Enter the other family’s box address.") }
        if (!isClan()) refuse("Choose which neighborhood to invite them to.")
        val hoodBase = nodeUrlFor() ?: throw NodeUrlMissingException()
        _state.update { it.copy(foundingInvite = null) }
        val clan = withContext(Dispatchers.IO) { client().neighborhoodClan(id) }
        val config = clan.clanConfig ?: refuse("Found a neighborhood on your box first.")
        if (!config.neighborhoodFounderPubkey.equals(id.memberHex(), ignoreCase = true)) {
            refuse("Only the neighborhood founder can send invites.")
        }
        _state.update { it.copy(cachedClanConfig = config) }
        val (built, reply) = withContext(Dispatchers.IO) {
            val members = clan.members.ifEmpty { client().neighborhoodMembers(id).members }
            val built = NeighborhoodFounding.buildInvite(
                id, config.neighborhoodName, NeighborhoodUrls.datasetOf(hoodBase) ?: NeighborhoodUrls.DEFAULT_DATASET,
                foundingBoxUrl = primaryBase(), targetBoxUrl = target,
                memberFamilies = members.filter { it.isCurrent }.map { NeighborhoodMemberFamily(it.householdFounderPubkey, it.householdName) },
                nowSeconds = now(),
            )
            built to clientAt(primaryBase()).inviteToNeighborhood(id, built.body)
        }
        refuseIf(reply.error)
        if (reply.transport == "direct" && reply.delivered) {
            _state.update { it.copy(foundingNotice = "Invite sent to $target. Delivered to their Front Door inbox. They can accept or decline there.") }
        } else {
            _state.update { it.copy(foundingInvite = built, foundingNotice = "Could not deliver directly. Share the link and three words below.") }
        }
        // The sent list is on the family's own door.
        (home ?: this).loadFrontDoorInbox()
        loadNeighborhoodMembers()
    }

    fun loadFrontDoorInbox() {
        if (!isFamilyFounder() || isClan()) return
        scope.launch { loadFrontDoorInboxInternal(identity() ?: return@launch) }
    }

    private suspend fun loadFrontDoorInboxInternal(id: Identity) {
        try {
            val inbox = withContext(Dispatchers.IO) { clientAt(primaryBase()).frontDoorInbox(id) }
            _state.update { it.copy(frontDoorInbox = inbox, frontDoorInboxError = null) }
        } catch (e: FamilyStoreOpenException) { enterStoreFatal(e) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            _state.update { it.copy(frontDoorInbox = null, frontDoorInboxError = remoteBoxMessage(e)) }
        }
    }

    fun acceptFrontDoorInvite(invite: FrontDoorInvite) = neighborhoodAction({ copy(foundingError = it) }) { id ->
        if (!isFamilyFounder()) refuse("Only the invited family founder can accept.")
        if (invite.invitedHouseholdName.isNullOrBlank()) refuse("This invitation does not name your household, so it cannot be accepted.")
        refuseIf(withContext(Dispatchers.IO) {
            clientAt(primaryBase()).acceptFrontDoorInvite(id, NeighborhoodFounding.acceptBody(id, invite, now()))
        })
        val hoodBase = NeighborhoodUrls.hoodBase(primaryBase(), invite.neighborhoodDataset ?: NeighborhoodUrls.DEFAULT_DATASET)
        updateFamily { it.joining(hoodBase, invite.neighborhoodName) }
        _state.update { it.copy(foundingNotice = "You joined “${invite.neighborhoodName}”.") }
        loadFrontDoorInboxInternal(id)
        neighborhoodModel(hoodBase)?.loadNeighborhoodMembers()
    }

    fun declineFrontDoorInvite(invite: FrontDoorInvite) = neighborhoodAction({ copy(foundingError = it) }) { id ->
        if (!isFamilyFounder()) refuse("Only the invited family founder can decline.")
        refuseIf(withContext(Dispatchers.IO) {
            clientAt(primaryBase()).declineFrontDoorInvite(id, NeighborhoodFounding.declineBody(id, invite, now()))
        })
        _state.update { it.copy(foundingNotice = "Declined the invitation to “${invite.neighborhoodName}”.") }
        loadFrontDoorInboxInternal(id)
    }

    /**
     * Adds an invitation that came by hand to this family's inbox, opened
     * with its three words: from the pasted link, the link the app was
     * opened with, or one already waiting in the inbox.
     */
    fun redeemFoundingInvite(rawLink: String, rawWords: String, onAdded: () -> Unit = {}) = neighborhoodAction({ copy(foundingError = it) }) { id ->
        if (!isFamilyFounder()) refuse("Only a family founder can redeem an invite.")
        val words = rawWords.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) refuse("Enter the three words from the invite.")
        if (words.size != 3) refuse("Enter exactly three words.")
        val link = if (rawLink.isBlank()) _state.value.remoteJoinLink else try {
            RemoteInviteLinkCodec.parse(rawLink)
        } catch (e: Exception) {
            refuse("That is not a complete founding invite link. Paste the whole received link and try again.")
        }
        val stored = _state.value.frontDoorInbox?.incoming?.firstOrNull { !it.sealedPayload.isNullOrEmpty() }
        val opened = when {
            link != null -> NeighborhoodFounding.openLink(link, words)
                ?: refuse("That link could not be opened with these words, or it does not carry the founding invite details. Paste the received founding link and check the three words.")
            stored != null -> NeighborhoodFounding.openStored(stored, words)
                ?: refuse("The stored invite is missing founding details, so it cannot be redeemed. Paste the received founding link instead.")
            else -> refuse("Paste the received founding invite link first, then the three words.")
        }
        refuseIf(withContext(Dispatchers.IO) {
            clientAt(primaryBase()).redeemFrontDoorInvite(id, opened.invite.body(opened.wordKeyHex))
        })
        _state.update { it.copy(foundingNotice = "Invite landed in your Front Door inbox.") }
        onAdded()
        loadFrontDoorInboxInternal(id)
    }

    fun removeNeighborhoodFamily(row: NeighborhoodMemberRow) = neighborhoodAction({ copy(neighborhoodMembersError = it) }) { id ->
        if (!isNeighborhoodFounder()) refuse("Only the neighborhood founder can remove a family.")
        val peerNode = withContext(Dispatchers.IO) { peerNodePubkey(id, row) }
        refuseIf(withContext(Dispatchers.IO) {
            client().removeNeighborhoodFamily(id, NeighborhoodFounding.removeBody(id, row.householdFounderPubkey, now(), peerNode))
        })
        if (peerNode == null) _state.update {
            it.copy(neighborhoodMembersNotice = "Removed ${row.householdName}. This phone does not know that family’s box node key, so the founding box could not unpair it directly; the removal still applies and the removed box drops itself when it sees it.")
        }
        loadNeighborhoodMembers()
    }

    /** The key of a member family's box, asked of the box its invitation went to; null when unknown. */
    private fun peerNodePubkey(id: Identity, row: NeighborhoodMemberRow): String? = try {
        val target = clientAt(primaryBase()).frontDoorInbox(id).outgoing
            .firstOrNull { it.invitedHouseholdFounderPubkey.equals(row.householdFounderPubkey, ignoreCase = true) }?.targetBoxUrl
        // Another family's box: unsigned, and not under this box's pin.
        target?.ifEmpty { null }?.let { NodeClient(it, BuildConfig.TW_DEV_KEY).nodeInfo().nodePubkey?.ifEmpty { null } }
    } catch (e: Exception) {
        android.util.Log.w("TinyWeb", "neighborhood: the other family's box key is not known: ${HumanError.detail(e)}")
        null
    }

    private fun neighborhoodFounderHex(): String? = _state.value.cachedClanConfig?.neighborhoodFounderPubkey
        ?: _state.value.neighborhoodMembers.firstOrNull()?.neighborhoodFounderPubkey

    fun canWithdrawFromNeighborhood(): Boolean {
        val me = identity()?.memberHex() ?: return false
        return isClan() && isFamilyFounder() &&
            _state.value.neighborhoodMembers.any { it.status == "active" && it.householdFounderPubkey.equals(me, ignoreCase = true) }
    }

    fun withdrawFromNeighborhood() = neighborhoodAction({ copy(neighborhoodMembersError = it) }) { id ->
        val founder = neighborhoodFounderHex()
        if (!isClan() || !isFamilyFounder() || founder == null) {
            refuse("Only an active household founder can withdraw, and the neighborhood founder must be known.")
        }
        refuseIf(withContext(Dispatchers.IO) {
            client().withdrawFromNeighborhood(id, NeighborhoodFounding.withdrawBody(id, founder, now()))
        })
        _state.update { it.copy(neighborhoodMembersNotice = "Your family withdrew from the neighborhood.") }
        loadNeighborhoodMembers()
    }

    /**
     * Takes this neighborhood off this phone, box or no box. The box is
     * told afterwards if it can be; its answer changes nothing here.
     */
    fun forgetNeighborhoodLocally() {
        val home = home ?: return
        val url = neighborhoodUrl ?: return
        val id = identity() ?: return
        val named = (_state.value.cachedClanConfig?.neighborhoodName ?: home.neighborhoods().firstOrNull { it.hoodBaseUrl == url }?.name)
            ?.let { "“$it”" } ?: "The neighborhood"
        val founder = neighborhoodFounderHex()
        val box = try { client() } catch (e: Exception) { null }
        home.forgetNeighborhood(url, "$named has been removed from this phone. You can start a new neighborhood or join one again from the Front Door.")
        if (founder != null && box != null) phone.scope.launch(Dispatchers.IO) {
            try { box.withdrawFromNeighborhood(id, NeighborhoodFounding.withdrawBody(id, founder, now())) }
            catch (e: Exception) { android.util.Log.w("TinyWeb", "neighborhood: the box was not told it was forgotten: ${HumanError.detail(e)}") }
        }
    }

    private var lastRosterUpdatedAt = 0L

    /** Tells this family's neighborhoods who is in the family now (founder only); Retry comes here too. */
    fun pushFamilyRoster() { scope.launch { pushFamilyRosterInternal() } }

    /**
     * The roles are fetched again first. If that fails nothing is signed: a
     * neighborhood believes any newer list, so a stale one would let people
     * in or keep them out wrongly. A failure never undoes the family change.
     */
    private suspend fun pushFamilyRosterInternal() {
        val id = identity() ?: return
        val all = neighborhoods()
        if (all.isEmpty() || !isFamilyFounder()) return
        _state.update { it.copy(isRosterPushing = true) }
        val failure = try {
            val roles = withContext(Dispatchers.IO) { client().familyRoles(id) }
            _state.update { it.copy(familyRoles = roles) }
            lastRosterUpdatedAt = maxOf(now(), lastRosterUpdatedAt + 1)
            val body = NeighborhoodFounding.rosterBody(id, roles, lastRosterUpdatedAt)
            all.mapNotNull {
                try { withContext(Dispatchers.IO) { clientAt(it.hoodBaseUrl).pushNeighborhoodRoster(id, body) } }
                catch (e: FamilyStoreOpenException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { remoteBoxMessage(e) }
            }.firstOrNull()
        } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); return } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            remoteBoxMessage(e)
        }
        _state.update {
            it.copy(
                isRosterPushing = false,
                rosterPushError = failure?.let { why -> "Your family changed, but the neighborhood roster could not be updated: $why Tap Retry to push it again." },
            )
        }
    }

    // ---- Remote invites (link + 3 words) ----

    /** Sponsors for the fledgling picker: every roster member. */
    fun remoteInviteSponsors(): List<NodeFamilyRole> = _state.value.familyRoles

    fun loadRemoteInviteState() {
        if (!isFamilyFounder()) return
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            _state.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
            try {
                val enabled = withContext(Dispatchers.IO) { client().remoteAdd(id) }.enabled
                _state.update { it.copy(remoteAddEnabled = enabled) }
            } catch (e: Exception) {
                _state.update { it.copy(remoteInviteError = remoteBoxMessage(e), isRemoteInviteBusy = false) }
                return@launch
            } finally {
                {
                    _state.update { it.copy(isRemoteInviteBusy = false) }
                }
            }
            refreshRemoteInviteStatus()
        }
    }

    fun refreshRemoteInviteStatus() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client().remoteInviteStatus(id) }
                val invite = status.invite
                val sealed = invite?.sealedPayload
                _state.update {
                    it.copy(
                        remoteInviteStatus = invite,
                        remoteAddEnabled = status.remoteAddEnabled,
                        remoteInviteLink = if (invite != null && sealed != null) {
                            val boxUrl = nodeUrlFor() ?: throw NodeUrlMissingException()
                            RemoteInviteLinkCodec.buildLink(boxUrl, invite.inviteId, sealed)
                        } else it.remoteInviteLink,
                    )
                }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 404) {
                    _state.update { it.copy(remoteInviteStatus = null) }
                    return@launch
                }
                // A status refresh failure keeps the last known card.
                if (_state.value.remoteInviteStatus == null) {
                    _state.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
                }
            }
        }
    }

    fun setRemoteAdd(enabled: Boolean) {
        if (!isFamilyFounder()) {
            _state.update { it.copy(remoteInviteError = "Only the founder can change this.") }
            return
        }
        val id = identity() ?: return
        scope.launch {
            _state.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
            try {
                val stored = withContext(Dispatchers.IO) { client().setRemoteAdd(id, enabled) }
                _state.update { it.copy(remoteAddEnabled = stored.enabled) }
            } catch (e: Exception) {
                _state.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
            } finally {
                _state.update { it.copy(isRemoteInviteBusy = false) }
            }
        }
    }

    fun createRemoteInvite(role: String, kind: String, sponsorHex: String?) {
        if (!isFamilyFounder()) {
            _state.update { it.copy(remoteInviteError = "Only the founder may issue a remote invite") }
            return
        }
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(role, kind, sponsorHex, isFamilyFounder())
        if (pickError != null) {
            _state.update { it.copy(remoteInviteError = pickError) }
            return
        }
        val id = identity() ?: return
        scope.launch {
            _state.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val c = client()
                    val householdId = try { c.remoteInviteStatus(id).householdId } catch (e: Exception) { null }
                        ?.takeIf { it.isNotBlank() } ?: id.memberHex()
                    val boxUrl = nodeUrlFor() ?: throw NodeUrlMissingException()
                    val p = RemoteInvite.prepareInvite(
                        id, role, kind, sponsorHex, householdId, boxUrl,
                        System.currentTimeMillis() / 1000,
                    )
                    c.issueRemoteInvite(id, p.body)
                    p
                }
                _state.update {
                    it.copy(
                        remoteInviteWords = prepared.words, remoteInviteLink = prepared.link,
                        remoteInviteStatus = prepared.record,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
                if (e is NodeHttpException && e.statusCode == 409) refreshRemoteInviteStatus()
            } finally {
                _state.update { it.copy(isRemoteInviteBusy = false) }
            }
        }
    }

    fun cancelRemoteInvite() {
        val inviteId = _state.value.remoteInviteStatus?.inviteId ?: return
        if (!isFamilyFounder()) {
            _state.update { it.copy(remoteInviteError = "Only the founder may cancel a remote invite") }
            return
        }
        val id = identity() ?: return
        scope.launch {
            _state.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
            try {
                withContext(Dispatchers.IO) { client().cancelRemoteInvite(id, inviteId) }
                _state.update { it.copy(remoteInviteStatus = null, remoteInviteLink = null, remoteInviteWords = null) }
            } catch (e: Exception) {
                _state.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
            } finally {
                _state.update { it.copy(isRemoteInviteBusy = false) }
            }
        }
    }

    fun hideRemoteInviteWords() = _state.update { it.copy(remoteInviteWords = null) }

    // -- Joiner remote redeem --

    fun handleRemoteInviteText(raw: String) {
        closeNeighborhood() // Links are answered at the family's own door.
        try {
            val link = RemoteInviteLinkCodec.parse(raw)
            _state.update {
                it.copy(remoteJoinLink = link, remoteJoinError = null, remoteJoinPreview = null, remoteJoinPreviewFailed = false)
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    remoteJoinLink = null,
                    remoteJoinError = "That link is not a complete invite link. Paste the whole link and try again.",
                )
            }
        }
    }

    fun handleRemoteInviteUrl(url: String) = handleRemoteInviteText(url)

    fun clearRemoteJoin() = _state.update {
        it.copy(remoteJoinLink = null, remoteJoinError = null, remoteJoinPreview = null, remoteJoinPreviewFailed = false)
    }

    /** Local unseal preview. Failure never blocks the redeem (the box counts the attempt). */
    fun previewRemoteJoin(words: List<String>) {
        val link = _state.value.remoteJoinLink ?: return
        try {
            val key = RemoteInvite.wordKey(link.inviteId, words)
            val preview = RemoteInvite.unseal(link.sealedPayload, key)
            _state.update { it.copy(remoteJoinPreview = preview, remoteJoinPreviewFailed = false) }
        } catch (e: Exception) {
            _state.update { it.copy(remoteJoinPreview = null, remoteJoinPreviewFailed = true) }
        }
    }

    fun submitRemoteRedeem(words: List<String>, displayName: String) {
        val link = _state.value.remoteJoinLink ?: return
        val name = displayName.trim()
        if (name.isEmpty()) {
            _state.update { it.copy(remoteJoinError = "Enter your name.") }
            return
        }
        if (displayNameRefusal(name) != null) {
            _state.update { it.copy(remoteJoinError = DISPLAY_NAME_SEPARATOR_MESSAGE) }
            return
        }
        val trimmedWords = words.map { it.trim() }
        if (trimmedWords.size != 3 || trimmedWords.any { it.isEmpty() }) {
            _state.update { it.copy(remoteJoinError = "Enter all three words.") }
            return
        }
        val nodeBase = link.nodeBase
        if (nodeBase.isNullOrBlank() || !(nodeBase.startsWith("http://") || nodeBase.startsWith("https://"))) {
            _state.update {
                it.copy(remoteJoinError = "That link does not say where the family box is. Paste the whole link and try again.")
            }
            return
        }
        scope.launch {
            _state.update { it.copy(busy = true, remoteJoinError = null) }
            try {
                val fam = withContext(Dispatchers.IO) {
                    val joiner = Identity.generate(name)
                    val c = NodeClient(nodeBase, BuildConfig.TW_DEV_KEY)
                    val wordKey = RemoteInvite.wordKey(link.inviteId, trimmedWords)
                    val result = c.remoteRedeem(joiner, link.inviteId, Hex.encode(wordKey))
                    if (!result.isEnrolled) throw IllegalStateException("The family box sent an incomplete reply. Try again.")
                    val pin = c.tlsPinFromResponse(null)
                    Family(joiner.copy(enrolled = true, nodeBaseUrl = nodeBase), null, tlsCertSha256 = pin, kind = FamilyKind.fromNodeBase(nodeBase))
                }
                fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
                phone.addFamily(fam)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "remote redeem failed: ${HumanError.detail(e)}")
                _state.update { it.copy(remoteJoinError = remoteBoxMessage(e)) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** Loads roles + visibility (admin list, else own single row); last-good stays on failure. */
    fun loadPeoplePermissions() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            try {
                val roles = withContext(Dispatchers.IO) { client().familyRoles(id) }
                _state.update { it.copy(familyRoles = roles) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family roles fetch failed: ${HumanError.detail(e)}")
            }
            try {
                val reply = withContext(Dispatchers.IO) {
                    if (FamilyPermissions.isAdminRole(myFamilyRole())) client().familyVisibility(id)
                    else client().familyVisibilityFor(id, id.memberHex())
                }
                _state.update {
                    it.copy(familyVisibility = reply.settings, familyVisibilityMonitoringEnabled = reply.monitoringEnabled, familyVisibilityError = null)
                }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family visibility fetch failed: ${HumanError.detail(e)}")
                _state.update { it.copy(familyVisibilityError = HumanError.forThrowable(e)) }
            }
            try {
                val monitoring = withContext(Dispatchers.IO) { client().familyMonitoring(id) }
                _state.update { it.copy(familyMonitoring = monitoring, familyPermissionsError = null) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family monitoring fetch failed: ${HumanError.detail(e)}")
                _state.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            }
            try {
                val devices = withContext(Dispatchers.IO) { client().householdDevices(id) }
                _state.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "household devices fetch failed: ${HumanError.detail(e)}")
            }
            loadMonitoringFlagCountsInternal(id)
        }
    }

    /** Best-effort flag counts for every `user`-role member; a 403 simply leaves no badge. */
    private suspend fun loadMonitoringFlagCountsInternal(id: Identity) {
        if (!ClanSpaces.houseLoaderMayRun(isClan())) return
        val counts = mutableMapOf<String, Int>()
        for (entry in _state.value.familyRoles) {
            if (entry.role != "user") continue
            try {
                val reply = withContext(Dispatchers.IO) { client().monitoringFlags(id, entry.memberHex) }
                counts[entry.memberHex] = reply.flags.size
            } catch (e: Exception) { /* best effort: no badge */ }
        }
        _state.update { it.copy(monitoringFlagCounts = counts) }
    }

    fun openPerson(memberHex: String) {
        if (isClan()) return
        _state.update { it.copy(monitoringPersonHex = memberHex, screen = Screen.PERSON) }
        loadPeoplePermissions()
    }

    fun goSettings() { _state.update { it.copy(screen = Screen.SETTINGS) } }

    fun openMonitoringMember(memberHex: String) {
        if (isClan()) return
        _state.update {
            it.copy(
                monitoringMemberHex = memberHex, monitoringMemberName = memberDisplayName(memberHex),
                monitoringLevel = null, monitoringConversations = emptyList(), monitoringFlags = emptyList(),
                monitoringFeed = emptyList(), monitoringTexts = emptyMap(), monitoringPreviews = emptyMap(),
                monitoringNotViewable = false, monitoringError = null, screen = Screen.MONITORING_MEMBER,
            )
        }
        loadMonitoringMember(memberHex)
    }

    fun backToPerson() { _state.update { it.copy(screen = Screen.PERSON) } }
    fun backToMonitoringMember() { _state.update { it.copy(screen = Screen.MONITORING_MEMBER) } }

    private fun loadMonitoringMember(memberHex: String) {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch {
            val conversationsReply = try {
                withContext(Dispatchers.IO) { client().monitoringConversations(id, memberHex) }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 403) {
                    _state.update { it.copy(monitoringNotViewable = true, monitoringError = null) }
                } else {
                    android.util.Log.w("TinyWeb", "monitoring conversations failed: ${HumanError.detail(e)}")
                    _state.update { it.copy(monitoringError = HumanError.forThrowable(e)) }
                }
                return@launch
            }
            _state.update {
                it.copy(
                    monitoringLevel = conversationsReply.level,
                    monitoringConversations = MonitoringLogic.sortedConversations(conversationsReply.conversations),
                    monitoringNotViewable = false, monitoringError = null,
                )
            }
            try {
                val flagsReply = withContext(Dispatchers.IO) { client().monitoringFlags(id, memberHex) }
                _state.update { it.copy(monitoringFlags = flagsReply.flags) }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 403) {
                    _state.update { it.copy(monitoringNotViewable = true) }
                    return@launch
                }
                android.util.Log.w("TinyWeb", "monitoring flags failed: ${HumanError.detail(e)}")
                _state.update { it.copy(monitoringError = HumanError.forThrowable(e)) }
                return@launch
            }
            if (conversationsReply.level != VisibilityLevel.FULL) return@launch
            try {
                val feedReply = withContext(Dispatchers.IO) { client().monitoringMessages(id, memberHex, MonitoringLogic.searchIndexLimit) }
                acceptGroupShares(id)
                val texts = mutableMapOf<Long, String>()
                for (record in feedReply.messages) decryptMonitoringText(record)?.let { texts[record.id] = it }
                val previews = mutableMapOf<String, String>()
                for ((groupId, record) in MonitoringLogic.newestRecordByGroup(feedReply.messages)) {
                    texts[record.id]?.let { previews[groupId] = it }
                }
                _state.update { it.copy(monitoringFeed = feedReply.messages, monitoringTexts = texts, monitoringPreviews = previews) }
            } catch (e: Exception) { /* feed is best-effort, like iOS try? */ }
        }
    }

    private suspend fun acceptGroupShares(id: Identity) {
        try {
            val c = client()
            val shares = withContext(Dispatchers.IO) { c.contentRecent(id, id.deviceHex(), win.tinyweb.wire.ContentTypes.GROUP_KEY_SHARE, 200) }
            for (f in shares) groupSessions.acceptShare(f.envelope)
        } catch (e: Exception) { }
    }

    /**
     * Decrypts one monitoring record by reusing the existing chat path:
     * `Chat.decryptDirectMessage` (keywrap records, session_id null) or
     * `GroupSessions.decrypt` (sender-session records), then `PayloadV2`
     * text extraction exactly as the normal chat path does. Null when
     * undecryptable with held keys — callers render "[could not decrypt]".
     */
    fun decryptMonitoringText(record: MonitoringRecord): String? {
        val id = identity() ?: return null
        val message = try { Monitoring.recordToMessage(record) } catch (e: Exception) { return null }
        val raw: String? = if (message.sessionId.isEmpty()) {
            Chat.decryptDirectMessage(message, id)
        } else {
                groupSessions.decrypt(message)
        }
        return raw?.let { PayloadV2.parse(it).text }
    }

    fun openMonitoringThread(
        groupHex: String, targetMessageId: String? = null, targetRecordId: Long? = null, targetIsJumpable: Boolean = true,
    ) {
        _state.update {
            it.copy(
                monitoringThreadGroupHex = groupHex, monitoringThreadRecords = emptyList(),
                monitoringThreadTexts = emptyMap(), monitoringThreadReachedStart = false,
                monitoringThreadError = null, monitoringThreadNote = null, monitoringHighlightId = null,
                monitoringThreadTargetMessageId = targetMessageId, monitoringThreadTargetRecordId = targetRecordId,
                monitoringThreadTargetIsJumpable = targetIsJumpable, screen = Screen.MONITORING_THREAD,
            )
        }
        if (_state.value.monitoringLevel != VisibilityLevel.FULL) return // contents-off state; never call thread
        loadMonitoringThreadInitial()
    }

    private fun loadMonitoringThreadInitial() {
        val id = identity() ?: return
        val memberHex = _state.value.monitoringMemberHex
        val groupHex = _state.value.monitoringThreadGroupHex
        scope.launch {
            acceptGroupShares(id)
            try {
                val reply = withContext(Dispatchers.IO) { client().monitoringThread(id, memberHex, groupHex, MonitoringLogic.threadPageLimit, null) }
                val texts = mutableMapOf<Long, String>()
                for (record in reply.messages) decryptMonitoringText(record)?.let { texts[record.id] = it }
                _state.update {
                    it.copy(
                        monitoringThreadRecords = reply.messages, monitoringThreadTexts = texts,
                        monitoringThreadReachedStart = reply.messages.size < MonitoringLogic.threadPageLimit,
                    )
                }
                locateMonitoringTarget()
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "monitoring thread failed: ${HumanError.detail(e)}")
                _state.update { it.copy(monitoringThreadError = HumanError.forThrowable(e)) }
            }
        }
    }

    /** "Load older messages": page with before = smallest held id. */
    fun loadMonitoringOlder() {
        val s = _state.value
        if (s.monitoringThreadReachedStart || s.monitoringThreadRecords.isEmpty()) return
        val id = identity() ?: return
        scope.launch { pageMonitoringOlder(id) }
    }

    private suspend fun pageMonitoringOlder(id: Identity): Boolean {
        val s = _state.value
        val oldest = s.monitoringThreadRecords.minOfOrNull { it.id } ?: return false
        if (s.monitoringThreadReachedStart) return false
        return try {
            val reply = withContext(Dispatchers.IO) {
                client().monitoringThread(id, s.monitoringMemberHex, s.monitoringThreadGroupHex, MonitoringLogic.threadPageLimit, oldest)
            }
            val texts = _state.value.monitoringThreadTexts.toMutableMap()
            for (record in reply.messages) if (!texts.containsKey(record.id)) decryptMonitoringText(record)?.let { texts[record.id] = it }
            val known = _state.value.monitoringThreadRecords.map { it.id }.toSet()
            val merged = (reply.messages.filter { it.id !in known } + _state.value.monitoringThreadRecords).sortedBy { it.id }
            _state.update {
                it.copy(
                    monitoringThreadRecords = merged, monitoringThreadTexts = texts,
                    monitoringThreadReachedStart = reply.messages.size < MonitoringLogic.threadPageLimit,
                )
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "monitoring thread page failed: ${HumanError.detail(e)}")
            _state.update { it.copy(monitoringThreadError = HumanError.forThrowable(e)) }
            false
        }
    }

    private suspend fun locateMonitoringTarget() {
        val s = _state.value
        if (!s.monitoringThreadTargetIsJumpable) {
            _state.update { it.copy(monitoringThreadNote = "This flag can't be matched to a message, so you're at the end of the conversation.") }
            return
        }
        var targetId = s.monitoringThreadTargetRecordId
        val targetMessageId = s.monitoringThreadTargetMessageId
        if (targetId == null && targetMessageId != null) {
            val id = identity() ?: return
            while (true) {
                val found = _state.value.monitoringThreadRecords.firstOrNull { it.messageId == targetMessageId }
                if (found != null) { targetId = found.id; break }
                if (_state.value.monitoringThreadReachedStart) break
                if (!pageMonitoringOlder(id)) break
                if (_state.value.monitoringThreadRecords.isEmpty()) break
            }
        }
        if (targetId == null) {
            if (targetMessageId != null || s.monitoringThreadTargetRecordId != null) {
                _state.update { it.copy(monitoringThreadNote = "Flagged message not in this thread view") }
            }
            return
        }
        _state.update { it.copy(monitoringHighlightId = targetId, monitoringThreadNote = null) }
    }

    fun clearMonitoringHighlight() = _state.update { it.copy(monitoringHighlightId = null) }

    private fun applyVisibilityWrite(result: FamilyVisibilityWriteResult) {
        _state.update { state ->
            val existing = state.familyVisibility.firstOrNull { it.member.equals(result.memberPubkey, ignoreCase = true) }
            val updated = if (existing == null) {
                state.familyVisibility + FamilyVisibilitySetting(result.memberPubkey, result.level, result.level, result.monitored)
            } else {
                state.familyVisibility.map {
                    if (it.member.equals(result.memberPubkey, ignoreCase = true)) it.copy(level = result.level, monitored = result.monitored) else it
                }
            }
            state.copy(familyVisibility = updated)
        }
    }

    private fun surfaceVisibilityRefusal(e: Exception) {
        if (e is NodeHttpException && e.serverError == "Monitoring is disabled") {
            _state.update { it.copy(familyVisibilityNotice = FamilyVisibilityPresentation.dormantNote, familyVisibilityError = null) }
        } else {
            _state.update { it.copy(familyVisibilityError = HumanError.forThrowable(e)) }
        }
    }

    /** Level change: PUT carries the level only (monitored omitted, box keeps the switch). Renders stored values. */
    fun setFamilyVisibilityLevel(memberHex: String, level: VisibilityLevel) {
        val id = identity() ?: return
        _state.update { it.copy(familyVisibilityError = null, familyVisibilityNotice = null) }
        scope.launch {
            try {
                val written = withContext(Dispatchers.IO) { client().setFamilyVisibility(id, memberHex, level, null) }
                applyVisibilityWrite(written)
            } catch (e: Exception) {
                surfaceVisibilityRefusal(e); return@launch
            }
            loadPeoplePermissions()
        }
    }

    /** Sets a member's role, then re-fetches so the screen shows the box's state. Founder-only sponsor rule is the box's. */
    fun setFamilyRole(memberHex: String, role: String, sponsorHex: String? = null) {
        val target = _state.value.familyRoles.firstOrNull { it.memberHex.equals(memberHex, ignoreCase = true) } ?: return
        if (!canManagePerson(target)) {
            _state.update { it.copy(familyPermissionsError = "You cannot change this person's role.") }
            return
        }
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(role, null, sponsorHex, isFamilyFounder())
        if (pickError != null) {
            _state.update { it.copy(familyPermissionsError = pickError) }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client().setFamilyRole(id, memberHex, role, sponsorHex) }
            } catch (e: Exception) {
                _state.update { it.copy(familyPermissionsError = HumanError.forThrowable(e), isFamilyAdminBusy = false) }
                return@launch
            } finally {
                _state.update { it.copy(isFamilyAdminBusy = false) }
            }
            loadPeoplePermissions()
            pushFamilyRosterInternal()
        }
    }

    /** Removes a member from the household (admin-gated; the box enforces who may remove whom). */
    fun removeFamilyMember(memberHex: String) {
        val target = _state.value.familyRoles.firstOrNull { it.memberHex.equals(memberHex, ignoreCase = true) } ?: return
        if (!canRemovePerson(target)) {
            _state.update { it.copy(familyPermissionsError = "You cannot remove this person.") }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client().removeFamilyMember(id, memberHex) }
            } catch (e: Exception) {
                _state.update { it.copy(familyPermissionsError = HumanError.forThrowable(e), isFamilyAdminBusy = false) }
                return@launch
            } finally {
                _state.update { it.copy(isFamilyAdminBusy = false) }
            }
            _state.update { it.copy(screen = Screen.SETTINGS) }
            loadPeoplePermissions()
            pushFamilyRosterInternal()
        }
    }

    /**
     * Revokes one device of a non-founder member (founder only).
     * There is no self-revoke path: a non-founder, a super user, or
     * anyone targeting the founder is refused here in plain words,
     * and a refusal from the box is surfaced, never silently dropped.
     */
    fun revokeDevice(memberHex: String, device: win.tinyweb.wire.NodeDevice) {
        val target = _state.value.familyRoles.firstOrNull { it.memberHex.equals(memberHex, ignoreCase = true) }
        if (target == null) {
            _state.update { it.copy(familyPermissionsError = "That person is no longer in the list.") }
            return
        }
        val founderHex = _state.value.householdFounderHex
        if (target.role == "founder" || (!founderHex.isNullOrBlank() && target.memberHex.equals(founderHex, ignoreCase = true))) {
            _state.update { it.copy(familyPermissionsError = "The founder's devices cannot be revoked.") }
            return
        }
        if (!isFamilyFounder()) {
            _state.update { it.copy(familyPermissionsError = "Only the founder can revoke a device.") }
            return
        }
        if (!canRevokeDeviceFor(target, device)) {
            _state.update { it.copy(familyPermissionsError = "That device cannot be revoked.") }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client().revokeDevice(id, memberHex, device.devicePubkey) }
            } catch (e: Exception) {
                _state.update { it.copy(familyPermissionsError = revokeRefusalMessage(e), isFamilyAdminBusy = false) }
                return@launch
            } finally {
                _state.update { it.copy(isFamilyAdminBusy = false) }
            }
            loadPeoplePermissions()
        }
    }

    /** The box's revoke refusal in plain words; the server's own reason wins when it sent one. */
    private fun revokeRefusalMessage(e: Exception): String {
        if (e is NodeHttpException) {
            when (e.serverError) {
                "Founder cannot be revoked" -> return "The founder's devices cannot be revoked."
                "Not the household founder", "Founder authorization required" ->
                    return "Only the founder can revoke a device."
            }
            e.serverError?.takeIf { it.isNotBlank() }?.let { return if (it.endsWith(".")) it else "$it." }
        }
        return HumanError.forThrowable(e)
    }

    /** Flips the monitoring master switch (founder only; the box refuses everyone else with 403). */
    fun setFamilyMonitoring(enabled: Boolean) {
        if (!isFamilyFounder()) {
            _state.update { it.copy(familyPermissionsError = "Only the founder can change this.") }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyPermissionsError = null, isChangingFamilyMonitoring = true) }
        scope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { client().setFamilyMonitoring(id, enabled) }
                _state.update { it.copy(familyMonitoring = stored) }
            } catch (e: Exception) {
                _state.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(isChangingFamilyMonitoring = false) }
            }
            loadPeoplePermissions()
        }
    }

    /** Sets the household display name (admin only on the box); empty names are refused here in plain words. */
    fun setHouseholdName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(familyPermissionsError = "Give the household a name first.") }
            return
        }
        if (!isFamilyAdminViewer()) {
            _state.update { it.copy(familyPermissionsError = "Only a household admin may rename the household.") }
            return
        }
        if (!FamilyLineCodec.isStorableText(trimmed)) {
            _state.update { it.copy(familyPermissionsError = ENTERED_HOUSEHOLD_NAME_SEPARATOR_MESSAGE) }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        scope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { client().setHouseholdConfigFull(id, null, trimmed) }
                when (val admission = householdNameAdmission(stored.householdName)) {
                    is HouseholdNameAdmission.Accepted -> {
                        updateFamily { it.copy(householdName = admission.name) }
                        _state.update { it.copy(householdName = admission.name, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                    }
                    is HouseholdNameAdmission.Absent ->
                        _state.update { it.copy(householdName = null, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                    is HouseholdNameAdmission.Refused -> {
                        android.util.Log.w("TinyWeb", "household name from the family box cannot be saved on this phone; keeping the last saved name")
                        _state.update { it.copy(familyPermissionsError = BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            } finally {
                _state.update { it.copy(isFamilyAdminBusy = false) }
            }
        }
    }

    /** Switch flip: PUT carries the kid's current level + the new monitored value. Renders stored values. */
    fun setFamilyMonitored(memberHex: String, monitored: Boolean) {
        val current = FamilyPermissions.setting(memberHex, _state.value.familyVisibility)
        if (current == null) {
            _state.update { it.copy(familyVisibilityError = "That person's settings have not loaded yet.") }
            return
        }
        val id = identity() ?: return
        _state.update { it.copy(familyVisibilityError = null, familyVisibilityNotice = null) }
        scope.launch {
            try {
                val written = withContext(Dispatchers.IO) { client().setFamilyVisibility(id, memberHex, current.level, monitored) }
                applyVisibilityWrite(written)
            } catch (e: Exception) {
                surfaceVisibilityRefusal(e); return@launch
            }
            loadPeoplePermissions()
        }
    }

    // ---- Backup key (Utility Room only, BK2) + recovery ----

    /** Loads the box's registered backup-key state; failures keep last-good and land in `backupKeyError`. */
    fun loadBackupKeyStatus() {
        val id = identity() ?: return
        if (!id.enrolled) return
        scope.launch { loadBackupKeyStatusInternal(id) }
    }

    private suspend fun loadBackupKeyStatusInternal(id: Identity) {
        _state.update { it.copy(isBackupKeyBusy = true) }
        try {
            val status = withContext(Dispatchers.IO) {
                try {
                    client().getBackupKey(id, id.memberHex())
                } catch (e: NodeHttpException) {
                    if (e.statusCode == 404) BackupKeyStatus() else throw e
                }
            }
            _state.update { it.copy(backupKeyStatus = status, backupKeyError = null) }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "backup key status failed: ${HumanError.detail(e)}")
            _state.update { it.copy(backupKeyError = HumanError.forThrowable(e)) }
        } finally {
            _state.update { it.copy(isBackupKeyBusy = false) }
        }
    }

    /**
     * Creates (or replaces) the backup key: fresh keypair, register it,
     * then build the encrypted file and hold it PENDING. Registration
     * alone is never shown as success — the save step comes first.
     */
    fun createBackupKey(passphrase: String) {
        val id = identity()
        val guard = backupCreateGuardError(passphrase, id != null && id.enrolled)
        if (guard != null) { _state.update { it.copy(backupKeyError = guard) }; return }
        if (_state.value.isBackupKeyBusy) return
        scope.launch {
            _state.update { it.copy(isBackupKeyBusy = true) }
            try {
                val now = System.currentTimeMillis() / 1000
                val data = withContext(Dispatchers.IO) {
                    var backup = Crypto.generateEd25519Keypair()
                    while (backup.first.contentEquals(id!!.memberPubkey)) backup = Crypto.generateEd25519Keypair()
                    val registration = BackupKeyRegistration.make(id, backup.first, now)
                    client().registerBackupKey(id, registration)
                    TinyWebBackupFile.make(id, backup.first, backup.second, passphrase, now).encoded()
                }
                _state.update { it.withPendingBackupFile(data) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "backup key create failed: ${HumanError.detail(e)}")
                _state.update { it.copy(backupKeyError = backupPlainMessage(e)) }
            } finally {
                _state.update { it.copy(isBackupKeyBusy = false) }
            }
        }
    }

    /** The member confirms the backup file is saved: only now is the new key treated as done. Reloads state. */
    fun confirmBackupFileSaved() {
        _state.update { it.afterConfirmBackupFileSaved() }
        loadBackupKeyStatus()
    }

    /** Drops the pending-save prompt without claiming success; registration stands, state is reloaded. */
    fun dismissPendingBackupFile() {
        _state.update { it.afterDismissPendingBackupFile() }
        loadBackupKeyStatus()
    }

    /** Removes the registered backup key (DELETE, no body). Saved backup files stop working. */
    fun removeBackupKey() {
        val id = identity()
        if (id == null || !id.enrolled) {
            _state.update { it.copy(backupKeyError = "Not connected to the family box.") }
            return
        }
        if (_state.value.isBackupKeyBusy) return
        scope.launch {
            _state.update { it.copy(isBackupKeyBusy = true) }
            try {
                withContext(Dispatchers.IO) { client().deleteBackupKey(id) }
                _state.update { it.copy(pendingBackupFileData = null, backupKeyError = null) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "backup key remove failed: ${HumanError.detail(e)}")
                _state.update { it.copy(backupKeyError = backupPlainMessage(e), isBackupKeyBusy = false) }
                return@launch
            } finally {
                _state.update { it.copy(isBackupKeyBusy = false) }
            }
            loadBackupKeyStatusInternal(id)
        }
    }

    /**
     * Recovers this member on a new phone, step for step as iOS: decrypt
     * the file, fresh device keypair (label "android"), backup-signed
     * blessing POSTed unsigned to the current node URL, and ONLY on box
     * acceptance persist the restored family and land on the House.
     * Nothing is written to FamilyStore before acceptance.
     */
    fun recoverWithBackup(fileBytes: ByteArray, passphrase: String, displayName: String) {
        val guard = backupRecoveryGuardError(displayName, passphrase)
        if (guard != null) { _state.update { it.copy(backupRecoveryError = guard) }; return }
        if (_state.value.isRecoveringWithBackup) return
        val name = displayName.trim()
        val nodeUrl = scannedBoxUrl()
        if (nodeUrl == null) {
            _state.update { it.copy(backupRecoveryError = NodeUrlGate.MISSING_MESSAGE) }
            return
        }
        scope.launch {
            _state.update { it.copy(isRecoveringWithBackup = true, backupRecoveryError = null) }
            try {
                val fam = withContext(Dispatchers.IO) {
                    val keys = TinyWebBackupFile.decoded(fileBytes).decrypt(passphrase)
                    val (devicePub, deviceSec) = Crypto.generateEd25519Keypair()
                    val now = System.currentTimeMillis() / 1000
                    val blessing = BackupBlessing.make(keys.memberPubkey, devicePub, "android", now, keys.backupSeed)
                    NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY).backupApprove(blessing)
                    // Positional Identity(member, memberSeed, device, deviceSeed, name, label, enrolled, nodeUrl).
                    val restored = Identity(keys.memberPubkey, keys.memberSeed, devicePub, deviceSec, name, "android", true, nodeUrl)
                    Family(restored, null, kind = FamilyKind.fromNodeBase(nodeUrl))
                }
                phone.addFamily(fam)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "backup recovery failed: ${HumanError.detail(e)}")
                _state.update { it.copy(backupRecoveryError = backupPlainMessage(e)) }
            } finally {
                _state.update { it.copy(isRecoveringWithBackup = false) }
            }
        }
    }

    /** Rows of the family list, by position; see [PhoneModel] for what each does. */
    fun forgetFamily(index: Int) { _state.value.families.getOrNull(index)?.let { phone.forgetFamily(it.id) } }

    fun switchFamily(index: Int) { _state.value.families.getOrNull(index)?.let { phone.switchFamily(it.id) } }

    fun addFamily() = _state.update { it.copy(screen = Screen.ADD_FAMILY, pairingCode = null) }

    fun setEnabledApps(apps: List<String>) {
        val id = identity() ?: return
        run {
            val (code, body) = client().setHouseholdConfig(id, apps)
            if (code in 200..299) {
                val stored = try { win.tinyweb.wire.FamilyAdmin.parseHouseholdConfig(body) } catch (e: Exception) { null }
                val admission = householdNameAdmission(stored?.householdName)
                val acceptedName = (admission as? HouseholdNameAdmission.Accepted)?.name
                if (acceptedName != null && family()?.displayHouseholdName != acceptedName) {
                    updateFamily { it.copy(householdName = acceptedName) }
                }
                if (admission is HouseholdNameAdmission.Refused) {
                    android.util.Log.w("TinyWeb", "household name from the family box cannot be saved on this phone; keeping the last saved name")
                }
                _state.update {
                    it.copy(
                        enabledApps = stored?.enabledApps ?: apps,
                        configRefusal = if (admission is HouseholdNameAdmission.Refused) BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE else null,
                        notice = "Household sections updated.",
                        householdName = acceptedName ?: it.householdName,
                        datasetKind = stored?.datasetKind ?: it.datasetKind,
                    )
                }
            } else if (!configRefusalShown) {
                configRefusalShown = true
                android.util.Log.w("TinyWeb", "settings: household config refused: ${HumanError.detail(code, body)}")
                _state.update { it.copy(configRefusal = HumanError.forHttp(code, body)) }
            }
        }
    }

    fun resetAll() = phone.resetAll()
}
