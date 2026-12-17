package win.tinyweb.tinyweb

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.TurnCredentialsCache

/**
 * The one declared list of what a family owns on this phone
 * (brief `BRIEF-shim-switch-forget-manifest-android`, shim audit
 * CB-4/CS-7/T6/T9). Switch and forget both clear exactly this
 * manifest through this owner; no call site keeps its own clear list.
 *
 * Classification of every [UiState] field, exactly once:
 * - Per-family projection: reset to its `UiState` default whenever the
 *   active family changes or the active family is forgotten (see
 *   [cleared]). This includes monitoring, TV/watch, games, chat media,
 *   badges, call/group-call/lobby projections, street, and photo wall.
 * - Re-derived from the target [Family] record: `pairingCode`,
 *   `parentInviteId`/`parentInviteCreatedAt`, `householdName`,
 *   `missedCalls`, `nodeUrl`.
 * - Global device state, kept: `families` (set from the caller's list),
 *   `storeFatalMessage` (device store health), and the pre-join
 *   scanner/remote-join flow (`entryRoute`, `scanMessage`,
 *   `setupFresh`, `scannedJoinInvite`, `scannedInviteId`,
 *   `remoteJoinLink`, `remoteJoinError`, `remoteJoinPreview`,
 *   `remoteJoinPreviewFailed`), which has no family owner yet.
 * A new `UiState` field must be classified here in the same change.
 *
 * Durable per-family stores: the `Family` record itself belongs to
 * `FamilyStore` (the single writer; forget drops the record through
 * the existing persist). Game secrets (Crazy Eights salt, battleship
 * salt+fleet) live in `eights`/`battleship` prefs under owner-keyed
 * names; the photo-seen marker lives in `photos_seen` under
 * `photos.seen.v1.<familyId>`. Forget erases exactly the removed
 * family's keys ([eraseFamilyDurableState]); `resetAll` clears the
 * files whole ([clearAllDurableState]). Legacy global
 * `salt.<gameId>`/`fleet.<gameId>` keys are adopted one-way on first
 * read by the owning family (copied to the owner-keyed name, legacy
 * key deleted) so committed in-flight games keep their secret;
 * writes only ever use the owner-keyed format.
 *
 * In-memory caches gain owners here: TURN credentials are cached per
 * family id ([TurnCaches]), decrypted chat-media bytes and files are
 * keyed by family id + blob id. Owner-keyed caches cannot paint
 * another family because reads resolve under the active family only;
 * forget erases the removed family's entries either way.
 */
/**
 * Per-family UiState ownership (parity with iOS PhoneModel/AppModel):
 * each family keeps its own projection across a switch. [restored] puts
 * the target family's saved projection back, but record-derived and
 * phone-level fields always come from the freshly [cleared] state, so
 * one family's snapshot can never repaint another family's record.
 */
object PerFamilyState {
    fun restored(snapshot: UiState, cleared: UiState): UiState = snapshot.copy(
        families = cleared.families, activeFamily = cleared.activeFamily,
        missedCalls = cleared.missedCalls, screen = cleared.screen,
        pairingCode = cleared.pairingCode, enrollmentStatus = cleared.enrollmentStatus,
        parentInviteId = cleared.parentInviteId, parentInviteCreatedAt = cleared.parentInviteCreatedAt,
        householdName = cleared.householdName, nodeUrl = cleared.nodeUrl,
        storeFatalMessage = cleared.storeFatalMessage,
    )
}

object FamilyStateManifest {

    // MARK: UiState projection (active-family view)

    /**
     * [state] cleared for [index] in [families]: every per-family
     * projection field back to its default, record-owned fields
     * re-derived from the target family, declared global fields kept.
     * Used by family switch and by forgetting the active family.
     */
    fun cleared(
        state: UiState,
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
        val missingMessage = win.tinyweb.wire.NodeUrlGate.MISSING_MESSAGE
        return state.copy(
            families = families,
            activeFamily = index,
            screen = screen,
            nodeUrl = resolvedNode.orEmpty(),
            busy = false,
            error = if (missingNode) missingMessage else null,
            notice = null,
            enrollmentStatus = null,
            members = emptyList(),
            groups = emptyList(),
            conversations = emptyList(),
            bulletin = null,
            badges = emptyMap(),
            chatTitle = "",
            chatContext = "",
            chatGroup = null,
            chatPartner = null,
            bedroomMember = null,
            chatLines = emptyList(),
            replyTo = null,
            events = emptyList(),
            rsvpsByEvent = emptyMap(),
            rsvpErrorsByEvent = emptyMap(),
            rsvpPostingEventIds = emptySet(),
            chores = emptyList(),
            choresError = null,
            choreNotice = null,
            chorePostingIds = emptySet(),
            familyRoles = emptyList(),
            announcements = emptyList(),
            announcementsError = null,
            intercomNotice = null,
            enabledApps = null,
            configWarning = false,
            configRefusal = null,
            houseLoadBanner = if (missingNode) missingMessage else null,
            bleJoinerMessage = null,
            bleParentMessage = null,
            nearbyJoiners = emptyList(),
            isPresenceApproving = false,
            approvingAddress = null,
            joinApprovalStatus = null,
            expectedJoinerName = null,
            locations = emptyList(),
            placeNames = emptyMap(),
            locationMessage = null,
            mapFocusMemberHex = null,
            watchItems = emptyList(),
            watchProgress = emptyMap(),
            watchWarning = null,
            watchAdd = WatchAddState(),
            posters = emptyMap(),
            tvState = null,
            couchSeats = emptyList(),
            couchChat = emptyList(),
            tvRefusal = null,
            tvNotice = null,
            tvSeated = false,
            tvPlayerItem = null,
            tvPlayerUrl = null,
            call = CallSnapshot(),
            missedNotes = emptyList(),
            voiceNoteOffer = null,
            playingVoiceNoteCallId = null,
            callMuted = false,
            callCameraOn = true,
            callSpeakerOn = false,
            callError = null,
            callQualityLabel = "",
            callPath = "",
            groupCallLiveByGroup = emptyMap(),
            groupCallSummaries = emptyMap(),
            inGroupCall = false,
            lobbyOccupants = emptyList(),
            inLobby = false,
            lobbyMuted = false,
            lobbyError = null,
            lobbyAudioRoute = CallAudioPolicy.LOBBY_DEFAULT_ROUTE,
            groupCallGroupIdHex = "",
            groupCallTiles = emptyList(),
            groupCallError = null,
            games = emptyList(),
            openGameIdHex = "",
            gameChat = emptyList(),
            gameError = null,
            groupCallMinimized = false,
            syncStatus = null,
            syncStatusError = null,
            familyVisibility = emptyList(),
            familyVisibilityMonitoringEnabled = null,
            familyMonitoring = null,
            isChangingFamilyMonitoring = false,
            familyPermissionsError = null,
            householdDevices = emptyList(),
            householdFounderHex = null,
            datasetKind = null,
            isFamilyAdminBusy = false,
            familyVisibilityError = null,
            familyVisibilityNotice = null,
            monitoringFlagCounts = emptyMap(),
            monitoringPersonHex = "",
            monitoringMemberHex = "",
            monitoringMemberName = "",
            monitoringLevel = null,
            monitoringConversations = emptyList(),
            monitoringFlags = emptyList(),
            monitoringFeed = emptyList(),
            monitoringTexts = emptyMap(),
            monitoringPreviews = emptyMap(),
            monitoringNotViewable = false,
            monitoringError = null,
            monitoringThreadGroupHex = "",
            monitoringThreadRecords = emptyList(),
            monitoringThreadTexts = emptyMap(),
            monitoringThreadReachedStart = false,
            monitoringThreadError = null,
            monitoringThreadNote = null,
            monitoringHighlightId = null,
            monitoringThreadTargetMessageId = null,
            monitoringThreadTargetRecordId = null,
            monitoringThreadTargetIsJumpable = true,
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
            chatMediaByBlob = emptyMap(),
            chatMediaImages = emptyMap(),
            chatMediaVideoUris = emptyMap(),
            isSendingChatMedia = false,
            remoteAddEnabled = null,
            remoteInviteStatus = null,
            remoteInviteWords = null,
            remoteInviteLink = null,
            remoteInviteError = null,
            isRemoteInviteBusy = false,
            backupKeyStatus = null,
            backupKeyError = null,
            isBackupKeyBusy = false,
            pendingBackupFileData = null,
            backupRecoveryError = null,
            isRecoveringWithBackup = false,
            neighborhoodMembers = emptyList(),
            cachedClanConfig = null,
            neighborhoodMembersError = null,
            streetFounderHex = "",
            streetVisit = null,
            streetVisitError = null,
            streetVisitBusy = false,
            hostPendingVisits = emptyList(),
            streetVisitNotice = null,
            pairingCode = activeFam?.pairingCode,
            parentInviteId = activeFam?.parentInviteId,
            parentInviteCreatedAt = activeFam?.parentInviteCreatedAt ?: 0L,
            householdName = activeFam?.displayHouseholdName,
            missedCalls = missedCalls,
        )
    }

    // MARK: Durable prefs (game secrets, photo-seen marker)

    const val EIGHTS_PREFS: String = "eights"
    const val BATTLESHIP_PREFS: String = "battleship"
    const val PHOTO_SEEN_PREFS: String = "photos_seen"

    /** Owner-keyed Crazy Eights salt key. Ids are lowercase hex. */
    fun crazySaltKey(familyId: String, gameIdHex: String): String =
        "salt.${familyId.lowercase()}.${gameIdHex.lowercase()}"

    /** Pre-manifest global Crazy Eights salt key (adoption read only). */
    fun legacyCrazySaltKey(gameIdHex: String): String =
        "salt.${gameIdHex.lowercase()}"

    /** Owner-keyed battleship salt key. */
    fun battleshipSaltKey(familyId: String, gameIdHex: String): String =
        "salt.${familyId.lowercase()}.${gameIdHex.lowercase()}"

    /** Owner-keyed battleship fleet key. */
    fun battleshipFleetKey(familyId: String, gameIdHex: String): String =
        "fleet.${familyId.lowercase()}.${gameIdHex.lowercase()}"

    /** Pre-manifest global battleship keys (adoption read only). */
    fun legacyBattleshipSaltKey(gameIdHex: String): String =
        "salt.${gameIdHex.lowercase()}"

    fun legacyBattleshipFleetKey(gameIdHex: String): String =
        "fleet.${gameIdHex.lowercase()}"

    fun photoSeenKey(familyId: String): String =
        "photos.seen.v1.${familyId.lowercase()}"

    /**
     * The value under [namespacedKey], adopting a pre-manifest
     * [legacyKey] value on first read: copied to the owner-keyed name
     * and the legacy key deleted, so the secret keeps exactly one
     * home. Null when neither key holds a value.
     */
    fun namespacedOrAdoptLegacy(
        prefs: SharedPreferences,
        namespacedKey: String,
        legacyKey: String,
    ): String? {
        prefs.getString(namespacedKey, null)?.let { return it }
        val legacy = prefs.getString(legacyKey, null) ?: return null
        prefs.edit().putString(namespacedKey, legacy).remove(legacyKey).apply()
        return legacy
    }

    /** Keys in [keys] owned by [familyId] under `salt.`/`fleet.` prefixes. */
    fun gameSecretKeysForFamily(keys: Collection<String>, familyId: String): List<String> {
        val fid = familyId.lowercase()
        return keys.filter {
            it.startsWith("salt.$fid.") || it.startsWith("fleet.$fid.")
        }
    }

    /** Erases exactly [familyId]'s durable prefs state (forget). */
    fun eraseFamilyDurableState(context: Context, familyId: String) {
        val fid = familyId.lowercase()
        val eights = context.getSharedPreferences(EIGHTS_PREFS, Context.MODE_PRIVATE)
        eights.edit()
            .apply { gameSecretKeysForFamily(eights.all.keys, fid).forEach { remove(it) } }
            .apply()
        val battleship = context.getSharedPreferences(BATTLESHIP_PREFS, Context.MODE_PRIVATE)
        battleship.edit()
            .apply { gameSecretKeysForFamily(battleship.all.keys, fid).forEach { remove(it) } }
            .apply()
        context.getSharedPreferences(PHOTO_SEEN_PREFS, Context.MODE_PRIVATE)
            .edit().remove(photoSeenKey(fid)).apply()
    }

    /** Clears every manifest prefs file whole (erase-all / reset). */
    fun clearAllDurableState(context: Context) {
        for (name in listOf(EIGHTS_PREFS, BATTLESHIP_PREFS, PHOTO_SEEN_PREFS)) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    // MARK: Chat media (in-memory bytes + decrypted video files)

    /** Owner-keyed chat-media cache key: `<familyId>:<blobId>`. */
    fun chatMediaCacheKey(familyId: String, blobIdHex: String): String =
        "${familyId.lowercase()}:${blobIdHex.lowercase()}"

    /** Blob id of a [chatMediaCacheKey] key, or null for legacy keys. */
    fun blobIdOfCacheKey(key: String): String? =
        key.substringAfter(':', "").takeIf { it.isNotEmpty() && ':' in key }

    /** Family id of a [chatMediaCacheKey] key, or null for legacy keys. */
    fun familyIdOfCacheKey(key: String): String? =
        key.substringBefore(':', "").takeIf { it.isNotEmpty() && ':' in key }

    /**
     * Removes exactly [familyId]'s entries from a chat-media byte
     * cache keyed by [chatMediaCacheKey] and returns their blob ids.
     * Matching files are deleted by [deleteChatMediaFiles] (owner
     * scan). Legacy unkeyed entries have no owner and are
     * unreachable: reads only resolve owner-keyed names.
     */
    fun eraseChatMediaForFamily(
        cache: MutableMap<String, ByteArray>,
        familyId: String,
    ): List<String> {
        val fid = familyId.lowercase()
        val erased = cache.keys
            .filter { familyIdOfCacheKey(it) == fid }
            .mapNotNull { blobIdOfCacheKey(it) }
        erased.forEach { cache.remove(chatMediaCacheKey(fid, it)) }
        return erased
    }

    /** Owner-keyed decrypted-media file name in cacheDir. */
    fun chatMediaFileName(familyId: String, blobIdHex: String, ext: String): String =
        "chatmedia-${familyId.lowercase()}-${blobIdHex.lowercase()}.$ext"

    /** True when [fileName] is [familyId]'s media file for [blobIdHex]. */
    fun isChatMediaFileFor(fileName: String, familyId: String, blobIdHex: String): Boolean {
        val prefix = "chatmedia-${familyId.lowercase()}-${blobIdHex.lowercase()}."
        return fileName.startsWith(prefix)
    }

    /**
     * Deletes every media file owned by [familyId] in [dir] (scans by
     * owner prefix, so files from earlier process runs — whose cache
     * entries are gone — are erased too). Pre-manifest unprefixed
     * files have no owner and are left for [clearAllTempFiles].
     */
    fun deleteChatMediaFiles(dir: File, familyId: String) {
        val prefix = "chatmedia-${familyId.lowercase()}-"
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.name.startsWith(prefix)) file.delete()
        }
    }

    // MARK: Single-slot temp files + TURN caches

    /** The one missed-note playback scratch file (active family only). */
    const val VOICE_NOTE_TEMP_FILE: String = "voice-note-play.m4a"

    /**
     * Active-change clear for single-slot temp files: the voice-note
     * playback scratch holds the previous family's decrypted audio.
     * Owner-keyed chat-media files survive a switch (unreachable under
     * the new family) and die on forget/reset instead.
     */
    fun deleteActiveTempFiles(context: Context) {
        File(context.cacheDir, VOICE_NOTE_TEMP_FILE).delete()
    }

    /** Reset clear: every temp file the manifest knows about. */
    fun clearAllTempFiles(context: Context) {
        deleteActiveTempFiles(context)
        val dir = context.cacheDir
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith("chatmedia-")) file.delete()
        }
        File(dir, "watch-add").listFiles()?.forEach { it.delete() }
    }

    /**
     * TURN credentials cached per family id. The wire
     * [TurnCredentialsCache] keeps its TTL rules; ownership lives
     * here so one family's credentials can never be served to
     * another family's call setup.
     */
    class TurnCaches {
        private val byFamily = mutableMapOf<String, TurnCredentialsCache>()

        fun cacheFor(familyId: String): TurnCredentialsCache =
            byFamily.getOrPut(familyId.lowercase()) { TurnCredentialsCache() }

        fun eraseFamily(familyId: String) {
            byFamily.remove(familyId.lowercase())
        }

        fun clearAll() {
            byFamily.clear()
        }
    }
}

