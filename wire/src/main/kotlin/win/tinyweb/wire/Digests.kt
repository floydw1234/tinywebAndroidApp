package win.tinyweb.wire

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Domain-separated signing digests, byte-identical to the Rust node. */
object Digests {

    private fun u32le(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun u64le(v: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

    fun u64leBytes(v: Long): ByteArray = u64le(v)
    fun u32leBytes(v: Int): ByteArray = u32le(v)

    /** SHA256("TWREQUEST\0" || method || path || query || timestamp || pubkey32 || nonce16? || SHA256(body)) — query only when non-empty; nonce (16 raw bytes) only when non-null, inserted after pubkey before body hash; null keeps the legacy digest. */
    fun requestDigest(
        method: String, path: String, query: String, timestamp: String, pubkey: ByteArray,
        body: ByteArray = ByteArray(0),
        nonce: ByteArray? = null,
    ): ByteArray {
        require(pubkey.size == 32)
        if (nonce != null) require(nonce.size == 16)
        val parts = mutableListOf<ByteArray>()
        parts.add("TWREQUEST\u0000".toByteArray(Charsets.UTF_8))
        parts.add(method.toByteArray(Charsets.UTF_8))
        parts.add(path.toByteArray(Charsets.UTF_8))
        if (query.isNotEmpty()) parts.add(query.toByteArray(Charsets.UTF_8))
        parts.add(timestamp.toByteArray(Charsets.UTF_8))
        parts.add(pubkey)
        if (nonce != null) parts.add(nonce)
        parts.add(Crypto.sha256(body))
        return Crypto.sha256(*parts.toTypedArray())
    }

    /**
     * SHA256("TWPHONE\0" || request digest || device pubkey || SHA256(dataset)):
     * what the phone's own key signs, beside the person's, on every request.
     * [dataset] is empty for the family's own and `/d/<name>` for a
     * neighborhood ([NodeClient.datasetPath]).
     */
    fun phoneDigest(requestDigest: ByteArray, devicePubkey: ByteArray, dataset: String): ByteArray {
        require(requestDigest.size == 32)
        require(devicePubkey.size == 32)
        return Crypto.sha256(
            "TWPHONE\u0000".toByteArray(Charsets.UTF_8),
            requestDigest,
            devicePubkey,
            Crypto.sha256(dataset.toByteArray(Charsets.UTF_8)),
        )
    }

    /** SHA256("TWENVELOPE\0" || version u32 || contentType u32 || schema u32 || ts u64 || sender || count u32 || recips || groupLen u32 || group || SHA256(ct)) */
    fun envelopeDigest(header: EnvelopeHeader, ciphertext: ByteArray): ByteArray {
        require(header.senderPubkey.size == 32)
        val parts = mutableListOf<ByteArray>()
        parts.add("TWENVELOPE\u0000".toByteArray(Charsets.UTF_8))
        parts.add(u32le(header.version))
        parts.add(u32le(header.contentType))
        parts.add(u32le(header.schemaVersion))
        parts.add(u64le(header.timestamp))
        parts.add(header.senderPubkey)
        parts.add(u32le(header.recipientsPubkey.size))
        for (r in header.recipientsPubkey) {
            require(r.size == 32)
            parts.add(r)
        }
        parts.add(u32le(header.groupId.size))
        parts.add(header.groupId)
        parts.add(Crypto.sha256(ciphertext))
        return Crypto.sha256(*parts.toTypedArray())
    }

    /** SHA256("TWMESSAGE\0" || version u32 || ts u64 || sender || count u32 || recips || groupLen u32 || group || SHA256(ct)) */
    fun messageDigest(header: MessageHeader, ciphertext: ByteArray): ByteArray {
        require(header.senderPubkey.size == 32)
        val parts = mutableListOf<ByteArray>()
        parts.add("TWMESSAGE\u0000".toByteArray(Charsets.UTF_8))
        parts.add(u32le(header.version))
        parts.add(u64le(header.timestamp))
        parts.add(header.senderPubkey)
        parts.add(u32le(header.recipientsPubkey.size))
        for (r in header.recipientsPubkey) {
            require(r.size == 32)
            parts.add(r)
        }
        parts.add(u32le(header.groupId.size))
        parts.add(header.groupId)
        parts.add(Crypto.sha256(ciphertext))
        return Crypto.sha256(*parts.toTypedArray())
    }

    /** SHA256("TWDEVCERT\0" || member || device || issued u64le || expires u64le || SHA256(label)) */
    fun deviceCertDigest(memberPubkey: ByteArray, devicePubkey: ByteArray, label: String, issuedAt: Long, expiresAt: Long): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32)
        return Crypto.sha256(
            "TWDEVCERT\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            devicePubkey,
            u64le(issuedAt),
            u64le(expiresAt),
            Crypto.sha256(label.toByteArray(Charsets.UTF_8)),
        )
    }

    /** SHA256("TWENROLLAPPROVE\0" || member || device || certHash || timestamp u64le) */
    /** SHA256("TWDEVREVOKE" + NUL || member || device || u64le(timestamp) || SHA256(utf8(reason))). Signed with the founder DEVICE key. Byte-identical to identity.rs `device_revocation_digest`. */
    fun deviceRevocationDigest(memberPubkey: ByteArray, devicePubkey: ByteArray, timestamp: Long, reason: String): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32)
        return Crypto.sha256(
            "TWDEVREVOKE\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            devicePubkey,
            u64le(timestamp),
            Crypto.sha256(reason.toByteArray(Charsets.UTF_8)),
        )
    }

    fun enrollApproveDigest(memberPubkey: ByteArray, devicePubkey: ByteArray, certHash: ByteArray, timestamp: Long): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32 && certHash.size == 32)
        return Crypto.sha256(
            "TWENROLLAPPROVE\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            devicePubkey,
            certHash,
            u64le(timestamp),
        )
    }

    /** SHA256("TWENROLLAPPROVE2\0" || member || device || certHash || timestamp u64le || roleByte || sponsorOrZero). Box identity.rs v2 / iOS Digests v2. */
    fun enrollApproveDigestV2(
        memberPubkey: ByteArray, devicePubkey: ByteArray, certHash: ByteArray, timestamp: Long,
        roleByte: Byte, sponsorOrZero: ByteArray,
    ): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32 && certHash.size == 32)
        require(sponsorOrZero.size == 32)
        return Crypto.sha256(
            "TWENROLLAPPROVE2\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey, devicePubkey, certHash, u64le(timestamp),
            byteArrayOf(roleByte), sponsorOrZero,
        )
    }

    /** SHA256("TWENROLLAPPROVE3\0" || member || device || certHash || timestamp u64le || roleByte || sponsorOrZero || kindByte). Box identity.rs v3; iOS has no v3. */
    fun enrollApproveDigestV3(
        memberPubkey: ByteArray, devicePubkey: ByteArray, certHash: ByteArray, timestamp: Long,
        roleByte: Byte, sponsorOrZero: ByteArray, kindByte: Byte,
    ): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32 && certHash.size == 32)
        require(sponsorOrZero.size == 32)
        return Crypto.sha256(
            "TWENROLLAPPROVE3\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey, devicePubkey, certHash, u64le(timestamp),
            byteArrayOf(roleByte), sponsorOrZero, byteArrayOf(kindByte),
        )
    }

    /** SHA256("TWBACKUPREG\0" || member_pk || backup_pk || u64le(timestamp)). Signed with the MEMBER key. */
    fun backupRegistrationDigest(memberPubkey: ByteArray, backupPubkey: ByteArray, timestamp: Long): ByteArray {
        require(memberPubkey.size == 32 && backupPubkey.size == 32)
        return Crypto.sha256(
            "TWBACKUPREG\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            backupPubkey,
            u64le(timestamp),
        )
    }

    /** SHA256("TWBACKUPBLESS\0" || member_pk || device_pk || SHA256(utf8(device_label)) || u64le(timestamp)). Signed with the BACKUP key. */
    fun backupBlessingDigest(memberPubkey: ByteArray, devicePubkey: ByteArray, deviceLabel: String, timestamp: Long): ByteArray {
        require(memberPubkey.size == 32 && devicePubkey.size == 32)
        return Crypto.sha256(
            "TWBACKUPBLESS\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            devicePubkey,
            Crypto.sha256(deviceLabel.toByteArray(Charsets.UTF_8)),
            u64le(timestamp),
        )
    }

    /** SHA256("TWPRESENCE\0" || nonce || enrollmentId(=codeHash) || parentDevicePubkey) */
    fun presenceDigest(nonce: ByteArray, enrollmentId: ByteArray, parentDevicePubkey: ByteArray): ByteArray {
        require(nonce.size == 32 && enrollmentId.size == 32 && parentDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWPRESENCE\u0000".toByteArray(Charsets.UTF_8),
            nonce,
            enrollmentId,
            parentDevicePubkey,
        )
    }

    /** Pairing code hash: SHA256 of normalized (trimmed, lowercased) code ASCII. */
    fun pairingCodeHash(code: String): ByteArray =
        Crypto.sha256(code.trim().lowercase().toByteArray(Charsets.US_ASCII))

    /** SHA256("TWGROUPSHARE\0" || group || session || senderMember || senderDevice || recipientMember || recipientDevice || createdAt u64le || wrappedKeyHash) */
    fun groupShareDigest(
        groupId: ByteArray, sessionId: ByteArray,
        senderMember: ByteArray, senderDevice: ByteArray,
        recipientMember: ByteArray, recipientDevice: ByteArray,
        createdAt: Long, wrappedKeyHash: ByteArray,
    ): ByteArray {
        return Crypto.sha256(
            "TWGROUPSHARE\u0000".toByteArray(Charsets.UTF_8),
            groupId, sessionId, senderMember, senderDevice,
            recipientMember, recipientDevice, u64le(createdAt), wrappedKeyHash,
        )
    }

    // ---- Sender-session ratchet (sessions.rs) ----

    /** message_key(i) = SHA256("TWMESSAGEKEY\0" || chain(i)) */
    fun deriveMessageKey(chainKey: ByteArray): ByteArray =
        Crypto.sha256("TWMESSAGEKEY\u0000".toByteArray(Charsets.UTF_8), chainKey)

    /** chain(i+1) = SHA256("TWCHAINKEY\0" || chain(i)) */
    fun advanceChainKey(chainKey: ByteArray): ByteArray =
        Crypto.sha256("TWCHAINKEY\u0000".toByteArray(Charsets.UTF_8), chainKey)

    /** nonce(i) = SHA256("TWMSGNONCE\0" || message_key(i))[0..24] */
    fun messageNonce(messageKey: ByteArray): ByteArray =
        Crypto.sha256("TWMSGNONCE\u0000".toByteArray(Charsets.UTF_8), messageKey).copyOfRange(0, 24)

    /** aad = "TWGROUPMSG\0" || group || session || index u64le || senderMember */
    fun messageAad(groupId: ByteArray, sessionId: ByteArray, index: Long, senderMember: ByteArray): ByteArray {
        val domain = "TWGROUPMSG\u0000".toByteArray(Charsets.UTF_8)
        return domain + groupId + sessionId + u64le(index) + senderMember
    }

    fun sha256(data: ByteArray): ByteArray = Crypto.sha256(data)

    private fun lp(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return u32le(b.size) + b
    }

    /** TWREACT: SHA256("TWREACT\0" || lp(target) || lp(context) || lp(emoji) || removed byte || updated_at u64le || actorMember || actorDevice). */
    fun reactionDigest(r: MessageReaction): ByteArray = Crypto.sha256(
        "TWREACT\u0000".toByteArray(Charsets.UTF_8),
        lp(r.targetId), lp(r.context), lp(r.emoji),
        byteArrayOf(if (r.removed) 1 else 0),
        u64le(r.updatedAt), r.actorMemberPubkey, r.actorDevicePubkey,
    )

    fun f64leBytes(v: Double): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v).array()

    /** TWLOC: SHA256("TWLOC\0" || lat f64le || lon f64le || acc f64le || updated_at u64le || member || device || sharing_off byte). No length prefixes. */
    fun locationDigest(loc: MemberLocation): ByteArray {
        require(loc.actorMemberPubkey.size == 32 && loc.actorDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWLOC\u0000".toByteArray(Charsets.UTF_8),
            f64leBytes(loc.latitude), f64leBytes(loc.longitude), f64leBytes(loc.accuracy),
            u64le(loc.updatedAt), loc.actorMemberPubkey, loc.actorDevicePubkey,
            byteArrayOf(if (loc.sharingOff) 1 else 0),
        )
    }

    private fun lpBytes(b: ByteArray): ByteArray = u32le(b.size) + b

    /** TWBLOB: SHA256("TWBLOB\0" || blobId || size u64le || lp(kind) || lp(filename) || senderMember || senderDevice || created u64le || updated u64le || deleted byte || lp(group) || lp(session) || wrapCount u32le || wraps || actorMember || actorDevice || library byte). Signature excluded. */
    fun blobDigest(a: BlobAnnouncement): ByteArray {
        val parts = mutableListOf<ByteArray>()
        parts.add("TWBLOB\u0000".toByteArray(Charsets.UTF_8))
        parts.add(a.blobId)
        parts.add(u64le(a.size))
        parts.add(lp(a.kind)); parts.add(lp(a.filename))
        parts.add(a.senderMemberPubkey); parts.add(a.senderDevicePubkey)
        parts.add(u64le(a.createdAt)); parts.add(u64le(a.updatedAt))
        parts.add(byteArrayOf(if (a.deleted) 1 else 0))
        parts.add(lpBytes(a.groupId)); parts.add(lpBytes(a.sessionId))
        parts.add(u32le(a.keyWraps.size))
        for (w in a.keyWraps) {
            parts.add(w.recipientMemberPubkey); parts.add(w.recipientDevicePubkey)
            parts.add(w.ephemeralPubkey); parts.add(w.keyNonce); parts.add(lpBytes(w.wrappedKey))
        }
        parts.add(a.actorMemberPubkey); parts.add(a.actorDevicePubkey)
        parts.add(byteArrayOf(if (a.library) 1 else 0))
        return Crypto.sha256(*parts.toTypedArray())
    }

    /** TWWATCH: SHA256("TWWATCH\0" || itemId || lp(title) || lp(kind) || lp(showTitle) || season u32le || episode u32le || runtime u64le || media raw || poster raw || lp(format) || addedMember || addedDevice || created u64le || updated u64le || deleted byte || actorMember || actorDevice). Signature excluded. */
    fun watchItemDigest(item: WatchLibraryItem): ByteArray = Crypto.sha256(
        "TWWATCH\u0000".toByteArray(Charsets.UTF_8),
        item.itemId, lp(item.title), lp(item.kind), lp(item.showTitle),
        u32le(item.season), u32le(item.episode), u64le(item.runtimeSeconds),
        item.mediaBlobId, item.posterBlobId, lp(item.format),
        item.addedByMemberPubkey, item.addedByDevicePubkey,
        u64le(item.createdAt), u64le(item.updatedAt),
        byteArrayOf(if (item.deleted) 1 else 0),
        item.actorMemberPubkey, item.actorDevicePubkey,
    )

    /** TWPROG: SHA256("TWPROG\0" || itemId || position u64le || watched byte || updatedAt u64le || actorMember || actorDevice). Signature excluded. */
    fun watchProgressDigest(p: WatchProgress): ByteArray = Crypto.sha256(
        "TWPROG\u0000".toByteArray(Charsets.UTF_8),
        p.itemId, u64le(p.positionSeconds),
        byteArrayOf(if (p.watched) 1 else 0), u64le(p.updatedAt),
        p.actorMemberPubkey, p.actorDevicePubkey,
    )

    /** TWTV: SHA256("TWTV\0" || fields 1-10 || playback_rate f64le effective). Signature excluded. */
    fun tvStateDigest(s: TvState): ByteArray = Crypto.sha256(
        "TWTV\u0000".toByteArray(Charsets.UTF_8),
        s.itemId, lp(s.status), u64le(s.positionSeconds), u64le(s.stampedAt),
        s.remoteMemberPubkey, s.remoteDevicePubkey, s.sessionId, u64le(s.updatedAt),
        s.actorMemberPubkey, s.actorDevicePubkey,
        f64leBytes(TvMath.playbackRateEffective(s.playbackRate)),
    )

    /** TWSEAT: SHA256("TWSEAT\0" || session raw || seated byte || updated u64le || actorMember || actorDevice). Signature excluded. */
    fun couchSeatDigest(s: CouchSeat): ByteArray = Crypto.sha256(
        "TWSEAT\u0000".toByteArray(Charsets.UTF_8),
        s.sessionId, byteArrayOf(if (s.seated) 1 else 0), u64le(s.updatedAt),
        s.actorMemberPubkey, s.actorDevicePubkey,
    )

    /** TWCHAT: SHA256("TWCHAT\0" || session raw || message raw || lp(kind) || lp(text) || created u64le || actorMember || actorDevice). Signature excluded. */
    fun couchChatDigest(c: CouchChat): ByteArray = Crypto.sha256(
        "TWCHAT\u0000".toByteArray(Charsets.UTF_8),
        c.sessionId, c.messageId, lp(c.kind), lp(c.text), u64le(c.createdAt),
        c.actorMemberPubkey, c.actorDevicePubkey,
    )

    /** TWCALL: SHA256("TWCALL\0" || call_id raw || kind lp || from_member raw || from_device raw || to_member raw || to_device raw || media_fingerprint lp || payload lp || created_at u64le). Signature excluded. */
    fun callSignalDigest(s: CallSignal): ByteArray {
        require(s.callId.size == 16)
        require(s.fromMemberPubkey.size == 32 && s.fromDevicePubkey.size == 32)
        require(s.toMemberPubkey.size == 32 && s.toDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWCALL\u0000".toByteArray(Charsets.UTF_8),
            s.callId, lp(s.kind),
            s.fromMemberPubkey, s.fromDevicePubkey,
            s.toMemberPubkey, s.toDevicePubkey,
            lp(s.mediaFingerprint), lp(s.payload),
            u64le(s.createdAt),
        )
    }

    /** TWGCALL: SHA256("TWGCALL\0" || group || call || lp(kind) || actorMember || actorDevice || created u64le || count u32le || duration u64le). Signature excluded. */
    fun groupCallDigest(n: GroupCallNote): ByteArray = Crypto.sha256(
        "TWGCALL\u0000".toByteArray(Charsets.UTF_8),
        n.groupId, n.groupCallId, lp(n.kind),
        n.actorMemberPubkey, n.actorDevicePubkey,
        u64le(n.createdAt), u32le(n.participantCount.toInt()), u64le(n.durationSeconds),
    )

    /** TWMISS: SHA256("TWMISS\u0000" || callId raw || callerMember || callerDevice || calleeMember || created u64le || lpBytes(voiceBlobId) || duration u64le || lp(voiceFormat)). Signature excluded. */
    fun missedNoteDigest(n: MissedCallRecord): ByteArray = Crypto.sha256(
        "TWMISS\u0000".toByteArray(Charsets.UTF_8),
        n.callId, n.callerMemberPubkey, n.callerDevicePubkey, n.calleeMemberPubkey,
        u64le(n.createdAt), lpBytes(n.voiceBlobId), u64le(n.voiceDurationSeconds), lp(n.voiceFormat),
    )

    /** TWGAME: SHA256("TWGAME\u0000" || gameId raw || seq u64le || lp(kind) || lp(gameKind) || actorMember || actorDevice || playerCount u32le || players raw || lpBytes(payload) || created u64le). Signature excluded. */
    fun gameRecordDigest(r: GameRecord): ByteArray {
        val parts = mutableListOf<ByteArray>()
        parts.add("TWGAME\u0000".toByteArray(Charsets.UTF_8))
        parts.add(r.gameId)
        parts.add(u64le(r.seq))
        parts.add(lp(r.kind))
        parts.add(lp(r.gameKind))
        parts.add(r.actorMemberPubkey)
        parts.add(r.actorDevicePubkey)
        parts.add(u32le(r.players.size))
        for (p in r.players) parts.add(p)
        parts.add(lpBytes(r.payload))
        parts.add(u64le(r.createdAt))
        return Crypto.sha256(*parts.toTypedArray())
    }

    /** TWGCHAT: SHA256("TWGCHAT\u0000" || gameId raw || chatId raw || actorMember || actorDevice || created u64le || lp(text)). Signature excluded. */
    fun gameChatDigest(c: GameChat): ByteArray = Crypto.sha256(
        "TWGCHAT\u0000".toByteArray(Charsets.UTF_8),
        c.gameId, c.chatId, c.actorMemberPubkey, c.actorDevicePubkey,
        u64le(c.createdAt), lp(c.text),
    )

    /** TWPOSTID: first 16 bytes of SHA256("TWPOSTID\0" || blobId raw32). The box derives post_id this way and rejects a mismatch. */
    fun derivedPhotoPostId(blobId: ByteArray): ByteArray {
        require(blobId.size == 32)
        return Crypto.sha256("TWPOSTID\u0000".toByteArray(Charsets.UTF_8), blobId).copyOfRange(0, 16)
    }

    /** TWPOST: SHA256("TWPOST\0" || blobId raw32 || postId raw16 || posterMember raw32 || posterDevice raw32 || createdAt u64le || lp(caption)). Signature excluded; signed with the poster DEVICE key. */
    fun photoPostDigest(
        blobId: ByteArray, postId: ByteArray,
        posterMemberPubkey: ByteArray, posterDevicePubkey: ByteArray,
        createdAt: Long, caption: String,
    ): ByteArray {
        require(blobId.size == 32 && postId.size == 16)
        require(posterMemberPubkey.size == 32 && posterDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWPOST\u0000".toByteArray(Charsets.UTF_8),
            blobId, postId, posterMemberPubkey, posterDevicePubkey,
            u64le(createdAt), lp(caption),
        )
    }

    /** TWPHOTO: SHA256("TWPHOTO\0" || photo raw32 || commentId raw16 || actorMember raw32 || actorDevice raw32 || createdAt u64le || lp(text)). Signature excluded; signed with the actor DEVICE key. */
    fun photoCommentDigest(
        photoBlobId: ByteArray, commentId: ByteArray,
        actorMemberPubkey: ByteArray, actorDevicePubkey: ByteArray,
        createdAt: Long, text: String,
    ): ByteArray {
        require(photoBlobId.size == 32 && commentId.size == 16)
        require(actorMemberPubkey.size == 32 && actorDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWPHOTO\u0000".toByteArray(Charsets.UTF_8),
            photoBlobId, commentId, actorMemberPubkey, actorDevicePubkey,
            u64le(createdAt), lp(text),
        )
    }

    /** TWLOBBYP: SHA256("TWLOBBYP\0" || lp(room) || lp(action) || u64le(ts) || actorMember || actorDevice). Byte-identical to lobby.rs `lobby_presence_digest`. */
    fun lobbyPresenceDigest(room: String, action: String, ts: Long, actorMemberPubkey: ByteArray, actorDevicePubkey: ByteArray): ByteArray {
        require(actorMemberPubkey.size == 32 && actorDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWLOBBYP\u0000".toByteArray(Charsets.UTF_8),
            lp(room), lp(action), u64le(ts), actorMemberPubkey, actorDevicePubkey,
        )
    }

    /** TWLOBBYS: SHA256("TWLOBBYS\0" || lp(room) || toDevice || toMember || lp(kind) || lp(data) || u64le(ts) || fromMember || fromDevice). Byte-identical to lobby.rs `lobby_signal_digest`. */
    fun lobbySignalDigest(
        room: String, toDevicePubkey: ByteArray, toMemberPubkey: ByteArray,
        kind: String, data: String, ts: Long,
        fromMemberPubkey: ByteArray, fromDevicePubkey: ByteArray,
    ): ByteArray {
        require(toDevicePubkey.size == 32 && toMemberPubkey.size == 32)
        require(fromMemberPubkey.size == 32 && fromDevicePubkey.size == 32)
        return Crypto.sha256(
            "TWLOBBYS\u0000".toByteArray(Charsets.UTF_8),
            lp(room), toDevicePubkey, toMemberPubkey, lp(kind), lp(data), u64le(ts), fromMemberPubkey, fromDevicePubkey,
        )
    }

    /** TWVISITKNOCK: SHA256("TWVISITKNOCK\0" || visitor || visitor_household_founder || host_household_founder || knocked_at u64le). Signed by visitor or sponsor member key. */
    fun neighborhoodVisitKnockDigest(
        visitor: ByteArray, visitorHouseholdFounder: ByteArray, hostHouseholdFounder: ByteArray, knockedAt: Long,
    ): ByteArray {
        require(visitor.size == 32 && visitorHouseholdFounder.size == 32 && hostHouseholdFounder.size == 32)
        return Crypto.sha256(
            "TWVISITKNOCK\u0000".toByteArray(Charsets.UTF_8),
            visitor, visitorHouseholdFounder, hostHouseholdFounder, u64le(knockedAt),
        )
    }

    /**
     * TWVISITADMIT: SHA256("TWVISITADMIT\0" || SHA256(visit_id) || visitor || host_household_founder ||
     * admitted_at u64le || expires_at u64le (0 when none)).
     * Signed by the host approver's member key.
     */
    fun neighborhoodVisitAdmitDigest(
        visitId: String, visitor: ByteArray, hostHouseholdFounder: ByteArray,
        admittedAt: Long, expiresAt: Long?,
    ): ByteArray {
        require(visitor.size == 32 && hostHouseholdFounder.size == 32)
        return Crypto.sha256(
            "TWVISITADMIT\u0000".toByteArray(Charsets.UTF_8),
            Crypto.sha256(visitId.toByteArray(Charsets.UTF_8)),
            visitor, hostHouseholdFounder, u64le(admittedAt), u64le(expiresAt ?: 0L),
        )
    }

    /** TWEVENT: SHA256("TWEVENT\0" || eventId || lp(title) || lp(notes) || lp(location) || start i64le || end i64le || lp(tz) || allDay byte || lp(rrule) || createdBy || actorMember || actorDevice || created u64le || updated u64le || deleted byte). */
    fun calendarEventDigest(e: CalendarEvent): ByteArray = Crypto.sha256(
        "TWEVENT\u0000".toByteArray(Charsets.UTF_8),
        e.eventId, lp(e.title), lp(e.notes), lp(e.location),
        u64le(e.startUnix), u64le(e.endUnix), lp(e.timezone),
        byteArrayOf(if (e.allDay) 1 else 0), lp(e.rrule),
        e.createdBy, e.actorMemberPubkey, e.actorDevicePubkey,
        u64le(e.createdAt), u64le(e.updatedAt),
        byteArrayOf(if (e.deleted) 1 else 0),
    )
}
