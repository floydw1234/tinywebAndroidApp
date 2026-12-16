package win.tinyweb.tinyweb

import android.content.SharedPreferences
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.ChatMediaState
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.RemoteInviteLink
import win.tinyweb.wire.RemoteSealedPayload
import win.tinyweb.wire.TurnCredentials

/** One manifest owns switch + forget (brief `BRIEF-shim-switch-forget-manifest-android`). */
class FamilyStateManifestTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    private fun family(name: String, url: String): Family =
        Family(
            Identity.generate(name).copy(enrolled = true, nodeBaseUrl = url),
            null,
        )

    // MARK: UiState projection cleared exactly by the manifest

    @Test
    fun clearedResetsPerFamilyFieldsAndKeepsDeclaredGlobals() {
        val old = family("Old", "https://a.test/api")
        val target = Family(
            identity = Identity.generate("Target").copy(enrolled = true, nodeBaseUrl = "https://b.test/api"),
            recoverySecretHex = null,
            pairingCode = "pair-b",
            parentInviteId = "invite-b",
            parentInviteCreatedAt = 7L,
            householdName = "Bee House",
        )
        val fams = listOf(old, target)
        val missed = mapOf("aa" to MissedCallNote("aa", 3L, true))
        val seeded = UiState(
            families = fams,
            // Declared global device state: must survive untouched.
            storeFatalMessage = "fatal-junk",
            entryRoute = EntryRoute.Setup("https://junk.test"),
            scanMessage = "junk",
            setupFresh = true,
            scannedJoinInvite = "junk",
            scannedInviteId = "junk",
            remoteJoinLink = RemoteInviteLink(null, "junk", "junk"),
            remoteJoinError = "junk",
            remoteJoinPreview = RemoteSealedPayload(
                inviteId = "junk", householdId = "junk", role = "user",
                membershipKind = "resident", sponsor = "junk", issuer = "junk",
                expiresAt = 1L, signature = "junk",
            ),
            remoteJoinPreviewFailed = true,
            // Per-family projection junk: must all reset to defaults.
            busy = true,
            error = "junk",
            notice = "junk",
            enrollmentStatus = "junk",
            members = listOf(NodeUser("aa", "A")),
            groups = listOf(NodeGroup("gg", "G", "cc", listOf("aa"))),
            bulletin = NodeGroup("bb", "B", "cc", listOf("aa")),
            badges = mapOf("aa" to 3),
            chatTitle = "junk",
            chatContext = "junk",
            chatGroup = NodeGroup("gg", "G", "cc", listOf("aa")),
            chatPartner = NodeUser("aa", "A"),
            bedroomMember = NodeUser("bb", "B"),
            rsvpErrorsByEvent = mapOf("ev" to "junk"),
            rsvpPostingEventIds = setOf("ev"),
            choresError = "junk",
            choreNotice = "junk",
            chorePostingIds = setOf("co"),
            announcementsError = "junk",
            intercomNotice = "junk",
            configWarning = true,
            configRefusal = "junk",
            houseLoadBanner = "junk",
            bleJoinerMessage = "junk",
            bleParentMessage = "junk",
            nearbyJoiners = listOf(
                NearbyJoinerUi(address = "a", displayName = "d", bandLabel = "b", isWeak = false, rssi = -1),
            ),
            isPresenceApproving = true,
            approvingAddress = "junk",
            joinApprovalStatus = "junk",
            placeNames = mapOf("k" to "v"),
            locationMessage = "junk",
            mapFocusMemberHex = "junk",
            watchWarning = "junk",
            watchAdd = WatchAddState(phase = "copying", percent = 9, message = "junk"),
            tvRefusal = "junk",
            tvNotice = "junk",
            tvSeated = true,
            tvPlayerUrl = "junk",
            call = CallSnapshot(phase = CallPhase.OUTGOING, callIdHex = "junk"),
            playingVoiceNoteCallId = "junk",
            callMuted = true,
            callCameraOn = false,
            callSpeakerOn = true,
            callError = "junk",
            callQualityLabel = "junk",
            callPath = "junk",
            inGroupCall = true,
            inLobby = true,
            lobbyMuted = true,
            lobbyError = "junk",
            lobbyAudioRoute = CallAudioPolicy.LobbyAudioRoute.EARPIECE,
            groupCallGroupIdHex = "junk",
            groupCallError = "junk",
            openGameIdHex = "junk",
            gameError = "junk",
            groupCallMinimized = true,
            syncStatusError = "junk",
            familyVisibilityMonitoringEnabled = true,
            isChangingFamilyMonitoring = true,
            familyPermissionsError = "junk",
            householdFounderHex = "junk",
            isFamilyAdminBusy = true,
            familyVisibilityError = "junk",
            familyVisibilityNotice = "junk",
            monitoringFlagCounts = mapOf("aa" to 2),
            monitoringPersonHex = "junk",
            monitoringMemberHex = "junk",
            monitoringMemberName = "junk",
            monitoringNotViewable = true,
            monitoringError = "junk",
            monitoringThreadGroupHex = "junk",
            monitoringThreadReachedStart = true,
            monitoringThreadError = "junk",
            monitoringThreadNote = "junk",
            monitoringHighlightId = 9L,
            monitoringThreadTargetMessageId = "junk",
            monitoringThreadTargetRecordId = 9L,
            monitoringThreadTargetIsJumpable = false,
            unseenPhotoCount = 5,
            photoWallError = "junk",
            wallPhotoPostError = "junk",
            isPostingWallPhoto = true,
            photoDetailBlobId = "junk",
            chatMediaByBlob = mapOf("blob" to ChatMediaResolutionUi(ChatMediaState.READY)),
            chatMediaVideoUris = mapOf("blob" to "file:///junk"),
            isSendingChatMedia = true,
            remoteAddEnabled = true,
            remoteInviteWords = listOf("w"),
            remoteInviteLink = "junk",
            remoteInviteError = "junk",
            isRemoteInviteBusy = true,
            backupKeyError = "junk",
            isBackupKeyBusy = true,
            pendingBackupFileData = "junk",
            backupRecoveryError = "junk",
            isRecoveringWithBackup = true,
            neighborhoodMembersError = "junk",
            streetFounderHex = "junk",
            streetVisitError = "junk",
            streetVisitBusy = true,
            streetVisitNotice = "junk",
        )
        val cleared = seeded.clearedForFamilySwitch(1, fams, missed, Screen.HOUSE)
        val expected = UiState(
            families = fams,
            activeFamily = 1,
            screen = Screen.HOUSE,
            nodeUrl = "https://b.test/api",
            storeFatalMessage = "fatal-junk",
            entryRoute = EntryRoute.Setup("https://junk.test"),
            scanMessage = "junk",
            setupFresh = true,
            scannedJoinInvite = "junk",
            scannedInviteId = "junk",
            remoteJoinLink = RemoteInviteLink(null, "junk", "junk"),
            remoteJoinError = "junk",
            remoteJoinPreview = RemoteSealedPayload(
                inviteId = "junk", householdId = "junk", role = "user",
                membershipKind = "resident", sponsor = "junk", issuer = "junk",
                expiresAt = 1L, signature = "junk",
            ),
            remoteJoinPreviewFailed = true,
            pairingCode = "pair-b",
            parentInviteId = "invite-b",
            parentInviteCreatedAt = 7L,
            householdName = "Bee House",
            missedCalls = missed,
        )
        assertEquals(expected, cleared)
    }

    @Test
    fun everyUiStateFieldIsClassifiedInTheManifest() {
        val vm = source("AppViewModel.kt")
        val uiStart = vm.indexOf("data class UiState(")
        val uiEnd = vm.indexOf("\n) {", uiStart)
        val params = Regex("""\bval (\w+):""").findAll(vm.substring(uiStart, uiEnd))
            .map { it.groupValues[1] }.toSet()
        val manifest = source("FamilyStateManifest.kt")
        val clearedFn = manifest.substring(
            manifest.indexOf("fun cleared("),
            manifest.indexOf("// MARK: Durable prefs"),
        )
        val assigned = Regex("""(?m)^\s+(\w+) =""").findAll(clearedFn)
            .map { it.groupValues[1] }.toSet()
        // Declared global keepers (manifest KDoc): pre-join device flow
        // with no family owner yet, plus the store-fatal gate.
        val globalKept = setOf(
            "storeFatalMessage", "entryRoute", "scanMessage", "setupFresh",
            "scannedJoinInvite", "scannedInviteId", "remoteJoinLink",
            "remoteJoinError", "remoteJoinPreview", "remoteJoinPreviewFailed",
        )
        val unclassified = params - assigned - globalKept
        assertTrue("unclassified UiState fields: $unclassified", unclassified.isEmpty())
        val doubleClassified = globalKept.intersect(assigned)
        assertTrue("fields both kept-global and cleared: $doubleClassified", doubleClassified.isEmpty())
        assertTrue(globalKept.all { it in params })
    }

    @Test
    fun switchAndForgetRouteThroughTheOneManifestOwner() {
        val vm = source("AppViewModel.kt")
        val switchFn = vm.substring(vm.indexOf("fun switchFamily"))
            .substringBefore("fun addFamily")
        assertTrue(switchFn.contains("clearedForFamilySwitch("))
        assertFalse("switch keeps no private call-site clear list", switchFn.contains("CallSnapshot()"))
        val forgetFn = vm.substring(vm.indexOf("fun forgetFamily"))
            .substringBefore("fun switchFamily")
        assertTrue(forgetFn.contains("FamilyStateManifest.cleared("))
        assertTrue(forgetFn.contains("eraseFamilyDurableState"))
        assertTrue(forgetFn.contains("eraseChatMediaForFamily"))
        assertTrue(forgetFn.contains("turnCaches.eraseFamily"))
        assertTrue(forgetFn.contains("deleteChatMediaFiles"))
        val resetFn = vm.substring(vm.indexOf("fun resetAll()"))
        assertTrue(resetFn.contains("clearAllDurableState"))
        assertTrue(resetFn.contains("clearAllTempFiles"))
        assertTrue(resetFn.contains("turnCaches.clearAll()"))
        assertTrue(resetFn.contains("chatMediaCache.clear()"))
        assertTrue(source("SettingsScoping.kt").contains("FamilyStateManifest.cleared(this"))
    }

    // MARK: Owner-keyed durable prefs

    @Test
    fun gameSecretKeysAreOwnerKeyedAndEraseSelectsOneFamily() {
        assertEquals(
            "salt.fam-a.game-1",
            FamilyStateManifest.crazySaltKey("FAM-A", "GAME-1"),
        )
        assertEquals(
            "fleet.fam-a.game-1",
            FamilyStateManifest.battleshipFleetKey("fam-a", "game-1"),
        )
        assertEquals(
            "salt.game-1",
            FamilyStateManifest.legacyCrazySaltKey("GAME-1"),
        )
        assertEquals("photos.seen.v1.fam-a", FamilyStateManifest.photoSeenKey("FAM-A"))
        val keys = listOf(
            "salt.fam-a.game-1", "fleet.fam-a.game-1",
            "salt.fam-b.game-2", "fleet.fam-b.game-2",
            "salt.game-9", "fleet.game-9", "unrelated",
        )
        assertEquals(
            listOf("salt.fam-a.game-1", "fleet.fam-a.game-1"),
            FamilyStateManifest.gameSecretKeysForFamily(keys, "FAM-A"),
        )
    }

    private class FakePrefs : SharedPreferences {
        val backing = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = backing
        override fun getString(key: String, defValue: String?): String? =
            backing[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            backing[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String, defValue: Int): Int = backing[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = backing[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = backing[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            backing[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = key in backing
        override fun edit(): SharedPreferences.Editor = FakeEditor()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class FakeEditor : SharedPreferences.Editor {
            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                apply { backing[key] = value }
            override fun putStringSet(
                key: String, values: MutableSet<String>?,
            ): SharedPreferences.Editor = apply { backing[key] = values }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                apply { backing[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor =
                apply { backing[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
                apply { backing[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                apply { backing[key] = value }
            override fun remove(key: String): SharedPreferences.Editor =
                apply { backing.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { backing.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
    }

    @Test
    fun legacyGameSecretIsAdoptedIntoOwnerKeyOnce() {
        val prefs = FakePrefs()
        prefs.backing["salt.game-1"] = "legacy-salt"
        val namespaced = FamilyStateManifest.crazySaltKey("fam-a", "game-1")
        assertEquals(
            "legacy-salt",
            FamilyStateManifest.namespacedOrAdoptLegacy(
                prefs, namespaced, FamilyStateManifest.legacyCrazySaltKey("game-1"),
            ),
        )
        assertEquals("legacy-salt", prefs.backing[namespaced])
        assertFalse("legacy key deleted after adoption", prefs.contains("salt.game-1"))
        // Namespaced value wins; nothing else moves.
        prefs.backing["salt.game-2"] = "legacy-2"
        prefs.backing[FamilyStateManifest.crazySaltKey("fam-a", "game-2")] = "owned-2"
        assertEquals(
            "owned-2",
            FamilyStateManifest.namespacedOrAdoptLegacy(
                prefs,
                FamilyStateManifest.crazySaltKey("fam-a", "game-2"),
                FamilyStateManifest.legacyCrazySaltKey("game-2"),
            ),
        )
        assertEquals("legacy-2", prefs.backing["salt.game-2"])
        assertNull(
            FamilyStateManifest.namespacedOrAdoptLegacy(
                prefs,
                FamilyStateManifest.crazySaltKey("fam-a", "game-3"),
                FamilyStateManifest.legacyCrazySaltKey("game-3"),
            ),
        )
    }

    // MARK: Owner-keyed caches

    @Test
    fun chatMediaCacheKeysCarryTheirFamilyOwner() {
        assertEquals(
            "fam-a:blob-1",
            FamilyStateManifest.chatMediaCacheKey("FAM-A", "BLOB-1"),
        )
        val cache = mutableMapOf(
            "fam-a:blob-1" to byteArrayOf(1),
            "fam-a:blob-2" to byteArrayOf(2),
            "fam-b:blob-1" to byteArrayOf(3),
            "blob-legacy" to byteArrayOf(4),
        )
        val erased = FamilyStateManifest.eraseChatMediaForFamily(cache, "FAM-A")
        assertEquals(listOf("blob-1", "blob-2"), erased)
        assertEquals(setOf("fam-b:blob-1", "blob-legacy"), cache.keys)
    }

    @Test
    fun chatMediaFilesAreFamilyKeyedAndDeletedForOneFamily() {
        val dir = Files.createTempDirectory("manifest-test").toFile()
        try {
            val mine = File(dir, FamilyStateManifest.chatMediaFileName("fam-a", "blob-1", "mp4"))
            val otherFamily = File(dir, FamilyStateManifest.chatMediaFileName("fam-b", "blob-1", "mp4"))
            val otherBlob = File(dir, FamilyStateManifest.chatMediaFileName("fam-a", "blob-2", "mp4"))
            listOf(mine, otherFamily, otherBlob).forEach { it.writeBytes(byteArrayOf(1)) }
            assertTrue(FamilyStateManifest.isChatMediaFileFor(mine.name, "FAM-A", "BLOB-1"))
            assertFalse(FamilyStateManifest.isChatMediaFileFor(otherFamily.name, "fam-a", "blob-1"))
            // Owner-prefix scan: every fam-a file goes (incl. blobs no
            // longer in the in-memory cache), fam-b's file stays.
            FamilyStateManifest.deleteChatMediaFiles(dir, "fam-a")
            assertFalse(mine.exists())
            assertFalse(otherBlob.exists())
            assertTrue(otherFamily.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun turnCachesArePerFamily() {
        val caches = FamilyStateManifest.TurnCaches()
        val creds = TurnCredentials(fetchedAt = 10L)
        caches.cacheFor("FAM-A").put(creds, 10L)
        assertSame(caches.cacheFor("fam-a"), caches.cacheFor("FAM-A"))
        assertEquals(creds, caches.cacheFor("fam-a").get(20L))
        assertNull("family B never sees family A's TURN credentials", caches.cacheFor("fam-b").get(20L))
        caches.eraseFamily("FAM-A")
        assertNull(caches.cacheFor("fam-a").get(20L))
        caches.cacheFor("fam-b").put(creds, 10L)
        caches.clearAll()
        assertNull(caches.cacheFor("fam-b").get(20L))
    }
}
