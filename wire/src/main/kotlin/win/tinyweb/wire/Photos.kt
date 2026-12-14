package win.tinyweb.wire

/**
 * Photo wall: photo posts (content type 184, TWPOST/TWPOSTID),
 * blob announcements for the wall strip (165, TWBLOB — reusing
 * [BlobAnnouncement] / [Digests.blobDigest] from Watch.kt), and
 * photo comments (content type 176, TWPHOTO). Mirrors the
 * iPhone's PhotoPosts.swift / PhotoComments.swift; field shapes
 * verified against photoposts.rs / photocomments.rs / blobs.rs
 * and api.rs (Rust wins on any disagreement).
 *
 * Both JSON records are carried in the clear and their envelopes
 * are signed by the DEVICE key — the Chores/EventRsvps pattern.
 */

/** JSON payload inside a photo-post envelope (184): exactly seven fields. Hex lowercase; post_id 32 chars, keys 64, signature 128. */
data class PhotoPostPayload(
    val postId: String,
    val blobId: String,
    val caption: String,
    val posterMemberPubkey: String,
    val posterDevicePubkey: String,
    val createdAt: Long,
    val signature: String,
)

/**
 * One photo post as `GET /photo-posts` returns it, newest first
 * (created_at desc, blob_id desc tie-break). Only blob_id and
 * created_at are required; every aux field defaults (post_id
 * null for legacy, caption "", pubkeys "", blob_created_at/size
 * 0, kind "photo", filename "", comment_count 0) so one odd row
 * never fails the feed.
 */
data class NodePhotoPost(
    val postId: String? = null,
    val blobId: String,
    val caption: String = "",
    val posterMemberPubkey: String = "",
    val posterDevicePubkey: String = "",
    val createdAt: Long = 0L,
    val blobCreatedAt: Long = 0L,
    val size: Long = 0L,
    val kind: String = "photo",
    val filename: String = "",
    val commentCount: Int = 0,
) {
    val id: String get() = blobId
}

/** JSON payload inside a photo-comment envelope (176): exactly seven fields. comment_id is 16 RANDOM bytes (hex32), NOT derived. */
data class PhotoCommentPayload(
    val photo: String,
    val text: String,
    val commentId: String,
    val actorMemberPubkey: String,
    val actorDevicePubkey: String,
    val createdAt: Long,
    val signature: String,
)

/**
 * One comment as `GET /photo-comments` returns it, posting order.
 * NOTE the reply renames actor_* to member_pubkey/device_pubkey;
 * an author_member_pubkey alias is tolerated on decode.
 */
data class NodePhotoComment(
    val commentId: String = "",
    val memberPubkey: String = "",
    val text: String,
    val createdAt: Long = 0L,
) {
    val id: String get() = if (commentId.isNotEmpty()) commentId else "$memberPubkey-$createdAt-${text.hashCode()}"
}

/** One family photo on the wall strip, built from a type-165 blob announcement. */
data class NodeWallPhoto(
    val blobId: String,
    val createdAt: Long = 0L,
    val memberPubkey: String = "",
    val kind: String = "photo",
    val filename: String = "",
    val size: Long = 0L,
) {
    val id: String get() = blobId
}

object Photos {
    const val MAX_CAPTION_BYTES: Int = 2000
    const val MAX_COMMENT_BYTES: Int = 4096

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    // ---- Type 184: photo posts ----

    /** Canonical JSON bytes for a post payload (sorted keys), deriving post_id and signing TWPOST with the DEVICE key. */
    fun encodePhotoPostPayload(blobIdHex: String, caption: String, actor: Identity, createdAt: Long): ByteArray {
        require(caption.toByteArray(Charsets.UTF_8).size <= MAX_CAPTION_BYTES) { "caption is too long" }
        val normalized = blobIdHex.trim().lowercase()
        val blobId = Hex.decode(normalized)
        require(blobId.size == 32) { "blob_id is not 32 bytes" }
        val postId = Digests.derivedPhotoPostId(blobId)
        val digest = Digests.photoPostDigest(blobId, postId, actor.memberPubkey, actor.devicePubkey, createdAt, caption)
        val signature = Crypto.ed25519Sign(digest, actor.deviceSecret)
        val payload = PhotoPostPayload(
            postId = Hex.encode(postId),
            blobId = normalized,
            caption = caption,
            posterMemberPubkey = actor.memberHex(),
            posterDevicePubkey = actor.deviceHex(),
            createdAt = createdAt,
            signature = Hex.encode(signature),
        )
        return encodePhotoPostPayload(payload)
    }

    /** Canonical JSON bytes for [payload] (sorted keys: blob_id, caption, created_at, post_id, poster_device_pubkey, poster_member_pubkey, signature). */
    fun encodePhotoPostPayload(payload: PhotoPostPayload): ByteArray =
        ("{\"blob_id\":\"${esc(payload.blobId.lowercase())}\",\"caption\":\"${esc(payload.caption)}\"," +
            "\"created_at\":${payload.createdAt},\"post_id\":\"${esc(payload.postId.lowercase())}\"," +
            "\"poster_device_pubkey\":\"${esc(payload.posterDevicePubkey.lowercase())}\"," +
            "\"poster_member_pubkey\":\"${esc(payload.posterMemberPubkey.lowercase())}\"," +
            "\"signature\":\"${esc(payload.signature.lowercase())}\"}")
            .toByteArray(Charsets.UTF_8)

    fun decodePhotoPostPayload(bytes: ByteArray): PhotoPostPayload {
        val text = String(bytes, Charsets.UTF_8)
        return PhotoPostPayload(
            postId = NodeClient.extractJsonString(text, "post_id") ?: throw IllegalArgumentException("Photo post is missing its post_id."),
            blobId = NodeClient.extractJsonString(text, "blob_id") ?: throw IllegalArgumentException("Photo post is missing its blob_id."),
            caption = NodeClient.extractJsonString(text, "caption") ?: throw IllegalArgumentException("Photo post is missing its caption."),
            posterMemberPubkey = NodeClient.extractJsonString(text, "poster_member_pubkey") ?: throw IllegalArgumentException("Photo post is missing its poster_member_pubkey."),
            posterDevicePubkey = NodeClient.extractJsonString(text, "poster_device_pubkey") ?: throw IllegalArgumentException("Photo post is missing its poster_device_pubkey."),
            createdAt = NodeClient.extractJsonLong(text, "created_at") ?: throw IllegalArgumentException("Photo post is missing its created_at."),
            signature = NodeClient.extractJsonString(text, "signature") ?: throw IllegalArgumentException("Photo post is missing its signature."),
        )
    }

    /** Clear-JSON envelope (184) signed by the device key: no recipients, no group, no keywraps, zero nonce. Header timestamp = created_at. */
    fun buildPhotoPostEnvelope(actor: Identity, blobIdHex: String, caption: String, now: Long): Envelope {
        val payload = encodePhotoPostPayload(blobIdHex, caption, actor, now)
        val header = EnvelopeHeader(1, ContentTypes.PHOTO_POST, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** The JSON payload inside a photo-post envelope built locally. */
    fun photoPostPayloadInEnvelope(envelope: Envelope): PhotoPostPayload =
        decodePhotoPostPayload(envelope.payloadCiphertext)

    /** True when the envelope's device signature over TWENVELOPE verifies against its header sender. */
    fun verifyPhotoPostEnvelope(envelope: Envelope): Boolean {
        if (envelope.header.senderPubkey.size != 32 || envelope.signature.size != 64) return false
        return Crypto.ed25519Verify(
            envelope.signature,
            Digests.envelopeDigest(envelope.header, envelope.payloadCiphertext),
            envelope.header.senderPubkey,
        )
    }

    /** True when the payload's TWPOST signature verifies and post_id matches the derived id for blob_id. */
    fun verifyPhotoPostPayload(payload: PhotoPostPayload): Boolean {
        return try {
            val blobId = Hex.decode(payload.blobId)
            val postId = Hex.decode(payload.postId)
            val member = Hex.decode(payload.posterMemberPubkey)
            val device = Hex.decode(payload.posterDevicePubkey)
            val signature = Hex.decode(payload.signature)
            if (blobId.size != 32 || postId.size != 16 || member.size != 32 || device.size != 32 || signature.size != 64) return false
            if (!postId.contentEquals(Digests.derivedPhotoPostId(blobId))) return false
            Crypto.ed25519Verify(signature, Digests.photoPostDigest(blobId, postId, member, device, payload.createdAt, payload.caption), device)
        } catch (e: Exception) {
            false
        }
    }

    // ---- Type 176: photo comments ----

    /** Canonical JSON bytes for a comment payload (sorted keys), signing TWPHOTO with the DEVICE key. [commentId] is 16 random bytes supplied by the caller. */
    fun encodePhotoCommentPayload(photoBlobIdHex: String, text: String, commentId: ByteArray, actor: Identity, createdAt: Long): ByteArray {
        require(text.isNotEmpty()) { "comment text is empty" }
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_COMMENT_BYTES) { "comment text is too long" }
        require(commentId.size == 16) { "comment_id is not 16 bytes" }
        val normalized = photoBlobIdHex.trim().lowercase()
        val photo = Hex.decode(normalized)
        require(photo.size == 32) { "photo is not 32 bytes" }
        val digest = Digests.photoCommentDigest(photo, commentId, actor.memberPubkey, actor.devicePubkey, createdAt, text)
        val signature = Crypto.ed25519Sign(digest, actor.deviceSecret)
        val payload = PhotoCommentPayload(
            photo = normalized,
            text = text,
            commentId = Hex.encode(commentId),
            actorMemberPubkey = actor.memberHex(),
            actorDevicePubkey = actor.deviceHex(),
            createdAt = createdAt,
            signature = Hex.encode(signature),
        )
        return encodePhotoCommentPayload(payload)
    }

    /** Canonical JSON bytes for [payload] (sorted keys: actor_device_pubkey, actor_member_pubkey, comment_id, created_at, photo, signature, text). */
    fun encodePhotoCommentPayload(payload: PhotoCommentPayload): ByteArray =
        ("{\"actor_device_pubkey\":\"${esc(payload.actorDevicePubkey.lowercase())}\",\"actor_member_pubkey\":\"${esc(payload.actorMemberPubkey.lowercase())}\"," +
            "\"comment_id\":\"${esc(payload.commentId.lowercase())}\",\"created_at\":${payload.createdAt}," +
            "\"photo\":\"${esc(payload.photo.lowercase())}\",\"signature\":\"${esc(payload.signature.lowercase())}\",\"text\":\"${esc(payload.text)}\"}")
            .toByteArray(Charsets.UTF_8)

    fun decodePhotoCommentPayload(bytes: ByteArray): PhotoCommentPayload {
        val text = String(bytes, Charsets.UTF_8)
        return PhotoCommentPayload(
            photo = NodeClient.extractJsonString(text, "photo") ?: throw IllegalArgumentException("Photo comment is missing its photo."),
            text = NodeClient.extractJsonString(text, "text") ?: throw IllegalArgumentException("Photo comment is missing its text."),
            commentId = NodeClient.extractJsonString(text, "comment_id") ?: throw IllegalArgumentException("Photo comment is missing its comment_id."),
            actorMemberPubkey = NodeClient.extractJsonString(text, "actor_member_pubkey") ?: throw IllegalArgumentException("Photo comment is missing its actor_member_pubkey."),
            actorDevicePubkey = NodeClient.extractJsonString(text, "actor_device_pubkey") ?: throw IllegalArgumentException("Photo comment is missing its actor_device_pubkey."),
            createdAt = NodeClient.extractJsonLong(text, "created_at") ?: throw IllegalArgumentException("Photo comment is missing its created_at."),
            signature = NodeClient.extractJsonString(text, "signature") ?: throw IllegalArgumentException("Photo comment is missing its signature."),
        )
    }

    /** Clear-JSON envelope (176) signed by the device key, with a fresh random 16-byte comment_id. Header timestamp = created_at. */
    fun buildPhotoCommentEnvelope(actor: Identity, photoBlobIdHex: String, text: String, now: Long): Envelope =
        buildPhotoCommentEnvelope(actor, photoBlobIdHex, text, Crypto.randomBytes(16), now)

    /** Same as [buildPhotoCommentEnvelope] with an explicit comment_id (tests / retries). */
    fun buildPhotoCommentEnvelope(actor: Identity, photoBlobIdHex: String, text: String, commentId: ByteArray, now: Long): Envelope {
        val payload = encodePhotoCommentPayload(photoBlobIdHex, text, commentId, actor, now)
        val header = EnvelopeHeader(1, ContentTypes.PHOTO_COMMENT, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** The JSON payload inside a photo-comment envelope built locally. */
    fun photoCommentPayloadInEnvelope(envelope: Envelope): PhotoCommentPayload =
        decodePhotoCommentPayload(envelope.payloadCiphertext)

    /** True when the envelope's device signature over TWENVELOPE verifies against its header sender. */
    fun verifyPhotoCommentEnvelope(envelope: Envelope): Boolean {
        if (envelope.header.senderPubkey.size != 32 || envelope.signature.size != 64) return false
        return Crypto.ed25519Verify(
            envelope.signature,
            Digests.envelopeDigest(envelope.header, envelope.payloadCiphertext),
            envelope.header.senderPubkey,
        )
    }

    /** True when the payload's TWPHOTO signature verifies against its actor device key. */
    fun verifyPhotoCommentPayload(payload: PhotoCommentPayload): Boolean {
        return try {
            val photo = Hex.decode(payload.photo)
            val commentId = Hex.decode(payload.commentId)
            val member = Hex.decode(payload.actorMemberPubkey)
            val device = Hex.decode(payload.actorDevicePubkey)
            val signature = Hex.decode(payload.signature)
            if (photo.size != 32 || commentId.size != 16 || member.size != 32 || device.size != 32 || signature.size != 64) return false
            Crypto.ed25519Verify(signature, Digests.photoCommentDigest(photo, commentId, member, device, payload.createdAt, payload.text), device)
        } catch (e: Exception) {
            false
        }
    }

    // ---- GET reply decoding (tolerant, hand-rolled like Chores) ----

    /** Rows of a GET /photo-posts reply. Only blob_id + created_at are required; rows missing either are skipped. */
    fun parsePhotoPosts(json: String): List<NodePhotoPost> =
        NodeClient.extractJsonObjects(json, "posts").mapNotNull { obj ->
            val blobId = NodeClient.extractJsonString(obj, "blob_id") ?: return@mapNotNull null
            val createdAt = NodeClient.extractJsonLong(obj, "created_at") ?: return@mapNotNull null
            NodePhotoPost(
                postId = NodeClient.extractJsonString(obj, "post_id"),
                blobId = blobId,
                caption = NodeClient.extractJsonString(obj, "caption") ?: "",
                posterMemberPubkey = NodeClient.extractJsonString(obj, "poster_member_pubkey") ?: "",
                posterDevicePubkey = NodeClient.extractJsonString(obj, "poster_device_pubkey") ?: "",
                createdAt = createdAt,
                blobCreatedAt = NodeClient.extractJsonLong(obj, "blob_created_at") ?: 0L,
                size = NodeClient.extractJsonLong(obj, "size") ?: 0L,
                kind = NodeClient.extractJsonString(obj, "kind") ?: "photo",
                filename = NodeClient.extractJsonString(obj, "filename") ?: "",
                commentCount = (NodeClient.extractJsonLong(obj, "comment_count") ?: 0L).toInt(),
            )
        }

    /** Rows of a GET /photo-comments reply (member_pubkey naming, author_member_pubkey alias tolerated). Only text + created_at are required. */
    fun parsePhotoComments(json: String): List<NodePhotoComment> =
        NodeClient.extractJsonObjects(json, "comments").mapNotNull { obj ->
            val text = NodeClient.extractJsonString(obj, "text") ?: return@mapNotNull null
            val createdAt = NodeClient.extractJsonLong(obj, "created_at") ?: return@mapNotNull null
            NodePhotoComment(
                commentId = NodeClient.extractJsonString(obj, "comment_id") ?: "",
                memberPubkey = NodeClient.extractJsonString(obj, "member_pubkey")
                    ?: NodeClient.extractJsonString(obj, "author_member_pubkey") ?: "",
                text = text,
                createdAt = createdAt,
            )
        }

    /**
     * Freshness merge for one photo's comments, mirroring iOS
     * `mergeFeedCommentsFromRecent`: type-176 envelopes from
     * `/content/recent` that the dedicated read might not have
     * indexed yet are added to [existing]. The envelope signature
     * is verified before its sender device is trusted, the payload
     * must name [blobIdHex], and the member is resolved from the
     * household roster by sender device (my own device maps to
     * [myMemberHex]); an unmappable sender is dropped, never shown
     * as a raw device hex. Duplicates match on (createdAt, text,
     * member), as iOS. The result is oldest first.
     */
    fun mergeCommentsFromRecent(
        existing: List<NodePhotoComment>,
        fetched: List<FetchedEnvelope>,
        blobIdHex: String,
        householdMembers: List<HouseholdMemberDevices>,
        myMemberHex: String?,
        myDeviceHex: String?,
    ): List<NodePhotoComment> {
        val blob = blobIdHex.trim().lowercase()
        if (blob.isEmpty()) return existing
        val merged = existing.toMutableList()
        for (item in fetched) {
            if (item.contentType != ContentTypes.PHOTO_COMMENT) continue
            val envelope = item.envelope
            if (!verifyPhotoCommentEnvelope(envelope)) continue
            val payload = try { decodePhotoCommentPayload(envelope.payloadCiphertext) } catch (e: Exception) { continue }
            if (!payload.photo.equals(blob, ignoreCase = true)) continue
            val senderDevice = Hex.encode(envelope.header.senderPubkey)
            val member: String = when {
                myDeviceHex != null && senderDevice.equals(myDeviceHex, ignoreCase = true) ->
                    myMemberHex?.lowercase() ?: continue
                else -> FamilyAdmin.memberHexForDevice(senderDevice, householdMembers) ?: continue
            }
            val comment = NodePhotoComment(
                commentId = payload.commentId,
                memberPubkey = member,
                text = payload.text,
                createdAt = payload.createdAt,
            )
            val duplicate = merged.any {
                it.createdAt == comment.createdAt && it.text == comment.text &&
                    it.memberPubkey.equals(comment.memberPubkey, ignoreCase = true)
            }
            if (!duplicate) merged.add(comment)
        }
        return merged.sortedBy { it.createdAt }
    }

    /** Feed order: newest first (created_at desc, blob_id desc tie-break), as the box and iOS sort it. */
    fun sortedPosts(posts: List<NodePhotoPost>): List<NodePhotoPost> =
        posts.sortedWith(compareByDescending<NodePhotoPost> { it.createdAt }.thenByDescending { it.blobId.lowercase() })

    // ---- Type 165: wall strip + add-photo announcement ----

    /** The wall entry for a live photo announcement; null for tombstones, non-photos and malformed blob ids. */
    fun wallPhoto(record: BlobAnnouncement): NodeWallPhoto? {
        if (record.deleted || record.kind != "photo" || record.blobId.size != 32) return null
        return NodeWallPhoto(
            blobId = Hex.encode(record.blobId),
            createdAt = record.createdAt,
            memberPubkey = Hex.encode(record.senderMemberPubkey),
            kind = record.kind,
            filename = record.filename,
            size = record.size,
        )
    }

    /** Wall strip from announcements: newest version per blob_id wins (updated_at), live photos only, newest first. */
    fun wallPhotos(records: List<BlobAnnouncement>): List<NodeWallPhoto> {
        val newestByBlobId = mutableMapOf<String, BlobAnnouncement>()
        for (record in records) {
            if (record.blobId.size != 32) continue
            val key = Hex.encode(record.blobId)
            val existing = newestByBlobId[key]
            if (existing != null && existing.updatedAt >= record.updatedAt) continue
            newestByBlobId[key] = record
        }
        return newestByBlobId.values.mapNotNull { wallPhoto(it) }
            .sortedByDescending { it.createdAt }
    }

    /**
     * Signed type-165 envelope announcing [data] as a blob: blob_id
     * is SHA-256 of the exact bytes that will be PUT, size is their
     * exact count, and a fresh 32-byte blob key is wrapped to the
     * sender's own device (the box requires a live non-library
     * announcement to carry wraps or a session reference). The
     * record is signed by the DEVICE key over TWBLOB; header
     * timestamp = the record's updated_at. Submit this FIRST,
     * then PUT /blobs/<id> — the box refuses unannounced blobs.
     */
    fun buildBlobAnnouncementEnvelope(actor: Identity, data: ByteArray, kind: String = "photo", filename: String = "", now: Long): Envelope {
        val blobId = Crypto.sha256(data)
        val blobKey = Crypto.randomBytes(32)
        val (ephemeralPubkey, wrap) = PayloadCrypto.wrapKeyForRecipient(blobKey, actor.devicePubkey)
        val unsigned = BlobAnnouncement(
            blobId = blobId,
            size = data.size.toLong(),
            kind = kind,
            filename = filename,
            senderMemberPubkey = actor.memberPubkey,
            senderDevicePubkey = actor.devicePubkey,
            createdAt = now,
            updatedAt = now,
            keyWraps = listOf(
                BlobKeyWrap(
                    recipientMemberPubkey = actor.memberPubkey,
                    recipientDevicePubkey = actor.devicePubkey,
                    ephemeralPubkey = ephemeralPubkey,
                    keyNonce = wrap.keyNonce,
                    wrappedKey = wrap.wrappedKey,
                )
            ),
            actorMemberPubkey = actor.memberPubkey,
            actorDevicePubkey = actor.devicePubkey,
        )
        val sig = Crypto.ed25519Sign(Digests.blobDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.BLOB_ANNOUNCEMENT, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** The blob announcement record inside a type-165 envelope. */
    fun blobAnnouncementInEnvelope(envelope: Envelope): BlobAnnouncement =
        BlobAnnouncement.parse(envelope.payloadCiphertext)
}

/**
 * Last-seen photo-wall marker semantics, mirroring iOS
 * PhotoWallSeenStore: per-family marker "<created_at>:<blob_id>"
 * of the newest post when the wall was last opened; unseen =
 * posts by OTHER members strictly newer than the marker
 * (created_at, then blob_id). Persistence lives in the app.
 */
object PhotoWallSeen {
    fun parseMarker(marker: String?): Pair<Long, String>? {
        if (marker == null) return null
        val colon = marker.indexOf(':')
        if (colon < 0) return null
        val createdAt = marker.substring(0, colon).toLongOrNull() ?: return null
        return createdAt to marker.substring(colon + 1).lowercase()
    }

    fun markerString(post: NodePhotoPost): String = "${post.createdAt}:${post.blobId.lowercase()}"

    fun unseenCount(posts: List<NodePhotoPost>, myMemberHex: String?, marker: String?): Int {
        val parsed = parseMarker(marker)
        val mine = myMemberHex?.lowercase()
        return posts.count { post ->
            if (mine != null && post.posterMemberPubkey.lowercase() == mine) return@count false
            if (parsed == null) return@count true
            if (post.createdAt != parsed.first) return@count post.createdAt > parsed.first
            post.blobId.lowercase() > parsed.second
        }
    }
}
