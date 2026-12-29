package win.tinyweb.tinyweb

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Capabilities
import win.tinyweb.wire.Capability
import win.tinyweb.wire.NeighborhoodFounding
import win.tinyweb.wire.Chat
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.ChatMediaError
import win.tinyweb.wire.ChatMediaState
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Digests
import win.tinyweb.wire.Chores
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.ConversationSummary
import win.tinyweb.wire.GroupMessagePayload
import win.tinyweb.wire.HouseAnnouncements
import win.tinyweb.wire.NodeAnnouncement
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.FamilyMonitoring
import win.tinyweb.wire.FamilyNeighborhood
import win.tinyweb.wire.HouseholdMemberDevices
import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.FrontDoorInbox
import win.tinyweb.wire.Hex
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
import win.tinyweb.wire.ChatReaders
import win.tinyweb.wire.MonitoringChat
import win.tinyweb.wire.MonitoringChatRow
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
import win.tinyweb.wire.NodePhotoComment
import win.tinyweb.wire.NodePhotoPost
import win.tinyweb.wire.NodeWallPhoto
import win.tinyweb.wire.Photos
import win.tinyweb.wire.BackupBlessing
import win.tinyweb.wire.BackupFileError
import win.tinyweb.wire.BackupKeyError
import win.tinyweb.wire.BackupKeyStatus
import win.tinyweb.wire.TinyWebBackupFile
import win.tinyweb.wire.PayloadV2
import win.tinyweb.wire.Records
import win.tinyweb.wire.SenderSession
import win.tinyweb.wire.NodeUrlGate
import win.tinyweb.wire.NotConnectedException
import win.tinyweb.wire.NodeUrlMissingException
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryCodeException
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.PendingPresenceEnrollment
import win.tinyweb.wire.Presence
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
import win.tinyweb.wire.Games
import win.tinyweb.wire.NeighborhoodGuestVisit

data class ReactionBadge(val emoji: String, val count: Int, val mine: Boolean, val actors: List<String>)

data class ChatLine(
    val id: String, val text: String?, val mine: Boolean, val senderName: String,
    val timestamp: Long, val undecryptable: Boolean = false,
    val reactions: List<ReactionBadge> = emptyList(),
    val replyToId: String? = null, val replyPreview: String? = null,
    /** Blob id (hex) of attached chat media, when the sealed payload was a DirectMessage carrying media_ref. Direct threads only. */
    val mediaRefHex: String? = null,
    /** What shows beneath one of your messages ("Delivered", "Not Delivered"), or null. */
    val delivery: Delivery? = null,
    /** Set on a text still in this phone's outbox: not yet in what the box lists. */
    val localId: String? = null,
    /** This phone has no key for it. */
    val lacksKey: Boolean = false,
)

/** How the page before the messages on screen is coming along. */
enum class OlderLoad { IDLE, LOADING, FAILED }

/** The words beneath your own message, as iOS Messages has them. */
enum class Delivery(val words: String?) { SENDING(null), DELIVERED("Delivered"), NOT_DELIVERED("Not Delivered") }

/**
 * One text on its way from this phone. It shows in the chat at once. The
 * signed message is built once and kept, so trying again sends the very
 * same bytes, which the box takes as a duplicate if the first try landed.
 */
data class OutgoingText(
    val localId: String,
    /** The chat it belongs to ([UiState.chatContext]). */
    val context: String,
    val text: String,
    val createdAt: Long,
    val status: OutgoingStatus = OutgoingStatus.SENDING,
    val partnerHex: String? = null,
    val groupIdHex: String? = null,
    val groupMembersHex: List<String> = emptyList(),
    val replyId: String? = null,
    val replyTimestamp: Long = 0L,
    /** The built message, once built; null until then, or after the box refused it (so a retry builds anew). */
    val message: win.tinyweb.wire.TinyMessage? = null,
    /** The id the box's copy will have ([ThreadIds.itemId]), once built. */
    val itemId: String? = null,
    /**
     * Ids of copies sent without an answer, so they may be on the box.
     * The box refuses a resend older than a minute, so before a new copy
     * goes out the app looks for these in the chat; one found there is
     * the message, delivered.
     */
    val maybeLandedIds: List<String> = emptyList(),
)

enum class OutgoingStatus { SENDING, SENT, FAILED }

/** One message's resolved chat media, keyed by blob id hex (mirrors iOS ChatMediaResolution). */
data class ChatMediaResolutionUi(
    val state: ChatMediaState,
    val kind: String? = null,
    val errorMessage: String? = null,
)

/** Every screen. Which one opens from where, and back, is in Tabs.kt and Navigation.kt. */
enum class Screen {
    // Before the tabs: joining a family, or setting one up.
    FIRST_RUN, PENDING, ADD_FAMILY, SCAN_ENTRY,
    // The first screen of each tab (AppTab).
    CHATS, PHOTO_WALL, CALENDAR, GAMES, MORE,
    // Opened from them. PROFILE is one person, to message and call them;
    // PERSON is what that person may do, in the settings.
    CHAT, PROFILE, PHOTO_DETAIL, GAME_MATCH, TROPHY_SHELF, TV_PLAYER,
    ADD_SOMEONE, FAMILY_MAP, SETTINGS, PERSON, MONITORING_MEMBER, MONITORING_THREAD, NEIGHBORHOODS,
    // Inside a neighborhood, which has one page in place of the tabs.
    NEIGHBORHOOD_HOME, MEMBER_FAMILIES, STREET,
}

/** A missed call, shown in Chats and on that person's screen (persisted per family on this device). */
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
    /** The screen last gone to; what is drawn is [shownScreen]. */
    val screen: Screen = Screen.FIRST_RUN,
    /** Where a screen with more than one way in was opened from; null for its usual way back. */
    val cameFrom: Screen? = null,
    val nodeUrl: String = "",
    val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val pairingCode: String? = null, val enrollmentStatus: String? = null,
    val members: List<NodeUser> = emptyList(), val groups: List<NodeGroup> = emptyList(),
    /** Direct threads from GET /messages/conversations (iOS loadConversations). */
    val conversations: List<ConversationSummary> = emptyList(),
    val bulletin: NodeGroup? = null, val badges: Map<String, Int> = emptyMap(),
    /** The last message of each chat, for the list of chats, kept like [badges]. */
    val newestLines: Map<String, NewestLine> = emptyMap(),
    val chatTitle: String = "", val chatContext: String = "", val chatGroup: NodeGroup? = null,
    val chatPartner: NodeUser? = null, val profileMember: NodeUser? = null,
    val chatLines: List<ChatLine> = emptyList(), val replyTo: ChatLine? = null,
    /** Where the open chat goes on further back; empty at its beginning. */
    val chatOlder: String = "", val chatOlderLoad: OlderLoad = OlderLoad.IDLE,
    /** How many of [chatLines] were read by scrolling up. */
    val chatLinesOnTop: Int = 0,
    val events: List<NodeClient.EventRow> = emptyList(),
    // RSVPs: latest answer per member for each event, by event id hex.
    val rsvpsByEvent: Map<String, List<NodeEventRsvp>> = emptyMap(),
    // Plain-words failure loading or posting answers for one event, by event id hex.
    val rsvpErrorsByEvent: Map<String, String> = emptyMap(),
    // Event ids whose own answer is currently being posted.
    val rsvpPostingEventIds: Set<String> = emptySet(),
    // Chores (definitions 181, updates 182): the folded chart from GET /chores, in the box's order.
    val chores: List<NodeChore> = emptyList(),
    // Last chore-chart fetch failure, shown on the chart itself; known-good chores are kept on failure.
    val choresError: String? = null,
    // Plain failure for the last chore action (add, mark done, confirm, send back, delete); null when it went through.
    val choreNotice: String? = null,
    // Chore ids (or "new" for the composer) whose action is currently being posted.
    val chorePostingIds: Set<String> = emptySet(),
    // Flat family roles from GET /family/roles; parents are founders and super users.
    val familyRoles: List<NodeFamilyRole> = emptyList(),
    // Announcements (type 179): newest first, from GET /announcements merged with /content/recent.
    val announcements: List<NodeAnnouncement> = emptyList(),
    // Last announcement-load failure; known-good announcements are kept on failure.
    val announcementsError: String? = null,
    // Plain failure for the announcement composer (post refused, etc.); null when the last post went through.
    val intercomNotice: String? = null,
    /** A computer's sign-in code scanned here, waiting for the person to say yes or no. */
    val webSigninRequest: win.tinyweb.wire.WebSigninRequest? = null,
    /** Why a computer's sign-in did not go through, said in Settings. */
    val webSigninMessage: String? = null,
    /** Where the family's box is, for Settings ([BoxAddressController]). */
    val boxAddress: BoxAddressState = BoxAddressState(),
    /** The computers this member let in from this phone's family. */
    val webPasses: List<win.tinyweb.wire.WebPassRow> = emptyList(),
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
    /** The box being set up asks for the code it shows. */
    val setupNeedsCode: Boolean = false,
    val setupFresh: Boolean? = null, val scannedJoinInvite: String? = null,
    val scannedInviteId: String? = null,
    val bleJoinerMessage: String? = null, val bleParentMessage: String? = null,
    val nearbyJoiners: List<NearbyJoinerUi> = emptyList(),
    val isPresenceApproving: Boolean = false, val approvingAddress: String? = null, val joinApprovalStatus: String? = null,
    val parentInviteId: String? = null, val parentInviteCreatedAt: Long = 0L, val expectedJoinerName: String? = null,
    /** The box's still-pending requests to join this family (`GET /enroll/pending`), as last read. */
    val joinRequests: List<win.tinyweb.wire.PendingInfo> = emptyList(),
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
    /** A phone was just taken off this person, whose backup file could still bring them back on a new one. */
    val backupAfterRevoke: BackupAfterRevoke? = null,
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
    val monitoringChats: List<MonitoringChatRow> = emptyList(),
    val monitoringFlags: List<MonitoringFlag> = emptyList(),
    val monitoringFeed: List<MonitoringRecord> = emptyList(),
    val monitoringTexts: Map<Long, String> = emptyMap(),
    val monitoringPreviews: Map<MonitoringChat, String> = emptyMap(),
    val monitoringNotViewable: Boolean = false,
    val monitoringError: String? = null,
    val monitoringThreadChat: MonitoringChat? = null,
    val monitoringThreadRecords: List<MonitoringRecord> = emptyList(),
    val monitoringThreadTexts: Map<Long, String> = emptyMap(),
    /** The photo or video of a message in the thread, by its record. */
    val monitoringThreadMedia: Map<Long, String> = emptyMap(),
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
    /** Photos a comment is on its way to; their composer waits. */
    val feedCommentPosting: Set<String> = emptySet(),
    val couchChatSending: Boolean = false,
    val photoImages: Map<String, android.graphics.Bitmap> = emptyMap(),
    val wallPhotoFailedIds: Set<String> = emptySet(),
    val photoDetailBlobId: String = "",
    // Chat media (direct threads): per-blob resolution, decrypted images, local video files, send flag.
    val chatMediaByBlob: Map<String, ChatMediaResolutionUi> = emptyMap(),
    val chatMediaImages: Map<String, android.graphics.Bitmap> = emptyMap(),
    val chatMediaVideoUris: Map<String, String> = emptyMap(),
    val isSendingChatMedia: Boolean = false,
    /** Texts sent from this phone that the box does not list yet, every chat of this family. */
    val outbox: List<OutgoingText> = emptyList(),
    /**
     * Who else reads each chat with one person, by that person's key, as
     * the box last said. It says so with the chat's messages.
     */
    val chatReaders: Map<String, ChatReaders> = emptyMap(),
    /** A game chat line is on its way: Send stays off until it lands or fails. */
    val isSendingGameChat: Boolean = false,
    // Remote invites (link + 3 words): founder card in Add someone, joiner card on first run.
    val remoteAddEnabled: Boolean? = null,
    // What this phone's person may do, as the box last said (people,
    // chores, visits and families carry their own). Empty until it has.
    val announcementsCan: Capabilities = Capabilities.NONE,
    val choresCan: Capabilities = Capabilities.NONE,
    val houseCan: Capabilities = Capabilities.NONE,
    val monitoringCan: Capabilities = Capabilities.NONE,
    val remoteAddCan: Capabilities = Capabilities.NONE,
    val approvalsCan: Capabilities = Capabilities.NONE,
    val neighborhoodCan: Capabilities = Capabilities.NONE,
    val remoteInviteStatus: RemoteInviteRecord? = null,
    val remoteInviteWords: List<String>? = null,
    val remoteInviteLink: String? = null,
    val remoteInviteError: String? = null,
    val isRemoteInviteBusy: Boolean = false,
    val remoteJoinLink: RemoteInviteLink? = null,
    val remoteJoinError: String? = null,
    /** The "Join with a link" card is open (tapped, or a link came in). */
    val remoteJoinOpen: Boolean = false,
    // Backup key (Settings, BK2): registered state, plain-words error, busy flag.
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
    val frontDoorInbox: FrontDoorInbox? = null,
    val frontDoorInboxError: String? = null,
) {
    val identity: Identity? get() = families.getOrNull(activeFamily)?.identity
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
 * The other people in the family: every member except the viewer, who
 * never stands in their own list. Case-insensitive; a null/unknown
 * viewer excludes nothing.
 */
fun otherMembers(members: List<NodeUser>, myMemberHex: String?): List<NodeUser> =
    members.filter { !it.pubkeyHex.equals(myMemberHex, ignoreCase = true) }

/** True when [memberHex] is the viewer's own member pubkey (case-insensitive). */
fun isThisMember(memberHex: String, myMemberHex: String?): Boolean =
    memberHex.equals(myMemberHex, ignoreCase = true)

/** Enrolled members who can be added to [group]: everyone not already in it (case-insensitive). */
fun groupMemberCandidates(members: List<NodeUser>, group: NodeGroup): List<NodeUser> =
    members.filter { user -> group.membersHex.none { it.equals(user.pubkeyHex, ignoreCase = true) } }

/** True when [group] is the family bulletin (the all-family group selected by [bulletinGroup]). */
fun isBulletinGroup(group: NodeGroup, bulletin: NodeGroup?): Boolean =
    bulletin != null && group.groupIdHex.equals(bulletin.groupIdHex, ignoreCase = true)

/**
 * The bulletin, matching iOS `House.bulletinGroup`: the group the box
 * marks as this dataset's own (`"bulletin": true`) — the family's
 * chat or the neighborhood's. The box
 * creates it and keeps its members in step with the family or roster,
 * so the phone never guesses from member sets: a hand-made group is
 * never promoted. Null until the box has one. Selection only.
 */
fun bulletinGroup(groups: List<NodeGroup>): NodeGroup? = groups.firstOrNull { it.isBulletin }

/**
 * The one member-to-device lookup for calls, owned here next to
 * [bulletinGroup]. Every call site resolves a member's phone through
 * this resolver; no caller re-derives the lookup. The resolver is
 * parameterized by group id, and each caller owns supplying its own
 * group scope: 1:1 calls and passing the TV remote supply the bulletin
 * (via [callDeviceHexForBulletinMember]), group calls supply their
 * explicit group id (via [callDeviceHexForMember]). Never select the
 * bulletin on a group call's behalf: that would borrow bulletin scope
 * into an arbitrary group.
 *
 * Device-count choice, stated rather than inherited: the FIRST device
 * the box lists for the member, in the box's distribution order. The
 * call machines address exactly one device per member, so ringing
 * every trusted device (the iPhone fan-out) would mean widening the
 * call invite itself — a deliberate separate change, not a silent
 * difference smuggled in here.
 *
 * Failure is honest: a miss returns null and the caller refuses, and
 * box errors propagate to the caller's own error surface. There is no
 * fallback roster (household devices include revoked rows and answer
 * a different question).
 */
fun callDeviceHexForMember(client: NodeClient, identity: Identity, groupIdHex: String, memberHex: String): String? =
    client.groupShareRecipients(identity, groupIdHex).devices
        .firstOrNull { it.first.equals(memberHex, ignoreCase = true) }?.second

/**
 * The bulletin-scoped lookup for the callers that own bulletin scope
 * (1:1 calls, TV remote passes). [knownBulletinGroupIdHex] is the
 * caller's cached bulletin id, or null; [freshBulletinGroupIdHex]
 * supplies `bulletinGroup(client.groups(identity))?.groupIdHex` from
 * a fresh `GET /groups`, which the caller owns.
 *
 * On a share-recipients miss this retries exactly once after a fresh
 * `GET /groups`: that fetch is what makes the box reconcile bulletin
 * membership, so a member who just joined can be found on the retry.
 * The retry belongs to the bulletin path only — ordinary groups are
 * not reconciled by `GET /groups`, so an explicit-group lookup
 * ([callDeviceHexForMember]) never retries. A second miss returns
 * null; there is no loop and no fallback roster.
 */
fun callDeviceHexForBulletinMember(
    client: NodeClient,
    identity: Identity,
    memberHex: String,
    knownBulletinGroupIdHex: String?,
    freshBulletinGroupIdHex: () -> String?,
): String? {
    val groupIdHex = knownBulletinGroupIdHex ?: freshBulletinGroupIdHex() ?: return null
    callDeviceHexForMember(client, identity, groupIdHex, memberHex)?.let { return it }
    val retryGroupIdHex = freshBulletinGroupIdHex() ?: return null
    return callDeviceHexForMember(client, identity, retryGroupIdHex, memberHex)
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

/** The state after leaving a group: conversation closed, back on the list of chats. */
fun leftGroupState(state: UiState, groups: List<NodeGroup>, bulletin: NodeGroup?): UiState =
    state.copy(
        groups = groups, bulletin = bulletin,
        chatGroup = null, chatPartner = null, chatLines = emptyList(), chatOlder = "", chatLinesOnTop = 0, replyTo = null,
        screen = Screen.CHATS,
    )

/** Which announcement shows at the top of Chats at [now]: the newest still showing and not closed (iOS `HouseAnnouncements.bannerCandidate`). */
fun houseAnnouncementBanner(announcements: List<NodeAnnouncement>, closedIds: Set<String>, now: Long): NodeAnnouncement? =
    HouseAnnouncements.bannerCandidate(announcements, closedIds, now)

/** Shown when a knock is tried before the family's founder is known. */
const val FAMILY_NOT_LOADED_FOR_KNOCK = "Your family's details are still loading. Try knocking again in a moment."

/** What the composer says when nothing is typed, or null to ask the box, which says how long one may be. */
fun announcementPostNotice(text: String): String? =
    if (text.isBlank()) "Write something to announce." else null

/** Author label for the banner: the member's name, or a plain "Announcement" when unknown/empty. */
fun announcementAuthorName(members: List<NodeUser>, announcement: NodeAnnouncement): String {
    if (announcement.memberPubkey.isBlank()) return "Announcement"
    return members.firstOrNull { it.pubkeyHex.equals(announcement.memberPubkey, ignoreCase = true) }?.username
        ?: "Announcement"
}

/** Flag-count badge for one member row; 0 (no badge) when absent. Lookup is case-insensitive. */
fun monitoringBadgeCount(counts: Map<String, Int>, memberHex: String): Int =
    counts.entries.firstOrNull { it.key.equals(memberHex, ignoreCase = true) }?.value ?: 0

/** Why a message in [chat] shows without its words. */
fun monitoringUnopenedNote(chat: MonitoringChat?, members: List<NodeUser>): String =
    if (chat is MonitoringChat.Direct && memberForDirectChat(members, chat.withHex) == null) MonitoringLogic.unopenedNeighborNote
    else MonitoringLogic.unopenedNote

/** Who a kid's chat is with, in the parent's list. */
fun monitoringChatTitle(row: MonitoringChatRow, members: List<NodeUser>): String =
    row.people.joinToString(", ") { memberForDirectChat(members, it)?.username ?: "Someone in another family" }

/** Who reads the open chat besides the two in it; null when nobody does, and in a group. */
fun chatReadersNote(s: UiState): String? {
    val partner = s.chatPartner ?: return null
    return s.chatReaders[partner.pubkeyHex.lowercase()]?.note { memberForDirectChat(s.members, it)?.username }
}

/**
 * The private-chat rows among a GET /messages/conversations answer.
 * The box's row carries only a partner key, and an older box also
 * counts group posts (bulletin, other groups) as private chats. A
 * private chat always has another member's 32-byte key as partner,
 * so these rows are group posts, never a private chat, and are left
 * out: the viewer as their own partner (their own group posts), a
 * partner that is one of [groups]' ids, and a key of the wrong size.
 */
fun directConversations(
    rows: List<ConversationSummary>,
    myMemberHex: String,
    groups: List<NodeGroup>,
): List<ConversationSummary> = rows.filter { row ->
    val partnerHex = Hex.encode(row.partnerPubkey)
    row.partnerPubkey.size == 32 &&
        !partnerHex.equals(myMemberHex, ignoreCase = true) &&
        groups.none { it.groupIdHex.equals(partnerHex, ignoreCase = true) }
}

/** Resolves a DM partner from the enrolled member list (case-insensitive pubkey hex). */
fun memberForDirectChat(members: List<NodeUser>, partnerHex: String): NodeUser? =
    members.firstOrNull { it.pubkeyHex.equals(partnerHex, ignoreCase = true) }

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

/**
 * A backup file holds the member's own key and can be tried offline for as
 * long as someone likes, so only the passphrase's length protects it.
 * Files made with a shorter one still open.
 */
const val BACKUP_PASSPHRASE_MIN = 12
const val BACKUP_PASSPHRASE_SHORT = "Use at least twelve characters. A few words you will remember work well."

/** Create-flow guard, in plain words; null when the create may proceed. */
fun backupCreateGuardError(passphrase: String, connected: Boolean): String? = when {
    passphrase.isEmpty() -> "Choose a passphrase for your backup file."
    passphrase.trim().length < BACKUP_PASSPHRASE_MIN -> BACKUP_PASSPHRASE_SHORT
    !connected -> HumanError.NOT_CONNECTED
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
const val HELPER_CAPTION: String = "You help run this family"

/** Shown when a family record cannot be saved; the change stays only in this session. */
const val STORE_UNSAVEABLE_MESSAGE: String =
    "Saved families on this phone couldn't be saved. Restart the app to try again."

/** Shown when one change can't be saved: it is not kept, and everything else still saves. */
const val STORE_CHANGE_REFUSED_MESSAGE: String =
    "That change couldn't be saved on this phone, so it wasn't kept."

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
 * The people a viewer can write to: every member except the viewer, and
 * none at all for a helper, who has the groups only.
 */
fun peopleForViewer(members: List<NodeUser>, myMemberHex: String?, isHelper: Boolean): List<NodeUser> =
    if (isHelper) emptyList() else otherMembers(members, myMemberHex)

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
    /** The games room and every table in it. */
    val games = GamesController(Host(), LobbyBesideTheGames())
    val choreChart = ChoresController(Host(), ::keepRoles)
    val calendar = EventsController(Host())
    val intercom = AnnouncementsController(Host())
    val webSignin = WebSigninController(Host())
    val boxAddress = BoxAddressController(Host())
    val photos = PhotosController(Host())
    val backupKeys = BackupKeysController(Host())
    val watch = WatchController(Host())
    val monitoring = MonitoringController(Host(), { groupSessions }, ::memberDisplayName)
    val people = PeopleController(Host(), BesidePeople())
    val location = LocationController(Host(), phone)
    val remoteInvites = RemoteInvitesController(Host(), ::boxUrl)
    val joining = JoiningController(Host(), phone, WhileJoining())
    val lettingIn = LettingInController(Host(), WhileLettingIn())
    private val relay = RelayServers(Host())
    val missed = MissedCallsController(Host())
    val groupCalls = GroupCallsController(Host(), CallsHere(), relay)
    val calls = CallsController(Host(), CallsHere(), relay, missed, groupCalls)
    val lobby = LobbyController(Host(), CallsHere(), relay)
    val chats = ChatsController(Host(), BesideChats())
    private val neighborhoodActions = NeighborhoodActions(Host())
    val hood = NeighborhoodController(Host(), Ties(), neighborhoodActions)
    val frontDoor = FrontDoorController(Host(), Ties(), neighborhoodActions)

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
            calls.startCallPolling()
            loadHouse()
        } else {
            joining.resume()
        }
    }

    /**
     * This family goes off screen: everything that runs stops and its
     * live call or lobby ends. What it has loaded stays; the next visit
     * starts at the first tab.
     */
    internal fun leaveScreen() {
        markOnScreenSeen()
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
        joining.stop(); watch.stopTvPolling(); watch.cancelTvAutoOff(); calls.stopCallPolling(); games.stopPolling()
        lettingIn.closeParentInvite(); missed.stopVoiceNotePlayback()
        groupCalls.stop(); calls.stop(); lobby.stop()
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

    private fun client(fam: Family? = family()): NodeClient {
        // While the on-disk store is unreadable no wire call may proceed
        // on an in-memory identity (shim-familystore-fatal-visible).
        if (phone.storeIsFatal) throw FamilyStoreOpenException()
        val url = nodeUrlFor(fam) ?: throw NodeUrlMissingException()
        val c = NodeClient(url, BuildConfig.TW_DEV_KEY, fam?.tlsCertSha256)
        // Verified rotation write-back (shim-pin-lifecycle): this is the one
        // traffic construction site, so it is the one place a system-verified
        // rotation reaches the pin record's owner, keyed by family id.
        // A family saved without a pin (a recovery by an older version of
        // the app) gets one the same way, only from a verified certificate.
        val famId = fam?.id
        if (famId != null) {
            c.onVerifiedPinRotation = { newPin -> phone.persistVerifiedPin(famId, newPin) }
            c.vouching = PrefsBoxVouching(app, famId)
        }
        return c
    }

    private fun boxUrl(): String = nodeUrlFor() ?: throw NodeUrlMissingException()

    /** This family's client at another base of its own box: the box itself, or a neighborhood on it. */
    private fun clientAt(base: String): NodeClient =
        client(family()?.let { it.copy(identity = it.identity.copy(nodeBaseUrl = base)) })

    private fun persist() = phone.persist()

    private fun updateFamily(transform: (Family) -> Family) {
        val id = familyId ?: return
        phone.updateFamily(id) { if (neighborhoodUrl == null) transform(it) else it.updatedInNeighborhood(neighborhoodUrl, transform) }
    }

    private fun run(block: suspend () -> Unit) = runWithError(block, ::surface)

    private fun runWithError(block: suspend () -> Unit, onError: (Exception) -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        reporting(onError, always = { _state.update { it.copy(busy = false) } }) {
            withContext(Dispatchers.IO) { block() }
        }
    }

    /**
     * The one way this app does something on the box for a person.
     * [work] gets the signed-in identity; having none is a failure like
     * any other: returning quietly made a tap do nothing and say nothing. Any failure goes to [failing], the screen's
     * own error spot. [always] runs last, whatever happened.
     */
    private fun request(
        failing: (Exception) -> Unit = ::surface,
        always: () -> Unit = {},
        work: suspend (Identity) -> Unit,
    ) {
        val id = identity()
        reporting(failing, always) { work(id ?: throw NotConnectedException()) }
    }

    /** This phone's identity inside [run], or the same worded failure. */
    private fun signedIn(): Identity = identity() ?: throw NotConnectedException()

    /** This family or neighborhood, as its features' controllers see it. */
    private inner class Host : FeatureHost {
        override val app get() = this@AppViewModel.app
        override val scope get() = this@AppViewModel.scope
        override val state get() = this@AppViewModel.state
        override val isOnScreen get() = this@AppViewModel.isOnScreen
        override val neighborhoodUrl get() = this@AppViewModel.neighborhoodUrl
        override fun update(change: (UiState) -> UiState) = _state.update(change)
        override fun client() = this@AppViewModel.client()
        override fun identity() = this@AppViewModel.identity()
        override fun signedIn() = this@AppViewModel.signedIn()
        override fun family() = this@AppViewModel.family()
        override fun updateFamily(change: (Family) -> Family) = this@AppViewModel.updateFamily(change)
        override fun storeBecameFatal(e: FamilyStoreOpenException) = enterStoreFatal(e)
        override fun run(block: suspend () -> Unit) = this@AppViewModel.run(block)
        override fun runWithError(block: suspend () -> Unit, onError: (Exception) -> Unit) =
            this@AppViewModel.runWithError(block, onError)
        override fun request(failing: ((Exception) -> Unit)?, always: () -> Unit, work: suspend (Identity) -> Unit) =
            this@AppViewModel.request(failing ?: ::surface, always, work)
    }

    private inner class LobbyBesideTheGames : GameRoomLobby {
        override fun refresh() { groupCalls.refreshGroupCallNotes(); lobby.refreshLobbyPresence() }
        override suspend fun refreshPresence() = lobby.refreshLobbyPresenceSuspending()
        override suspend fun refreshCallNotes() = groupCalls.refreshGroupCallNotesSuspending()
        override fun minimizeCall() { if (_state.value.inGroupCall) groupCalls.setGroupCallMinimized(true) }
    }

    private inner class BesidePeople : BesideThePeople {
        override fun keepRoles(roles: List<NodeFamilyRole>) = this@AppViewModel.keepRoles(roles)
        override fun visibilityReply(client: NodeClient, id: Identity) = familyVisibilityReply(client, id)
        override suspend fun loadFlagCounts(id: Identity) = monitoring.loadMonitoringFlagCountsInternal(id)
    }

    private inner class WhileJoining : BesideJoining {
        override suspend fun loadHouseNow() = loadHouseInternal()
        override fun abandon() = phone.abandonPendingFamily(this@AppViewModel)
        override fun closeNeighborhood() = this@AppViewModel.closeNeighborhood()
    }

    private inner class WhileLettingIn : BesideLettingIn {
        override fun boxUrl() = nodeUrlFor()
        override suspend fun loadHouseNow() = loadHouseInternal()
        override fun askAgainIfRefused(e: Exception) = this@AppViewModel.askAgainIfRefused(e)
    }

    private inner class CallsHere : CallsPhone {
        override val scope get() = phone.scope
        override val canCall get() = this@AppViewModel.canCall
        override val hasOneToOneCall get() = calls.isBusy
        override fun hasCallElsewhere() = phone.hasCall(outside = this@AppViewModel)
        override fun showsThisCall() = phone.callModel.value === this@AppViewModel
        override fun isOnScreen() = phone.isOnScreen
        override fun callChanged() = phone.callChanged(this@AppViewModel)
        override suspend fun leaveLobbies(callLabel: String) = phone.leaveLobbies(callLabel)
        override fun loadHouse() = this@AppViewModel.loadHouse()
    }

    private inner class BesideChats : BesideTheChats {
        override val groupSessions get() = this@AppViewModel.groupSessions
        override fun save() = persist()
        override fun groupOpened() = groupCalls.refreshGroupCallNotes()
    }

    private inner class Ties : NeighborhoodTies {
        override fun baseUrl() = boxUrl()
        override fun primaryBase() = NeighborhoodUrls.primaryBase(baseUrl())
        override fun clientAt(base: String) = this@AppViewModel.clientAt(base)
        override fun householdFounder() = this@AppViewModel.householdFounder()
        override fun reloadMembers(url: String) { neighborhoodModel(url)?.hood?.loadNeighborhoodMembers() }
        override fun reloadFrontDoor() = (home ?: this@AppViewModel).frontDoor.loadFrontDoorInbox()
        override suspend fun reloadNeighborhoods() = (home ?: this@AppViewModel).askNeighborhoods()
        override suspend fun askIfLeft(url: String, notice: String) = (home ?: this@AppViewModel).askIfLeft(url, notice)
        override suspend fun <T> onTheFamilysTime(work: suspend () -> T): T =
            (home ?: this@AppViewModel).scope.async { work() }.await()
    }

    /** Where every action's failure is caught. */
    private fun reporting(failing: (Exception) -> Unit, always: () -> Unit, work: suspend () -> Unit) {
        scope.launch {
            try { work() }
            catch (e: FamilyStoreOpenException) {
                // Store-open failures block the app; they are never a
                // per-action error over an assumed empty store.
                enterStoreFatal(e)
            }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { failing(e); askAgainIfRefused(e) }
            finally { always() }
        }
    }

    /** The box said no, so what this phone held about who may do what is out of date. */
    private fun askAgainIfRefused(e: Exception) {
        if ((e is NodeHttpException && e.statusCode == 403) || e is BoxRefusal) refreshPermissions()
    }

    private var permissionsJob: kotlinx.coroutines.Job? = null

    /**
     * Asks the box again what this person may do, in the house and in the
     * neighborhood on screen: on coming back to the app, after a refusal,
     * and when their role changes. It touches no error spot, so a refusal
     * on screen stays there to be read; a failed read leaves the last answer.
     */
    fun refreshPermissions() {
        val house = home ?: this
        house.rereadPermissions()
        (if (home != null) this else house._openNeighborhood.value)?.rereadPermissions()
    }

    private fun rereadPermissions() {
        val id = identity() ?: return
        if (!id.enrolled) return
        permissionsJob?.cancel()
        permissionsJob = scope.launch {
            reread("announcements") { it.announcements(id) }?.let { read -> _state.update { it.copy(announcementsCan = read.can) } }
            if (isClan()) {
                reread("member families") { it.neighborhoodMembers(id) }?.let { read ->
                    _state.update { it.copy(neighborhoodMembers = read.members.ifEmpty { it.neighborhoodMembers }, neighborhoodCan = read.can) }
                }
                hood.refreshHostPendingVisits()
                return@launch
            }
            reread("roles") { it.familyRoles(id) }?.let { read -> _state.update { it.copy(familyRoles = read) } }
            try { askNeighborhoods() } catch (e: FamilyStoreOpenException) { enterStoreFatal(e) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "permissions: neighborhoods not read again: ${HumanError.detail(e)}")
            }
            reread("chores") { it.chores(id) }?.let { read -> _state.update { it.copy(chores = read.rows, choresCan = read.can) } }
            reread("house settings") { it.householdConfigFull(id) }?.let { read -> _state.update { it.copy(houseCan = read.can) } }
            reread("remote invites") { it.remoteAdd(id) }?.let { read -> _state.update { it.copy(remoteAddEnabled = read.enabled, remoteAddCan = read.can) } }
            reread("monitoring") { it.familyMonitoring(id) }?.let { read -> _state.update { it.copy(familyMonitoring = read, monitoringCan = read.can) } }
            reread("visibility") { familyVisibilityReply(it, id) }?.let { read ->
                _state.update { it.copy(familyVisibility = read.settings, familyVisibilityMonitoringEnabled = read.monitoringEnabled) }
            }
            if (_state.value.watchItems.isNotEmpty()) {
                reread("shelf") { it.watchItems(id) }?.let { read -> _state.update { it.copy(watchItems = read) } }
            }
        }
    }

    private suspend fun <T : Any> reread(what: String, read: (NodeClient) -> T): T? = try {
        withContext(Dispatchers.IO) { read(client()) }
    } catch (e: FamilyStoreOpenException) { enterStoreFatal(e); null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        android.util.Log.w("TinyWeb", "permissions: $what not read again: ${HumanError.detail(e)}")
        null
    }

    /** The whole family's settings for whoever may use monitoring; anyone else reads their own. */
    private fun familyVisibilityReply(client: NodeClient, id: Identity) =
        if (Capability.USE in _state.value.monitoringCan) client.familyVisibility(id)
        else client.familyVisibilityFor(id, id.memberHex())

    /** Roles the box just sent. A new role for this phone's own person changes what they may do everywhere. */
    private fun keepRoles(roles: List<NodeFamilyRole>) {
        val me = identity()?.memberHex()
        val before = myFamilyRoleRow(_state.value.familyRoles, me)
        _state.update { it.copy(familyRoles = roles) }
        val now = myFamilyRoleRow(roles, me)
        if (before != null && (before.role != now?.role || before.membershipKind != now.membershipKind)) refreshPermissions()
    }

    private val neighborhoodAnswers = Any()
    private var neighborhoodsAsked = 0
    private var neighborhoodsTaken = 0

    /**
     * Asks the family's box which neighborhoods the family is in. Its answer
     * is the only thing that changes the ones on this phone; until it comes,
     * the last answer stays. One that arrives after the answer to a later
     * question is old and is dropped.
     */
    private suspend fun askNeighborhoods() {
        val id = signedIn()
        val ask = synchronized(neighborhoodAnswers) { ++neighborhoodsAsked }
        val listed = withContext(Dispatchers.IO) { client().familyNeighborhoods(id) }
        val box = boxUrl()
        synchronized(neighborhoodAnswers) {
            if (ask < neighborhoodsTaken) return
            neighborhoodsTaken = ask
            if (family()?.let { it.withNeighborhoods(box, listed) != it } == true) updateFamily { it.withNeighborhoods(box, listed) }
        }
    }

    /** Asks whether the family is still in the neighborhood at [url]. If not, it is gone from here, [notice] says so, and the answer is true. */
    private suspend fun askIfLeft(url: String, notice: String): Boolean {
        askNeighborhoods()
        if (neighborhoods().any { it.hoodBaseUrl == url }) return false
        _state.update { it.copy(foundingError = null, foundingNotice = null, notice = notice) }
        return true
    }

    private fun surface(e: Exception) {
        android.util.Log.e("TinyWeb", "action failed: ${HumanError.detail(e)}", e)
        _state.update { it.copy(error = HumanError.forThrowable(e)) }
    }

    /** True when the active family is a clan (neighborhood) space (P5). */
    fun isClan(): Boolean = _state.value.isClanSpace()

    fun loadHouse() = run { loadHouseInternal() }

    private val dotsGate = SingleFlight()

    /** Other families on this phone with something new this person has not opened (their dot in the family list). */
    val familiesWithNew: kotlinx.coroutines.flow.StateFlow<Set<String>> get() = phone.familiesWithNew

    /**
     * Reloads what the dots read: the house's one-to-one chats, group chat,
     * rooms and games (the same house steps opening the house runs) and the
     * photo wall. Quietly: no busy spinner, the buttons stay usable. One at a
     * time; a request that comes in meanwhile runs once more after, so a push
     * landing mid-reload is not lost. What is on screen (an open chat, the
     * photo wall) is marked seen after, so it never comes back as new.
     */
    fun refreshDots(reason: String) {
        if (!dotsGate.tryStart()) return
        request(failing = { e -> android.util.Log.w("TinyWeb", "dots: reload skipped: ${HumanError.detail(e)}") }, always = { dotsGate.finish() }) { id ->
            if (!id.enrolled || nodeUrlFor() == null) return@request
            android.util.Log.i("TinyWeb", "dots: reloading ($reason)")
            do {
                withContext(Dispatchers.IO) {
                    try { loadHouseInternal() } catch (e: Exception) { android.util.Log.w("TinyWeb", "dots: house reload failed: ${e.message}") }
                    try { photos.refreshPhotoPostsNow() } catch (e: Exception) { android.util.Log.w("TinyWeb", "dots: photo reload failed: ${e.message}") }
                }
                markOnScreenSeen()
            } while (dotsGate.runAgain())
        }
    }

    /** The light check's photo step for the family on screen; skipped while a full reload runs (it reads the wall too). */
    fun checkPhotosQuietly() {
        if (dotsGate.isRunning()) return
        request(failing = { e -> android.util.Log.w("TinyWeb", "dots: photo check skipped: ${HumanError.detail(e)}") }) { id ->
            if (!id.enrolled || nodeUrlFor() == null) return@request
            photos.checkPhotoPostsQuietly(id)
            markOnScreenSeen()
        }
    }

    /** An open chat or the photo wall is in front of this person: what it shows is seen. */
    private fun markOnScreenSeen() {
        when (_state.value.shownScreen()) {
            Screen.CHAT -> chats.markOpenChatSeen()
            Screen.PHOTO_WALL, Screen.PHOTO_DETAIL -> photos.markPhotoWallSeen()
            else -> Unit
        }
    }

    /** One small request: this person's notices on this family's box after [after]. Blocking: call off the main thread. */
    internal fun askWhatIsNew(after: Long?): win.tinyweb.wire.PushNotices? {
        val id = signedIn()
        if (!id.enrolled || nodeUrlFor() == null) return null
        return client().pushNotices(id, after)
    }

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
        if (family()?.lastEntered?.containsKey("__init__") == false) updateFamily { it.lastEntered["__init__"] = System.currentTimeMillis() / 1000; it }
        val fam = family() ?: return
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
                val direct = directConversations(fetched, id.memberHex(), groups ?: _state.value.groups)
                _state.update { it.copy(conversations = direct) }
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
                        houseCan = full?.can ?: it.houseCan,
                    )
                }
                // The tab they were on may have gone.
                if (_state.value.shownScreen() != _state.value.screen) scope.launch { show(_state.value.shownScreen()) }
            },
            HouseStep("Neighborhoods", idempotent = true) { if (home == null) askNeighborhoods() },
            // A family made before families had ids gets one the next time
            // its founder's phone connects (every family needs one to join
            // a neighborhood).
            HouseStep("Family id", idempotent = true) {
                if (home == null && Capability.REPRESENT_FAMILY in _state.value.houseCan) {
                    withContext(Dispatchers.IO) { NeighborhoodFounding.familyId(c, id, nowSeconds()) }
                }
            },
            HouseStep("Bulletin", idempotent = true) {
                val effGroups = groups ?: _state.value.groups
                val b = bulletinGroup(effGroups)
                bulletin = b
                _state.update { it.copy(groups = effGroups, bulletin = b) }
            },
            HouseStep("Badges", idempotent = true) {
                val effUsers = users ?: _state.value.members
                val b = bulletin ?: _state.value.bulletin
                val convs = _state.value.conversations
                val recent = c.recentMessages(id, id.memberHex(), 100, eachChat = true)
                val computed = mutableMapOf<String, Int>()
                for (u in effUsers) {
                    if (u.pubkeyHex.equals(id.memberHex(), true)) continue
                    val partnerKey = u.pubkeyHex.lowercase()
                    val fromRoute = convs.firstOrNull { Hex.encode(it.partnerPubkey).equals(u.pubkeyHex, true) }
                    val since = fam.lastEntered[partnerKey] ?: fam.lastEntered["__init__"] ?: 0L
                    computed[partnerKey] = DotCounts.direct(recent, u.pubkeyHex, since, fromRoute?.unreadCount ?: 0)
                }
                // Every group chat this person is in: the family's Group
                // Chat and the other groups listed under it.
                val chatGroups = ((groups ?: _state.value.groups) + listOfNotNull(b)).distinctBy { it.groupIdHex.lowercase() }
                for (g in chatGroups) {
                    val since = fam.lastEntered[g.groupIdHex.lowercase()] ?: fam.lastEntered["__init__"] ?: 0L
                    computed[g.groupIdHex.lowercase()] = DotCounts.group(recent, g.groupIdHex, id.memberPubkey, since)
                }
                _state.update { it.copy(badges = computed, newestLines = it.newestLines + chats.newestLines(id, recent)) }
            },
            // P5: chores and locations are house-only (box 404s them in a clan).
            HouseStep("Chores", idempotent = true) { choreChart.loadChoresThrowing(id) },
            // What waits for this person in Calendar and More, read here for
            // the numbers on the tabs.
            HouseStep("Events", idempotent = true) { calendar.loadEventsThrowing(id) },
            HouseStep("Join requests", idempotent = true) { if (home == null && !isClan()) lettingIn.loadJoinRequests(id) },
            HouseStep("Front Door invitations", idempotent = true) {
                if (home == null && Capability.REPRESENT_FAMILY in _state.value.houseCan) frontDoor.loadFrontDoorInboxInternal(id)
            },
            HouseStep("Announcements", idempotent = true) { intercom.loadAnnouncementsInternal(id) },
            HouseStep("Locations", idempotent = true) { if (!isClan()) location.loadLocationsThrowing() },
            HouseStep("Missed-call notes", idempotent = true) { if (home == null) missed.refreshMissedNotesThrowing(id) },
            // Games can post a finish for an open game, so it keeps the non-idempotent tag.
            HouseStep("Games", idempotent = false) { if (ClanSpaces.showsGames(isClan())) games.refreshNow() },
        )
        val failures = linkedMapOf<String, Throwable>()
        for (step in steps) {
            runHouseStep(step, failures)
            if (step.name == "Badges") {
                persist()
                calls.startCallPolling()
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

    /** In a 1:1 or a group call; the voice lobby is not one. */
    val isInAnyCall: Boolean get() = _state.value.let { it.call.phase != CallPhase.IDLE || it.inGroupCall }

    // ---- Going somewhere ----

    /** A tab was pressed: its first screen, whatever was open in it. */
    fun show(tab: AppTab) = show(tab.first)

    /**
     * Goes to [screen] and loads what it shows. The tabs and every way
     * back come through here. Something to open in a screen (which chat,
     * whose map) has a function of its own.
     */
    internal fun show(screen: Screen) {
        markOnScreenSeen()
        if (!screen.asksForGames()) stopAskingForGames()
        when (screen) {
            Screen.PHOTO_WALL -> if (_state.value.screen == Screen.PHOTO_DETAIL) photos.backToPhotoWall() else photos.openPhotoWall()
            Screen.CALENDAR -> openCalendar()
            Screen.GAMES -> openGames()
            else -> _state.update { it.copy(screen = screen, cameFrom = null, replyTo = null) }
        }
        // Coming to a first screen looks for news.
        if (screen == Screen.CHATS || screen == Screen.MORE || screen == Screen.NEIGHBORHOOD_HOME) loadHouse()
    }

    /** Where this family opens: its first tab, or a neighborhood's own page. */
    fun goHome() {
        // A family still waiting to be let in has no tabs yet: its front is the waiting screen.
        if (familyId != null && identity()?.enrolled != true) { _state.update { it.copy(screen = Screen.PENDING, replyTo = null) }; return }
        show(_state.value.frontScreen())
    }

    /**
     * One step back, for the back buttons on the screens and the system's
     * own, decided by [backActionFor]. [BackAction.Exit] and
     * [BackAction.Ignore] do nothing here: Exit leaves the press to the
     * system (the activity finishes), and Ignore swallows it.
     */
    fun goBack() {
        when (val action = backActionFor(_state.value)) {
            BackAction.Exit, BackAction.Ignore -> Unit
            is BackAction.Show -> show(action.screen)
            BackAction.GoHome -> goHome()
            BackAction.CloseTvPlayer -> watch.closeTvPlayer()
            BackAction.CloseScanner -> joining.closeScanner()
            BackAction.AbandonJoin -> joining.abandonJoin()
            BackAction.ClearEntryRoute -> joining.clearEntryRoute()
            BackAction.LeaveNeighborhood -> leaveNeighborhood()
        }
    }

    /**
     * Where a notification leads: the first tab with something new, and
     * the chat itself when it is the only one. A notification says what
     * happened in words, not which chat it was in.
     */
    fun showWhatIsNew() {
        val before = _state.value.let { it.screen to it.chatContext }
        request(failing = { e -> android.util.Log.w("TinyWeb", "notice: reload failed: ${HumanError.detail(e)}") }) { id ->
            if (!id.enrolled || nodeUrlFor() == null) return@request
            withContext(Dispatchers.IO) { loadHouseInternal(); photos.refreshPhotoPostsNow() }
            markOnScreenSeen()
            val s = _state.value
            // Whoever went somewhere meanwhile stays there.
            if (s.screen to s.chatContext != before) return@request
            val attention = s.attention()
            val next = s.visibleTabs().firstOrNull { s.badge(it, attention) > 0 } ?: return@request
            val only = s.chatRows().filter { it.unread > 0 }.singleOrNull()
            if (next == AppTab.CHATS && only != null) { stopAskingForGames(); chats.open(only) } else show(next)
        }
    }

    /** The TV and the tables are asked every few seconds, only while they are on screen. */
    private fun stopAskingForGames() { watch.stopTvPolling(); games.stopPolling() }

    /** One person: message and call them, and see where they are. */
    fun openProfile(member: NodeUser) {
        // Nobody opens a screen about themselves (iOS commit 4ad93a0).
        // They are in no list, but a stale state must not open it either.
        if (isThisMember(member.pubkeyHex, identity()?.memberHex())) return
        // A helper has the groups but no people in this family (P4).
        if (choreChart.iAmHelper()) return
        // No people of its own in a clan (P5).
        if (isClan()) return
        // Opening this leaves the unread count: it goes when the chat
        // itself is opened (openDirectChat marks entered).
        _state.update { it.copy(profileMember = member, screen = Screen.PROFILE, cameFrom = it.screen) }
        location.loadLocations()
    }

    private fun openGames() {
        if (_state.value.screen.asksForGames()) games.backToRoom() else games.openRoom()
        watch.loadWatch(); watch.loadTv(); watch.startTvPolling()
    }

    private fun openCalendar() {
        _state.update { it.copy(screen = Screen.CALENDAR) }; calendar.loadEvents()
        if (!isClan()) choreChart.loadChores()
    }

    fun openSettings() {
        if (isClan()) return
        _state.update { it.copy(screen = Screen.SETTINGS) }; loadHouse(); loadSyncStatus(); people.loadPeoplePermissions()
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

    /** Letting someone into the family, next to you or from afar. */
    fun openAddSomeone() {
        if (isClan()) return
        _state.update { it.copy(screen = Screen.ADD_SOMEONE, cameFrom = it.shownScreen()) }
        loadHouse()
        remoteInvites.loadRemoteInviteState()
    }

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

    fun memberDisplayName(memberHex: String): String =
        _state.value.members.firstOrNull { it.pubkeyHex.equals(memberHex, ignoreCase = true) }?.username
            ?: memberHex.lowercase().take(8)

    fun visibilityPresentationFor(memberHex: String): FamilyVisibilityPresentation =
        FamilyPermissions.presentation(memberHex, _state.value.familyVisibility, _state.value.familyVisibilityMonitoringEnabled ?: false)

    /** Whose key signs for the family in its neighborhoods. Who may do what is the box's to say, not this. */
    private fun isFamilyFounder(): Boolean = home?.isFamilyFounder() ?: (myFamilyRole() == "founder")

    /** The box's own family's founder; the box decides again when asked. */
    fun mayChangeBoxAddress(): Boolean = neighborhoodUrl == null && !isClan() && isFamilyFounder()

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

    // ---- Neighborhoods: each has its own model, kept here ----

    private val neighborhoodModels = LinkedHashMap<String, AppViewModel>()
    private val _openNeighborhood = MutableStateFlow<AppViewModel?>(null)
    /** The neighborhood on screen in place of this family's tabs, if any. */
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

    /** This family's neighborhoods, the invites to and from them, and starting one. */
    fun openNeighborhoodList() {
        _state.update { it.copy(screen = Screen.NEIGHBORHOODS, cameFrom = if (it.screen == Screen.SETTINGS) Screen.SETTINGS else null) }
        loadHouse()
        // Each neighborhood says whether this person may invite families to it.
        neighborhoods().forEach { neighborhoodModel(it.hoodBaseUrl)?.hood?.loadNeighborhoodMembers() }
    }

    /** Inside a neighborhood: its families, and inviting, removing and leaving. */
    fun openMemberFamilies() {
        _state.update { it.copy(screen = Screen.MEMBER_FAMILIES) }
        loadHouse()
        hood.loadNeighborhoodMembers()
    }

    fun openNeighborhood(hoodBaseUrl: String) {
        val model = neighborhoodModel(hoodBaseUrl) ?: return
        _openNeighborhood.value = model
        model.enterScreen()
        model.hood.loadNeighborhoodMembers()
    }

    /** Back to the family, which nothing in the neighborhood has touched. */
    private fun closeNeighborhood() {
        val open = _openNeighborhood.value ?: return
        _openNeighborhood.value = null
        open.leaveScreen()
    }

    fun leaveNeighborhood() { home?.closeNeighborhood() }

    /** Nobody listens for calls on a neighborhood, so none can be placed from one. */
    val canCall: Boolean get() = neighborhoodUrl == null

    // -- Joiner remote redeem --

    /** Rows of the family list, by position; see [PhoneModel] for what each does. */
    fun forgetFamily(index: Int) { _state.value.families.getOrNull(index)?.let { phone.forgetFamily(it.id) } }

    fun switchFamily(index: Int) { _state.value.families.getOrNull(index)?.let { phone.switchFamily(it.id) } }

    fun addFamily() = _state.update { it.copy(screen = Screen.ADD_FAMILY, cameFrom = Screen.SETTINGS, pairingCode = null) }

    /** Chooses which sections the house shows. A refusal is said every time, and the boxes stay as the box has them. */
    fun setEnabledApps(apps: List<String>) {
        _state.update { it.copy(busy = true, configRefusal = null) }
        request(
            failing = { e ->
                android.util.Log.w("TinyWeb", "settings: household config refused: ${HumanError.detail(e)}")
                _state.update { it.copy(configRefusal = HumanError.forThrowable(e)) }
            },
            always = { _state.update { it.copy(busy = false) } },
        ) { id ->
            val stored = withContext(Dispatchers.IO) { client().setHouseholdConfigFull(id, apps, null) }
            val admission = householdNameAdmission(stored.householdName)
            val acceptedName = (admission as? HouseholdNameAdmission.Accepted)?.name
            if (acceptedName != null && family()?.displayHouseholdName != acceptedName) {
                updateFamily { it.copy(householdName = acceptedName) }
            }
            if (admission is HouseholdNameAdmission.Refused) {
                android.util.Log.w("TinyWeb", "household name from the family box cannot be saved on this phone; keeping the last saved name")
            }
            _state.update {
                it.copy(
                    enabledApps = stored.enabledApps,
                    configRefusal = if (admission is HouseholdNameAdmission.Refused) BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE else null,
                    notice = "Household sections updated.",
                    householdName = acceptedName ?: it.householdName,
                    datasetKind = stored.datasetKind ?: it.datasetKind,
                )
            }
        }
    }

    fun resetAll() = phone.resetAll()
}
