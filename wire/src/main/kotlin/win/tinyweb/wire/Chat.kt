package win.tinyweb.wire

/**
 * Chat construction on top of the wire primitives.
 *
 * 1:1 uses the legacy per-recipient wrap format (message.proto, no
 * session id): plaintext is the raw UTF-8 text, wrapped to the
 * recipient and to the sender so both sides can read history.
 * Group threads use sender sessions (B4): a signed GroupKeyShare
 * envelope per recipient device, then ratcheted Message records.
 */
object Chat {

    /** [readers] each get a copy of the message's key, beside the two in the chat and not among them. */
    private fun buildDirect(
        sender: Identity, recipientMember: ByteArray, plaintext: ByteArray, nowSeconds: Long, readers: ChatReaders,
    ): TinyMessage {
        val recipients = mutableListOf<ByteArray>()
        recipients.add(recipientMember)
        if (!recipientMember.contentEquals(sender.memberPubkey)) recipients.add(sender.memberPubkey)
        val header = MessageHeader(
            version = 1,
            timestamp = nowSeconds,
            senderPubkey = sender.memberPubkey,
            recipientsPubkey = recipients,
            groupId = ByteArray(0),
        )
        val enc = PayloadCrypto.encryptPayload(plaintext, recipients + readers.keys)
        val wraps = enc.keywraps.map { MessageRecipientKeyWrap(it.recipientPubkey, it.keyNonce, it.wrappedKey) }
        val digest = Digests.messageDigest(header, enc.ciphertext)
        val signature = Crypto.ed25519Sign(digest, sender.memberSecret)
        return TinyMessage(
            header = header,
            payloadNonce = enc.payloadNonce,
            ephemeralPubkey = enc.ephemeralPubkey,
            payloadCiphertext = enc.ciphertext,
            keywraps = wraps.take(recipients.size),
            signature = signature,
            oversight = wraps.drop(recipients.size),
        )
    }

    /** Build a signed legacy 1:1 Message from [sender] to [recipientMember]. */
    fun buildDirectMessage(
        sender: Identity, recipientMember: ByteArray, text: String, nowSeconds: Long, readers: ChatReaders = ChatReaders(),
    ): TinyMessage =
        buildDirect(sender, recipientMember, text.toByteArray(Charsets.UTF_8), nowSeconds, readers)

    /**
     * A direct message carrying chat media: the sealed payload is a
     * DirectMessage protobuf (caption text + media_ref = the 32-byte
     * blob id), mirroring the bench createDirectMessageWithPayload
     * path. The blob must already be announced + PUT before this is
     * submitted.
     */
    fun buildDirectMessageWithMedia(
        sender: Identity, recipientMember: ByteArray, caption: String, mediaRef: ByteArray, nowSeconds: Long,
        readers: ChatReaders = ChatReaders(),
    ): TinyMessage =
        buildDirect(sender, recipientMember, DirectMessage(caption, mediaRef, 0L).serialize(), nowSeconds, readers)

    /**
     * True when the member the message names as its sender signed it. The box
     * checks this when a message is sent, but only this check keeps the box
     * itself from putting words in someone's mouth: anyone can encrypt to a
     * member, so decrypting proves nothing about who wrote it.
     */
    fun isSignedBySender(message: TinyMessage): Boolean = try {
        Crypto.ed25519Verify(message.signature, Digests.messageDigest(message.header, message.payloadCiphertext), message.header.senderPubkey)
    } catch (e: Exception) {
        false
    }

    /** Decrypt a 1:1 message's raw plaintext bytes, or null when undecryptable or not signed by its sender. */
    fun decryptDirectPlaintext(message: TinyMessage, me: Identity): ByteArray? {
        if (message.sessionId.isNotEmpty() || !isSignedBySender(message)) return null
        return try {
            PayloadCrypto.decryptPayload(
                message.payloadNonce, message.ephemeralPubkey, message.payloadCiphertext,
                message.keywraps.map { RecipientKeyWrap(it.recipientPubkey, it.keyNonce, it.wrappedKey) },
                me.memberPubkey, me.memberSecret,
            )
        } catch (e: Exception) {
            null
        }
    }

    data class DecodedDirect(val text: String?, val mediaRef: ByteArray?, val replyTo: String?, val isMedia: Boolean)

    /**
     * Decode one direct message for display: media payloads keep
     * their caption + blob id; legacy payloads go through PayloadV2.
     * Undecryptable messages give all-null fields (never an error string).
     */
    fun decodeDirect(message: TinyMessage, me: Identity): DecodedDirect {
        val plaintext = decryptDirectPlaintext(message, me) ?: return DecodedDirect(null, null, null, false)
        val decoded = ChatMedia.decodeChatPayload(plaintext)
        if (decoded.isMedia) return DecodedDirect(decoded.text, decoded.mediaRef, null, true)
        val parsed = PayloadV2.parse(decoded.text)
        return DecodedDirect(parsed.text, null, parsed.replyTo, false)
    }

    /** Decrypt a legacy message as [me]; null when undecryptable or not signed by its sender. */
    fun decryptDirectMessage(message: TinyMessage, me: Identity): String? =
        decryptDirectPlaintext(message, me)?.let { String(it, Charsets.UTF_8) }

    /** Build one signed GroupKeyShare envelope handing [rootKey] to one recipient device. */
    fun buildShareEnvelope(
        sender: Identity,
        recipientMember: ByteArray,
        recipientDevice: ByteArray,
        groupId: ByteArray,
        sessionId: ByteArray,
        rootKey: ByteArray,
        createdAt: Long,
    ): Envelope {
        val (ephPub, wrap) = PayloadCrypto.wrapKeyForRecipient(rootKey, recipientDevice)
        val wrappedHash = Crypto.sha256(wrap.wrappedKey)
        val shareDigest = Digests.groupShareDigest(
            groupId, sessionId, sender.memberPubkey, sender.devicePubkey,
            recipientMember, recipientDevice, createdAt, wrappedHash,
        )
        val shareSignature = Crypto.ed25519Sign(shareDigest, sender.deviceSecret)
        val share = GroupKeyShare(
            groupId, sessionId, sender.memberPubkey, sender.devicePubkey,
            recipientMember, recipientDevice, createdAt, wrappedHash, shareSignature,
        )
        val shareBytes = share.serialize()
        val header = EnvelopeHeader(
            version = 1,
            contentType = ContentTypes.GROUP_KEY_SHARE,
            schemaVersion = 1,
            timestamp = createdAt,
            senderPubkey = sender.devicePubkey,
            recipientsPubkey = listOf(recipientDevice),
            groupId = groupId,
        )
        val envDigest = Digests.envelopeDigest(header, shareBytes)
        val envSignature = Crypto.ed25519Sign(envDigest, sender.deviceSecret)
        return Envelope(header, ByteArray(24), ephPub, shareBytes, listOf(wrap), envSignature)
    }

    /** Webui shortHex: first and last 12 hex chars when longer than 24. */
    private fun shortHex(hex: String): String =
        if (hex.length > 24) "${hex.take(12)}…${hex.takeLast(12)}" else hex

    /**
     * Fetches the node's B4 share distribution for starting a new own session.
     * Propagates fetch failures; refuses an empty audience (mirror iOS
     * `ensureSession` — no silent empty recipient set).
     */
    fun fetchGroupShareRecipientsForNewSession(
        client: NodeClient,
        identity: Identity,
        groupIdHex: String,
    ): ShareRecipientSet {
        val recipients = client.groupShareRecipients(identity, groupIdHex)
        recipients.requireNonEmptyCryptoAudience()
        return recipients
    }

    /**
     * Hand [rootKey] to every share target in [recipients], through the
     * same [buildShareEnvelope] path for device and box-reader shares
     * (webui startGroupSession): devices first, then one share per box
     * reader addressed to that pubkey as both member and device.
     * Each failed share becomes a warning; it throws only when every
     * attempted share failed. [submit] delivers one built envelope.
     * Returns the warnings (empty when every share landed).
     */
    fun distributeSessionShares(
        sender: Identity,
        recipients: ShareRecipientSet,
        groupId: ByteArray,
        sessionId: ByteArray,
        rootKey: ByteArray,
        createdAt: Long,
        submit: (Envelope) -> Unit,
    ): List<String> {
        val warnings = mutableListOf<String>()
        for ((memberHex, deviceHex) in recipients.devices) {
            try {
                submit(buildShareEnvelope(sender, Hex.decode(memberHex), Hex.decode(deviceHex), groupId, sessionId, rootKey, createdAt))
            } catch (e: Exception) {
                warnings.add("share to device ${shortHex(deviceHex)} failed: ${e.message ?: e.toString()}")
            }
        }
        for (readerPubkey in recipients.boxReaderPubkeys) {
            try {
                val reader = Hex.decode(readerPubkey)
                submit(buildShareEnvelope(sender, reader, reader, groupId, sessionId, rootKey, createdAt))
            } catch (e: Exception) {
                warnings.add("share to box reader ${shortHex(readerPubkey)} failed: ${e.message ?: e.toString()}")
            }
        }
        val attemptedShares = recipients.devices.size + recipients.boxReaderPubkeys.size
        if (attemptedShares > 0 && warnings.size == attemptedShares) {
            throw IllegalStateException("Could not hand out the group key to any device: ${warnings.joinToString("; ")}")
        }
        return warnings
    }

    /** Verify and unwrap a share envelope addressed to [me]; returns (sessionId, rootKey). */
    fun openShareEnvelope(envelope: Envelope, me: Identity): Pair<ByteArray, ByteArray>? {
        return try {
            if (envelope.header.contentType != ContentTypes.GROUP_KEY_SHARE) return null
            val share = GroupKeyShare.parse(envelope.payloadCiphertext)
            if (envelope.keywraps.size != 1) return null
            val wrap = envelope.keywraps[0]
            if (!Crypto.sha256(wrap.wrappedKey).contentEquals(share.wrappedKeyHash)) return null
            val envDigest = Digests.envelopeDigest(envelope.header, envelope.payloadCiphertext)
            if (!Crypto.ed25519Verify(envelope.signature, envDigest, share.senderDevicePubkey)) return null
            val shareDigest = Digests.groupShareDigest(
                share.groupId, share.sessionId, share.senderMemberPubkey, share.senderDevicePubkey,
                share.recipientMemberPubkey, share.recipientDevicePubkey, share.createdAt, share.wrappedKeyHash,
            )
            if (!Crypto.ed25519Verify(share.signature, shareDigest, share.senderDevicePubkey)) return null
            val rootKey = PayloadCrypto.unwrapKey(envelope.ephemeralPubkey, wrap, me.deviceSecret)
            share.sessionId to rootKey
        } catch (e: Exception) {
            null
        }
    }

    /** Build a signed session (group) Message under [session]. */
    fun buildSessionMessage(
        sender: Identity,
        session: SenderSession,
        recipientsMember: List<ByteArray>,
        text: String,
        nowSeconds: Long,
        mediaRef: ByteArray = ByteArray(0),
        replyToTimestamp: Long = 0L,
    ): TinyMessage {
        val payload = GroupMessagePayload(text, session.groupId, mediaRef, replyToTimestamp).serialize()
        val (index, ciphertext, payloadNonce) = session.sealNextWithNonce(payload)
        val header = MessageHeader(
            version = 1,
            timestamp = nowSeconds,
            senderPubkey = sender.memberPubkey,
            recipientsPubkey = recipientsMember,
            groupId = session.groupId,
        )
        val digest = Digests.messageDigest(header, ciphertext)
        // Session messages are signed with the member key, like the node does.
        val signature = Crypto.ed25519Sign(digest, sender.memberSecret)
        return TinyMessage(
            header = header,
            payloadNonce = payloadNonce,
            ephemeralPubkey = sender.devicePubkey,
            payloadCiphertext = ciphertext,
            keywraps = emptyList(),
            signature = signature,
            sessionId = session.sessionId,
            messageIndex = index,
        )
    }
}
