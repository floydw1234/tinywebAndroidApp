package win.tinyweb.wire

/**
 * Chat media in direct threads, mirroring the bench record shape in
 * `chatMedia.js` and iOS ChatMedia.swift exactly: prepare -> encrypt
 * -> announce (165) -> PUT bytes -> Message whose sealed payload is a
 * DirectMessage protobuf carrying media_ref = blob_id. Blob bytes are
 * nonce(24) || secretbox ciphertext under a fresh per-blob key;
 * blob_id = SHA256(blobBytes). No new content type, route, or record
 * is invented. Group-thread media is out of scope (direct-only).
 */

/** DirectMessage plaintext (content.proto fields 1-3): the sealed payload of a direct message that carries media. Text stays the caption (possibly empty). */
data class DirectMessage(
    val text: String = "",
    val mediaRef: ByteArray = ByteArray(0),
    val replyToTimestamp: Long = 0L,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.stringField(1, text),
        ProtoWriter.bytesField(2, mediaRef),
        ProtoWriter.varintField(3, replyToTimestamp),
    )

    companion object {
        fun parse(bytes: ByteArray): DirectMessage {
            var text = ""; var media = ByteArray(0); var replyTs = 0L
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> text = String(r.readBytes(), Charsets.UTF_8)
                    2 -> media = r.readBytes()
                    3 -> replyTs = r.readVarintValue()
                    else -> r.skip(wt)
                }
            }
            return DirectMessage(text, media, replyTs)
        }
    }
}

/** The design's four render states, from observable facts only (bench resolveMediaState). */
enum class ChatMediaState { READY, PENDING, REMOVED, DECRYPT_FAILED }

/** A visible chat-media refusal or failure; [plainMessage] is safe to show. Nothing is dropped silently. */
sealed class ChatMediaError(message: String) : Exception(message) {
    val plainMessage: String get() = message!!

    class UnsupportedType(val mimeType: String) :
        ChatMediaError("Unsupported media type \"${if (mimeType.isEmpty()) "unknown" else mimeType}\". Chat media allows JPEG/PNG/WebP photos and MP4/WebM videos.")

    class TooLarge(val kind: String, val size: Int, val cap: Int) :
        ChatMediaError("This $kind is too large for chat (over the $cap-byte cap). Pick a smaller file.")

    class PreparedTooLarge(val kind: String, val size: Int, val cap: Int) :
        ChatMediaError("Prepared $kind is over the $cap-byte chat cap. It was not sent.")

    class UndecodablePhoto : ChatMediaError("Could not decode that photo. It was not sent.")
    class VideoTooLong(val seconds: Int, val limit: Int) :
        ChatMediaError("That video is ${seconds}s, over the ${limit}s chat limit. It was not sent.")

    /** The box refused it because of who reads the chat now. */
    class MoreReaders : ChatMediaError(ChatReaders.CHANGED)
    class FewerReaders : ChatMediaError("Not sent. Fewer people can read this chat now. Press Send again.")

    class NoKeyWrap : ChatMediaError("No blob key wrap names this device.")
    class BlobTooShort : ChatMediaError("Media bytes are too short to decrypt.")
    class DecryptFailed : ChatMediaError("Media could not be decrypted with the available key.")
}

data class EncryptedBlob(val blobBytes: ByteArray, val blobId: ByteArray, val blobKey: ByteArray)

/** Decoded chat payload: media payloads are DirectMessage protobuf; legacy payloads are raw text for PayloadV2 to interpret. */
data class DecodedChatPayload(val text: String, val mediaRef: ByteArray?, val isMedia: Boolean)

object ChatMedia {
    const val MAX_CHAT_PHOTO_BYTES: Int = 10 * 1024 * 1024
    const val MAX_CHAT_VIDEO_BYTES: Int = 50 * 1024 * 1024
    const val MAX_VIDEO_SECONDS: Int = 60
    const val BLOB_NONCE_BYTES: Int = 24
    const val SECRETBOX_MAC_BYTES: Int = 16

    val PHOTO_MIME_TYPES: List<String> = listOf("image/jpeg", "image/png", "image/webp")
    val VIDEO_MIME_TYPES: List<String> = listOf("video/mp4", "video/webm")

    fun capForKind(kind: String): Int? = when (kind) {
        "photo" -> MAX_CHAT_PHOTO_BYTES
        "video" -> MAX_CHAT_VIDEO_BYTES
        else -> null
    }

    /** Classify + cap-check a picked file (bench validateChatMediaFile). Throws a visible reason. Returns "photo" or "video". */
    fun validate(mimeType: String, size: Int): String {
        val kind = when {
            mimeType in PHOTO_MIME_TYPES -> "photo"
            mimeType in VIDEO_MIME_TYPES -> "video"
            else -> throw ChatMediaError.UnsupportedType(mimeType)
        }
        val cap = capForKind(kind)!!
        if (size > cap) throw ChatMediaError.TooLarge(kind, size, cap)
        return kind
    }

    fun assertCiphertextWithinCap(kind: String, ciphertextBytes: Int) {
        val cap = capForKind(kind) ?: return
        if (ciphertextBytes > cap) throw ChatMediaError.PreparedTooLarge(kind, ciphertextBytes, cap)
    }

    /** Encrypt prepared bytes under a fresh per-blob key (bench encryptBlob): blobBytes = nonce(24) || secretbox ct. */
    fun encryptBlob(plaintext: ByteArray): EncryptedBlob {
        val blobKey = Crypto.randomBytes(32)
        val nonce = Crypto.randomBytes(BLOB_NONCE_BYTES)
        val ciphertext = Crypto.secretboxEasy(plaintext, nonce, blobKey)
        val blobBytes = nonce + ciphertext
        return EncryptedBlob(blobBytes, Crypto.sha256(blobBytes), blobKey)
    }

    fun decryptBlob(blobBytes: ByteArray, blobKey: ByteArray): ByteArray {
        if (blobBytes.size <= BLOB_NONCE_BYTES) throw ChatMediaError.BlobTooShort()
        val nonce = blobBytes.copyOfRange(0, BLOB_NONCE_BYTES)
        val ciphertext = blobBytes.copyOfRange(BLOB_NONCE_BYTES, blobBytes.size)
        return try {
            Crypto.secretboxOpenEasy(ciphertext, nonce, blobKey)
        } catch (e: Exception) {
            throw ChatMediaError.DecryptFailed()
        }
    }

    /**
     * One BlobKeyWrap per recipient member (bench wrapBlobKey):
     * recipient_member == recipient_device == the member pubkey.
     * The wrap is opened with the member keypair, the same key that
     * opens direct-message payloads.
     */
    fun wrapBlobKey(blobKey: ByteArray, recipientMemberPubkeys: List<ByteArray>): List<BlobKeyWrap> =
        recipientMemberPubkeys.map { recipient ->
            val (ephemeralPubkey, wrap) = PayloadCrypto.wrapKeyForRecipient(blobKey, recipient)
            BlobKeyWrap(
                recipientMemberPubkey = recipient,
                recipientDevicePubkey = recipient,
                ephemeralPubkey = ephemeralPubkey,
                keyNonce = wrap.keyNonce,
                wrappedKey = wrap.wrappedKey,
            )
        }

    fun unwrapBlobKey(wraps: List<BlobKeyWrap>, ownMemberPubkey: ByteArray, ownMemberSecret: ByteArray): ByteArray {
        val wrap = wraps.firstOrNull { it.recipientDevicePubkey.contentEquals(ownMemberPubkey) }
            ?: throw ChatMediaError.NoKeyWrap()
        return try {
            val key = PayloadCrypto.unwrapKey(
                wrap.ephemeralPubkey,
                RecipientKeyWrap(wrap.recipientMemberPubkey, wrap.keyNonce, wrap.wrappedKey),
                ownMemberSecret,
            )
            if (key.size != 32) throw ChatMediaError.DecryptFailed()
            key
        } catch (e: ChatMediaError) {
            throw e
        } catch (e: Exception) {
            throw ChatMediaError.DecryptFailed()
        }
    }

    /**
     * Signed type-165 envelope announcing an already encrypted chat
     * blob. Empty group/session, library false; sender/actor name the
     * member, the device key signs (TWBLOB record + TWENVELOPE
     * envelope), because the box requires the actor device to be
     * enrolled for the actor member.
     */
    fun buildAnnouncementEnvelope(
        blobId: ByteArray, size: Int, kind: String, filename: String,
        keyWraps: List<BlobKeyWrap>, identity: Identity, now: Long,
    ): Envelope {
        val unsigned = BlobAnnouncement(
            blobId = blobId,
            size = size.toLong(),
            kind = kind,
            filename = filename,
            senderMemberPubkey = identity.memberPubkey,
            senderDevicePubkey = identity.devicePubkey,
            createdAt = now,
            updatedAt = now,
            keyWraps = keyWraps,
            actorMemberPubkey = identity.memberPubkey,
            actorDevicePubkey = identity.devicePubkey,
        )
        val signature = Crypto.ed25519Sign(Digests.blobDigest(unsigned), identity.deviceSecret)
        val record = unsigned.copy(signature = signature)
        val payload = record.serialize()
        val header = EnvelopeHeader(
            version = 1,
            contentType = ContentTypes.BLOB_ANNOUNCEMENT,
            schemaVersion = 1,
            timestamp = now,
            senderPubkey = identity.devicePubkey,
            recipientsPubkey = emptyList(),
            groupId = ByteArray(0),
        )
        val envSignature = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), identity.deviceSecret)
        return Envelope(header, ByteArray(24), identity.devicePubkey, payload, emptyList(), envSignature)
    }

    /** The blob announcement record inside a type-165 envelope. */
    fun announcementInEnvelope(envelope: Envelope): BlobAnnouncement =
        BlobAnnouncement.parse(envelope.payloadCiphertext)

    /**
     * Decodes a decrypted chat payload (bench decodeChatPayload). A
     * DirectMessage protobuf reading is accepted when the wire shape
     * matches our canonical encoding or protobufjs-style explicit
     * zero defaults (e.g. reply_to_timestamp=0); anything else is
     * legacy payload text for PayloadV2 to interpret.
     */
    fun decodeChatPayload(plaintext: ByteArray): DecodedChatPayload {
        val decoded = parseDirectMessageWire(plaintext) ?: return legacyChatPayload(plaintext)
        if (!directMessageWireMatchesInput(plaintext, decoded)) return legacyChatPayload(plaintext)
        val mediaRef = if (decoded.mediaRef.isEmpty()) null else decoded.mediaRef
        return DecodedChatPayload(decoded.text, mediaRef, mediaRef != null)
    }

    private fun legacyChatPayload(plaintext: ByteArray): DecodedChatPayload =
        DecodedChatPayload(String(plaintext, Charsets.UTF_8), null, false)

    /** Parse a DirectMessage only when [bytes] are fully consumed (no trailing garbage). */
    private fun parseDirectMessageWire(bytes: ByteArray): DirectMessage? {
        try {
            var text = ""
            var media = ByteArray(0)
            var replyTs = 0L
            val r = ProtoReader(bytes)
            while (true) {
                val tag = r.nextTag() ?: break
                when (tag.first) {
                    1 -> {
                        if (tag.second != 2) return null
                        text = String(r.readBytes(), Charsets.UTF_8)
                    }
                    2 -> {
                        if (tag.second != 2) return null
                        media = r.readBytes()
                    }
                    3 -> {
                        if (tag.second != 0) return null
                        replyTs = r.readVarintValue()
                    }
                    else -> r.skip(tag.second)
                }
            }
            if (r.hasRemaining) return null
            return DirectMessage(text, media, replyTs)
        } catch (_: Exception) {
            return null
        }
    }

    /**
     * Canonical Kotlin encoding omits zero default varints; bench protobufjs
     * may include them (crossproof defect: trailing `1800` for field 3 = 0).
     */
    private fun directMessageWireMatchesInput(plaintext: ByteArray, decoded: DirectMessage): Boolean {
        val canonical = DirectMessage(decoded.text, decoded.mediaRef, decoded.replyToTimestamp).serialize()
        if (canonical.contentEquals(plaintext)) return true
        if (decoded.replyToTimestamp != 0L) return false
        val explicitZeroReply = ProtoWriter.concat(
            ProtoWriter.stringField(1, decoded.text),
            ProtoWriter.bytesField(2, decoded.mediaRef),
            proto3ExplicitZeroVarintField(3),
        )
        return explicitZeroReply.contentEquals(plaintext)
    }

    private fun proto3ExplicitZeroVarintField(field: Int): ByteArray =
        ProtoWriter.concat(ProtoWriter.tag(field, 0), ProtoWriter.varint(0L))

    /** The four render states from observable facts only (bench resolveMediaState). */
    fun resolveMediaState(announcement: BlobAnnouncement?, fetchStatus: Int?, decryptFailed: Boolean): ChatMediaState {
        if (announcement != null && announcement.deleted) return ChatMediaState.REMOVED
        if (decryptFailed) return ChatMediaState.DECRYPT_FAILED
        if (fetchStatus == 404) return ChatMediaState.PENDING
        if (fetchStatus == 200) return ChatMediaState.READY
        return ChatMediaState.PENDING
    }

    fun stateLabel(state: ChatMediaState): String = when (state) {
        ChatMediaState.READY -> ""
        ChatMediaState.PENDING -> "Media not yet available on this box — tap Retry."
        ChatMediaState.REMOVED -> "Media removed"
        ChatMediaState.DECRYPT_FAILED -> "Media could not be decrypted."
    }
}
