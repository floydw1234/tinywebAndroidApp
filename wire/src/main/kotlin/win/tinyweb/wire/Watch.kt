package win.tinyweb.wire

/**
 * Watch (family video library): library blob announcements (165),
 * library items (166, TWWATCH) and resume progress (167, TWPROG).
 *
 * Items and progress ride in the clear, signed by the issuing
 * member's device key — the events/reactions/locations precedent.
 * Library media is a blob whose content IS the raw file bytes: the
 * announcement carries the library flag, NO key wraps and NO
 * group/session reference, and the item is created only after the
 * media blob is announced and uploaded.
 */

/** BlobKeyWrap (content.proto fields 1-5). Empty for library blobs. */
data class BlobKeyWrap(
    val recipientMemberPubkey: ByteArray = ByteArray(0),
    val recipientDevicePubkey: ByteArray = ByteArray(0),
    val ephemeralPubkey: ByteArray = ByteArray(0),
    val keyNonce: ByteArray = ByteArray(0),
    val wrappedKey: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, recipientMemberPubkey),
        ProtoWriter.bytesField(2, recipientDevicePubkey),
        ProtoWriter.bytesField(3, ephemeralPubkey),
        ProtoWriter.bytesField(4, keyNonce),
        ProtoWriter.bytesField(5, wrappedKey),
    )

    companion object {
        fun parse(bytes: ByteArray): BlobKeyWrap {
            var rm = ByteArray(0); var rd = ByteArray(0); var eph = ByteArray(0)
            var nonce = ByteArray(0); var wrapped = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> rm = r.readBytes()
                    2 -> rd = r.readBytes()
                    3 -> eph = r.readBytes()
                    4 -> nonce = r.readBytes()
                    5 -> wrapped = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return BlobKeyWrap(rm, rd, eph, nonce, wrapped)
        }
    }
}

/** BlobAnnouncement (content.proto fields 1-16), signed-not-encrypted record. */
data class BlobAnnouncement(
    val blobId: ByteArray = ByteArray(0),
    val size: Long = 0L,
    val kind: String = "",
    val filename: String = "",
    val senderMemberPubkey: ByteArray = ByteArray(0),
    val senderDevicePubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    val groupId: ByteArray = ByteArray(0),
    val sessionId: ByteArray = ByteArray(0),
    val keyWraps: List<BlobKeyWrap> = emptyList(),
    val signature: ByteArray = ByteArray(0),
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val library: Boolean = false,
) {
    fun serialize(): ByteArray {
        var out = ProtoWriter.concat(
            ProtoWriter.bytesField(1, blobId),
            ProtoWriter.varintField(2, size),
            ProtoWriter.stringField(3, kind),
            ProtoWriter.stringField(4, filename),
            ProtoWriter.bytesField(5, senderMemberPubkey),
            ProtoWriter.bytesField(6, senderDevicePubkey),
            ProtoWriter.varintField(7, createdAt),
            ProtoWriter.varintField(8, updatedAt),
            ProtoWriter.boolField(9, deleted),
            ProtoWriter.bytesField(10, groupId),
            ProtoWriter.bytesField(11, sessionId),
        )
        for (w in keyWraps) out += ProtoWriter.bytesField(12, w.serialize())
        out += ProtoWriter.concat(
            ProtoWriter.bytesField(13, signature),
            ProtoWriter.bytesField(14, actorMemberPubkey),
            ProtoWriter.bytesField(15, actorDevicePubkey),
            ProtoWriter.boolField(16, library),
        )
        return out
    }

    companion object {
        fun parse(bytes: ByteArray): BlobAnnouncement {
            var blobId = ByteArray(0); var size = 0L; var kind = ""; var filename = ""
            var sm = ByteArray(0); var sd = ByteArray(0); var created = 0L; var updated = 0L
            var deleted = false; var group = ByteArray(0); var session = ByteArray(0)
            val wraps = mutableListOf<BlobKeyWrap>()
            var sig = ByteArray(0); var am = ByteArray(0); var ad = ByteArray(0); var library = false
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> blobId = r.readBytes()
                    2 -> size = r.readVarintValue()
                    3 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    4 -> filename = String(r.readBytes(), Charsets.UTF_8)
                    5 -> sm = r.readBytes()
                    6 -> sd = r.readBytes()
                    7 -> created = r.readVarintValue()
                    8 -> updated = r.readVarintValue()
                    9 -> deleted = r.readVarintValue() != 0L
                    10 -> group = r.readBytes()
                    11 -> session = r.readBytes()
                    12 -> wraps.add(BlobKeyWrap.parse(r.readBytes()))
                    13 -> sig = r.readBytes()
                    14 -> am = r.readBytes()
                    15 -> ad = r.readBytes()
                    16 -> library = r.readVarintValue() != 0L
                    else -> r.skip(wt)
                }
            }
            return BlobAnnouncement(blobId, size, kind, filename, sm, sd, created, updated, deleted, group, session, wraps, sig, am, ad, library)
        }
    }
}

/** WatchLibraryItem (content.proto fields 1-18), signed-not-encrypted record. */
data class WatchLibraryItem(
    val itemId: ByteArray = ByteArray(0),
    val title: String = "",
    val kind: String = "movie",
    val showTitle: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val runtimeSeconds: Long = 0L,
    val mediaBlobId: ByteArray = ByteArray(0),
    val posterBlobId: ByteArray = ByteArray(0),
    val format: String = "mp4",
    val addedByMemberPubkey: ByteArray = ByteArray(0),
    val addedByDevicePubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    val signature: ByteArray = ByteArray(0),
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, itemId),
        ProtoWriter.stringField(2, title),
        ProtoWriter.stringField(3, kind),
        ProtoWriter.stringField(4, showTitle),
        ProtoWriter.varintField(5, season.toLong()),
        ProtoWriter.varintField(6, episode.toLong()),
        ProtoWriter.varintField(7, runtimeSeconds),
        ProtoWriter.bytesField(8, mediaBlobId),
        ProtoWriter.bytesField(9, posterBlobId),
        ProtoWriter.stringField(10, format),
        ProtoWriter.bytesField(11, addedByMemberPubkey),
        ProtoWriter.bytesField(12, addedByDevicePubkey),
        ProtoWriter.varintField(13, createdAt),
        ProtoWriter.varintField(14, updatedAt),
        ProtoWriter.boolField(15, deleted),
        ProtoWriter.bytesField(16, signature),
        ProtoWriter.bytesField(17, actorMemberPubkey),
        ProtoWriter.bytesField(18, actorDevicePubkey),
    )

    companion object {
        fun parse(bytes: ByteArray): WatchLibraryItem {
            var id = ByteArray(0); var title = ""; var kind = ""; var show = ""
            var season = 0; var episode = 0; var runtime = 0L
            var media = ByteArray(0); var poster = ByteArray(0); var format = ""
            var abm = ByteArray(0); var abd = ByteArray(0)
            var created = 0L; var updated = 0L; var deleted = false
            var sig = ByteArray(0); var am = ByteArray(0); var ad = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> id = r.readBytes()
                    2 -> title = String(r.readBytes(), Charsets.UTF_8)
                    3 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    4 -> show = String(r.readBytes(), Charsets.UTF_8)
                    5 -> season = r.readVarintValue().toInt()
                    6 -> episode = r.readVarintValue().toInt()
                    7 -> runtime = r.readVarintValue()
                    8 -> media = r.readBytes()
                    9 -> poster = r.readBytes()
                    10 -> format = String(r.readBytes(), Charsets.UTF_8)
                    11 -> abm = r.readBytes()
                    12 -> abd = r.readBytes()
                    13 -> created = r.readVarintValue()
                    14 -> updated = r.readVarintValue()
                    15 -> deleted = r.readVarintValue() != 0L
                    16 -> sig = r.readBytes()
                    17 -> am = r.readBytes()
                    18 -> ad = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return WatchLibraryItem(id, title, kind, show, season, episode, runtime, media, poster, format, abm, abd, created, updated, deleted, sig, am, ad)
        }
    }
}

/** WatchProgress (content.proto fields 1-7), signed-not-encrypted record. */
data class WatchProgress(
    val itemId: ByteArray = ByteArray(0),
    val positionSeconds: Long = 0L,
    val watched: Boolean = false,
    val updatedAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, itemId),
        ProtoWriter.varintField(2, positionSeconds),
        ProtoWriter.boolField(3, watched),
        ProtoWriter.varintField(4, updatedAt),
        ProtoWriter.bytesField(5, actorMemberPubkey),
        ProtoWriter.bytesField(6, actorDevicePubkey),
        ProtoWriter.bytesField(7, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): WatchProgress {
            var id = ByteArray(0); var pos = 0L; var watched = false; var updated = 0L
            var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> id = r.readBytes()
                    2 -> pos = r.readVarintValue()
                    3 -> watched = r.readVarintValue() != 0L
                    4 -> updated = r.readVarintValue()
                    5 -> am = r.readBytes()
                    6 -> ad = r.readBytes()
                    7 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return WatchProgress(id, pos, watched, updated, am, ad, sig)
        }
    }
}

/** One library item as listed by GET /watch/items (hex ids). */
data class WatchItem(
    val itemIdHex: String,
    val title: String,
    val kind: String,
    val showTitle: String,
    val season: Int,
    val episode: Int,
    val runtimeSeconds: Long,
    val mediaBlobHex: String,
    val posterBlobHex: String,
    val format: String,
    val addedByMemberHex: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** The adder's device, as listed by the box; needed for a faithful tombstone. */
    val addedByDeviceHex: String = "",
    val can: Capabilities = Capabilities.NONE,
)

/** One own-progress row as listed by GET /watch/progress (hex ids). */
data class WatchProgressRow(
    val itemIdHex: String,
    val memberHex: String,
    val positionSeconds: Long,
    val watched: Boolean,
    val updatedAt: Long,
)

object Watch {

    private fun recordEnvelope(actor: Identity, contentType: Int, updatedAt: Long, payload: ByteArray): Envelope {
        val header = EnvelopeHeader(1, contentType, 1, updatedAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /**
     * Library announcement for [bytes] already hashed to [blobId]:
     * library flag set, NO key wraps, NO group/session reference.
     */
    fun buildLibraryBlobEnvelope(
        actor: Identity, blobId: ByteArray, size: Long, kind: String, filename: String,
        createdAt: Long, updatedAt: Long,
    ): Envelope {
        val unsigned = BlobAnnouncement(
            blobId = blobId, size = size, kind = kind, filename = filename,
            senderMemberPubkey = actor.memberPubkey, senderDevicePubkey = actor.devicePubkey,
            createdAt = createdAt, updatedAt = updatedAt,
            actorMemberPubkey = actor.memberPubkey, actorDevicePubkey = actor.devicePubkey,
            library = true,
        )
        val sig = Crypto.ed25519Sign(Digests.blobDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        val header = EnvelopeHeader(1, ContentTypes.BLOB_ANNOUNCEMENT, 1, updatedAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, record.serialize()), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, record.serialize(), emptyList(), envSig)
    }

    fun verifyBlobAnnouncement(record: BlobAnnouncement): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.blobDigest(record), record.actorDevicePubkey)
    }

    /** Item envelope; added_by defaults to the actor on first issue. */
    fun buildWatchItemEnvelope(actor: Identity, item: WatchLibraryItem): Envelope {
        val filled = item.copy(
            addedByMemberPubkey = if (item.addedByMemberPubkey.isEmpty()) actor.memberPubkey else item.addedByMemberPubkey,
            addedByDevicePubkey = if (item.addedByDevicePubkey.isEmpty()) actor.devicePubkey else item.addedByDevicePubkey,
            actorMemberPubkey = actor.memberPubkey, actorDevicePubkey = actor.devicePubkey,
        )
        val sig = Crypto.ed25519Sign(Digests.watchItemDigest(filled), actor.deviceSecret)
        val record = filled.copy(signature = sig)
        return recordEnvelope(actor, ContentTypes.WATCH_LIBRARY_ITEM, record.updatedAt, record.serialize())
    }

    fun verifyWatchItem(record: WatchLibraryItem): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.watchItemDigest(record), record.actorDevicePubkey)
    }

    fun buildWatchProgressEnvelope(actor: Identity, itemId: ByteArray, positionSeconds: Long, watched: Boolean, updatedAt: Long): Envelope {
        val unsigned = WatchProgress(itemId, positionSeconds, watched, updatedAt, actor.memberPubkey, actor.devicePubkey)
        val sig = Crypto.ed25519Sign(Digests.watchProgressDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        return recordEnvelope(actor, ContentTypes.WATCH_PROGRESS, record.updatedAt, record.serialize())
    }

    fun verifyWatchProgress(record: WatchProgress): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.watchProgressDigest(record), record.actorDevicePubkey)
    }

    /** How often a playing viewer saves progress, matching iOS (15 s). */
    const val PROGRESS_SAVE_INTERVAL_SECONDS: Long = 15L

    /**
     * Tombstone envelope for DELETE /watch/items/:id: the listed item
     * re-issued with deleted = true at [updatedAt]. The box requires
     * the tombstone to name the same item, keep its adder, and be
     * signed by the adder's device (watch.rs verify_watch_item_envelope).
     */
    fun buildWatchItemTombstone(actor: Identity, item: WatchItem, updatedAt: Long): Envelope {
        val record = WatchLibraryItem(
            itemId = Hex.decode(item.itemIdHex),
            title = item.title,
            kind = item.kind,
            showTitle = item.showTitle,
            season = item.season,
            episode = item.episode,
            runtimeSeconds = item.runtimeSeconds,
            mediaBlobId = Hex.decode(item.mediaBlobHex),
            posterBlobId = if (item.posterBlobHex.isBlank()) ByteArray(0) else Hex.decode(item.posterBlobHex),
            format = item.format,
            addedByMemberPubkey = if (item.addedByMemberHex.isBlank()) ByteArray(0) else Hex.decode(item.addedByMemberHex),
            addedByDevicePubkey = if (item.addedByDeviceHex.isBlank()) ByteArray(0) else Hex.decode(item.addedByDeviceHex),
            createdAt = item.createdAt,
            updatedAt = updatedAt,
            deleted = true,
        )
        return buildWatchItemEnvelope(actor, record)
    }
}

/** Resume / watched math and shelf grouping (pure, JVM-testable). */
object WatchMath {

    /** Effective runtime: the item's runtime, or the player's duration when runtime is 0. */
    fun effectiveRuntimeSeconds(runtimeSeconds: Long, playerDurationSeconds: Long): Long =
        if (runtimeSeconds > 0) runtimeSeconds else playerDurationSeconds

    /** Watched = position at or past 90% of the effective runtime. */
    fun isWatched(positionSeconds: Long, runtimeSeconds: Long, playerDurationSeconds: Long): Boolean {
        val effective = effectiveRuntimeSeconds(runtimeSeconds, playerDurationSeconds)
        if (effective <= 0L || positionSeconds <= 0L) return false
        return positionSeconds * 10 >= effective * 9
    }

    /** Progress-bar fraction 0..1 against the effective runtime (0 when unknown). */
    fun progressFraction(positionSeconds: Long, runtimeSeconds: Long, playerDurationSeconds: Long): Float {
        val effective = effectiveRuntimeSeconds(runtimeSeconds, playerDurationSeconds)
        if (effective <= 0L || positionSeconds <= 0L) return 0f
        return (positionSeconds.toFloat() / effective.toFloat()).coerceIn(0f, 1f)
    }

    /** True when a periodic progress save is due (first save is due at once). */
    fun isProgressSaveDue(lastSavedAtSeconds: Long, nowSeconds: Long): Boolean =
        lastSavedAtSeconds <= 0L || nowSeconds - lastSavedAtSeconds >= Watch.PROGRESS_SAVE_INTERVAL_SECONDS

    /** Saved positions below this are treated as not started. */
    const val RESUME_MIN_SECONDS: Long = 10L

    /**
     * Where the TV should start an item: the saved position when a
     * valid one exists, else 0. Invalid when there is no row, the row
     * is marked watched, the position is under [RESUME_MIN_SECONDS],
     * or the position is at/past the watched threshold ([isWatched])
     * for the item's runtime.
     */
    fun resumePositionSeconds(progress: WatchProgressRow?, runtimeSeconds: Long): Long {
        if (progress == null || progress.watched) return 0L
        if (progress.positionSeconds < RESUME_MIN_SECONDS) return 0L
        if (isWatched(progress.positionSeconds, runtimeSeconds, 0L)) return 0L
        return progress.positionSeconds
    }

    /** Continue Watching: started (>0), not finished, most recent first. */
    fun continueWatching(items: List<WatchItem>, progressByItem: Map<String, WatchProgressRow>): List<WatchItem> =
        items.filter { item ->
            val p = progressByItem[item.itemIdHex.lowercase()] ?: return@filter false
            p.positionSeconds > 0 && !p.watched && !isWatched(p.positionSeconds, item.runtimeSeconds, 0L)
        }.sortedByDescending { progressByItem[it.itemIdHex.lowercase()]!!.updatedAt }

    fun movies(items: List<WatchItem>): List<WatchItem> =
        items.filter { it.kind == "movie" }

    /** Shows grouped by show title; episodes ordered by season, then episode, then title. */
    fun shows(items: List<WatchItem>): Map<String, List<WatchItem>> =
        items.filter { it.kind == "episode" }
            .groupBy { it.showTitle }
            .toSortedMap()
            .mapValues { (_, eps) -> eps.sortedWith(compareBy({ it.season }, { it.episode }, { it.title })) }
}

/**
 * Guards the resume position: it is snapshotted BEFORE any progress
 * save can fire, and a save from before the resume seek landed (an
 * early save at ~0) never overwrites the saved row.
 */
class ResumeGuard(snapshotPositionSeconds: Long) {
    val snapshot: Long = snapshotPositionSeconds.coerceAtLeast(0L)
    var seekApplied: Boolean = snapshot <= 0L
        private set

    fun onSeekApplied() { seekApplied = true }

    /** True when a save at [currentPositionSeconds] may go out. */
    fun allowSave(currentPositionSeconds: Long): Boolean =
        seekApplied || currentPositionSeconds >= snapshot
}

/** What the device found in a picked file (container + track codecs). */
data class MediaProbe(
    val containerMime: String?,
    val videoMime: String?,
    val audioMime: String?,
    val hasVideo: Boolean,
)

enum class FormatDecision { AS_IS, CONVERT, REFUSE }

/**
 * The library's allowed formats are a conversion TARGET, not a gate:
 * MP4 H.264+AAC goes as-is, anything else playable is converted on
 * this device, and only a file with nothing convertible is refused.
 */
object WatchFormats {
    const val TARGET_FORMAT: String = "mp4"

    fun decide(probe: MediaProbe): Pair<FormatDecision, String> {
        if (!probe.hasVideo || probe.videoMime == null) {
            return FormatDecision.REFUSE to
                "That file has no video we can play. Pick a video file — if it is a video this phone cannot read, try converting it to MP4 on a computer first."
        }
        val container = (probe.containerMime ?: "").lowercase()
        val video = probe.videoMime.lowercase()
        val audio = (probe.audioMime ?: "").lowercase()
        val isMp4 = container.contains("mp4") || container.contains("m4v")
        val isAvc = video.contains("avc") || video.contains("h264")
        val isAac = audio.isEmpty() || audio.contains("mp4a") || audio.contains("aac")
        return if (isMp4 && isAvc && isAac) {
            FormatDecision.AS_IS to "Already MP4 with H.264 video and AAC sound — it can go up as it is."
        } else {
            FormatDecision.CONVERT to "This video is not yet in the library format, so we will convert it to MP4 on this phone first. That can take a while for a long video."
        }
    }
}
