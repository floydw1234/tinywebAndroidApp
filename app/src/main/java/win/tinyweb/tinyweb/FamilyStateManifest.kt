package win.tinyweb.tinyweb

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import win.tinyweb.wire.TurnCredentialsCache

/**
 * What a family keeps on this phone outside its own [AppViewModel], and
 * how forgetting it erases that. Nothing on screen is listed here: each
 * family has its own model ([PhoneModel]), so switching clears nothing.
 *
 * Durable per-family stores: the `Family` record itself belongs to
 * `FamilyStore` (the single writer; forget drops the record through
 * the existing persist). Game secrets (Crazy Eights salt, battleship
 * salt+fleet) live in `eights`/`battleship` prefs under owner-keyed
 * names; the photo-seen marker lives in `photos_seen` under
 * `photos.seen.v1.<familyId>`, and how far its notices were read in
 * `notices_seen`. Forget erases exactly the removed
 * family's keys ([eraseFamilyDurableState]); `resetAll` clears the
 * files whole ([clearAllDurableState]). Legacy global
 * `salt.<gameId>`/`fleet.<gameId>` keys are adopted one-way on first
 * read by the owning family (copied to the owner-keyed name, legacy
 * key deleted) so committed in-flight games keep their secret;
 * writes only ever use the owner-keyed format.
 *
 * TURN credentials and decrypted chat-media bytes are held by the
 * family's own model and go with it; decrypted media files are named by
 * family id + blob id.
 */
object FamilyStateManifest {

    // MARK: Durable prefs (game secrets, photo-seen marker)

    const val EIGHTS_PREFS: String = "eights"
    const val BATTLESHIP_PREFS: String = "battleship"
    const val PHOTO_SEEN_PREFS: String = "photos_seen"
    const val NOTICES_SEEN_PREFS: String = "notices_seen"
    /** Where the dots' light check is in each family's notices, and which families have something new. */
    const val DOTS_PREFS: String = "dots_seen"

    /** Which phones each member is known to use ([KnownPhones]). */
    const val KNOWN_PHONES_PREFS: String = "known_phones"

    fun knownPhonesKey(familyId: String): String = "phones.v1.${familyId.lowercase()}"
    /** Whether the family's box has shown whose phones are whose ([PrefsBoxVouching]). */
    fun boxVouchesKey(familyId: String): String = "vouches.v1.${familyId.lowercase()}"

    fun dotsMarkKey(familyId: String): String = "dots.mark.v1.${familyId.lowercase()}"
    fun dotsNewKey(familyId: String): String = "dots.new.v1.${familyId.lowercase()}"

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

    /** Neighborhood notices come from the family's box too, so there is one per family. */
    fun noticesSeenKey(familyId: String): String =
        "notices.seen.v1.${familyId.lowercase()}"

    /** A neighborhood has its own photo wall, so its own marker under the family's. */
    fun photoSeenKey(familyId: String, hoodBaseUrl: String): String =
        "${photoSeenKey(familyId)}.hood.$hoodBaseUrl"

    /** Erases what this phone kept for one of [familyId]'s neighborhoods (leave). */
    fun eraseNeighborhoodDurableState(context: Context, familyId: String, hoodBaseUrl: String) =
        context.getSharedPreferences(PHOTO_SEEN_PREFS, Context.MODE_PRIVATE)
            .edit().remove(photoSeenKey(familyId, hoodBaseUrl)).apply()

    /** The neighborhood is the same one at another address: what was seen there stays seen. */
    fun moveNeighborhoodDurableState(context: Context, familyId: String, from: String, to: String) {
        val photos = context.getSharedPreferences(PHOTO_SEEN_PREFS, Context.MODE_PRIVATE)
        val seen = photos.getString(photoSeenKey(familyId, from), null) ?: return
        photos.edit().putString(photoSeenKey(familyId, to), seen).apply()
    }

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
        val photos = context.getSharedPreferences(PHOTO_SEEN_PREFS, Context.MODE_PRIVATE)
        photos.edit()
            .apply { photos.all.keys.filter { it == photoSeenKey(fid) || it.startsWith("${photoSeenKey(fid)}.hood.") }.forEach { remove(it) } }
            .apply()
        context.getSharedPreferences(NOTICES_SEEN_PREFS, Context.MODE_PRIVATE)
            .edit().remove(noticesSeenKey(fid)).apply()
        context.getSharedPreferences(DOTS_PREFS, Context.MODE_PRIVATE)
            .edit().remove(dotsMarkKey(fid)).remove(dotsNewKey(fid)).apply()
        context.getSharedPreferences(KNOWN_PHONES_PREFS, Context.MODE_PRIVATE)
            .edit().remove(knownPhonesKey(fid)).remove(boxVouchesKey(fid)).apply()
    }

    /** Clears every manifest prefs file whole (erase-all / reset). */
    fun clearAllDurableState(context: Context) {
        for (name in listOf(EIGHTS_PREFS, BATTLESHIP_PREFS, PHOTO_SEEN_PREFS, NOTICES_SEEN_PREFS, DOTS_PREFS, KNOWN_PHONES_PREFS, BoxMemory.PREFS)) {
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

