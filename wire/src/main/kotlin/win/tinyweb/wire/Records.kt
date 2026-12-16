package win.tinyweb.wire

/** Signed-not-encrypted record envelopes (reactions 163, events 162) + payload v2 + thread ids. */
object Records {
    val EMOJIS = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")

    fun buildReactionEnvelope(actor: Identity, targetId: String, context: String, emoji: String, removed: Boolean, updatedAt: Long): Envelope {
        val unsigned = MessageReaction(targetId, context, emoji, removed, updatedAt, actor.memberPubkey, actor.devicePubkey)
        val sig = Crypto.ed25519Sign(Digests.reactionDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.MESSAGE_REACTION, 1, updatedAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verifyReaction(record: MessageReaction): Boolean =
        Crypto.ed25519Verify(record.signature, Digests.reactionDigest(record), record.actorDevicePubkey)

    fun buildEventEnvelope(actor: Identity, event: CalendarEvent): Envelope {
        val filled = event.copy(
            createdBy = if (event.createdBy.isEmpty()) actor.memberPubkey else event.createdBy,
            actorMemberPubkey = actor.memberPubkey, actorDevicePubkey = actor.devicePubkey,
        )
        val sig = Crypto.ed25519Sign(Digests.calendarEventDigest(filled), actor.deviceSecret)
        val record = filled.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.CALENDAR_EVENT, 1, record.updatedAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verifyEvent(record: CalendarEvent): Boolean =
        Crypto.ed25519Verify(record.signature, Digests.calendarEventDigest(record), record.actorDevicePubkey)

    /** The stored record an update/tombstone builds on, from a GET /events row (iOS NodeEvent.existingRecord). */
    fun existingRecord(event: NodeClient.EventRow): CalendarEvent = CalendarEvent(
        eventId = Hex.decode(event.eventIdHex),
        title = event.title, notes = event.notes, location = event.location,
        startUnix = event.startUnix, endUnix = event.endUnix, timezone = event.timezone,
        allDay = event.allDay, rrule = event.rrule,
        createdBy = Hex.decode(event.createdByHex),
        actorMemberPubkey = ByteArray(0), actorDevicePubkey = ByteArray(0),
        createdAt = event.createdAt, updatedAt = event.updatedAt, deleted = event.deleted,
    )

    /**
     * A new version of [existing] (iOS buildEventEnvelope(existing:)): same
     * id/createdBy/createdAt, stored notes/location/timezone/allDay/rrule
     * carried unchanged, updatedAt = max(now, stored updatedAt + 1).
     */
    fun buildEventVersionEnvelope(
        actor: Identity, existing: CalendarEvent,
        title: String, startUnix: Long, endUnix: Long, now: Long, deleted: Boolean = false,
    ): Envelope = buildEventEnvelope(
        actor,
        existing.copy(
            title = title, startUnix = startUnix, endUnix = endUnix,
            createdBy = existing.createdBy, createdAt = existing.createdAt,
            updatedAt = maxOf(now, existing.updatedAt + 1), deleted = deleted,
            signature = ByteArray(0),
        ),
    )

    /** The tombstone version of [existing]: current fields unchanged, deleted=true. */
    fun buildEventTombstoneEnvelope(actor: Identity, existing: CalendarEvent, now: Long): Envelope =
        buildEventVersionEnvelope(actor, existing, existing.title, existing.startUnix, existing.endUnix, now, deleted = true)

    fun newEvent(actor: Identity, title: String, startUnix: Long, endUnix: Long, now: Long): CalendarEvent =
        CalendarEvent(Crypto.randomBytes(16), title, "", "", startUnix, endUnix, "", false, "",
            actor.memberPubkey, actor.memberPubkey, actor.devicePubkey, now, now, false)
}

/** Thread item identity: deterministic from the wire message itself. */
object ThreadIds {
    fun itemId(msg: TinyMessage): String =
        if (msg.sessionId.isNotEmpty()) "g:${Hex.encode(msg.header.groupId)}:${Hex.encode(msg.sessionId)}:${msg.messageIndex}:${Hex.encode(msg.header.senderPubkey)}"
        else "d:${msg.header.timestamp}:${Hex.encode(msg.header.senderPubkey)}:${Hex.encode(Crypto.sha256(msg.payloadCiphertext)).take(16)}"

    fun groupContext(groupIdHex: String): String = groupIdHex.lowercase()
    fun dmContext(partnerMemberHex: String): String = partnerMemberHex.lowercase()
}

/** Payload v2: {"v":2,"text":...,"reply_to":"<item id>"}; v1 is plain text. */
object PayloadV2 {
    data class Parsed(val text: String, val replyTo: String?)

    fun encode(text: String, replyTo: String?): String {
        if (replyTo == null) return text
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
        return "{\"v\":2,\"text\":\"${esc(text)}\",\"reply_to\":\"${esc(replyTo)}\"}"
    }

    fun parse(raw: String): Parsed {
        val t = raw.trim()
        if (!t.startsWith("{")) return Parsed(raw, null)
        // Minimal tolerant parse; only accept when it really is v2.
        if (!t.contains("\"v\":2") && !t.contains("\"v\": 2")) return Parsed(raw, null)
        val text = extract(t, "text") ?: return Parsed(raw, null)
        return Parsed(text, extract(t, "reply_to"))
    }

    private fun extract(json: String, key: String): String? {
        val needle = "\"$key\""
        val i = json.indexOf(needle); if (i < 0) return null
        val colon = json.indexOf(':', i + needle.length); if (colon < 0) return null
        val rest = json.substring(colon + 1).trimStart()
        if (!rest.startsWith("\"")) return null
        val sb = StringBuilder(); var j = 1
        while (j < rest.length) {
            val c = rest[j]
            if (c == '\\' && j + 1 < rest.length) {
                when (rest[j + 1]) { 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); else -> sb.append(rest[j + 1]) }
                j += 2; continue
            }
            if (c == '"') break
            sb.append(c); j++
        }
        return sb.toString()
    }
}

/**
 * In-memory group session state for one identity: own sender session per
 * group, receiver sessions per session id, plaintext cache (avoids replay
 * errors on refetch). Re-accepting shares + replaying in index order
 * rebuilds receivers after process restart.
 */
class GroupSessions(private val me: Identity) {
    private val own = mutableMapOf<String, SenderSession>()
    private val ownRoot = mutableMapOf<String, ByteArray>()
    private val receivers = mutableMapOf<String, ReceiverSession>()
    private val receivedRoot = mutableMapOf<String, Pair<ByteArray, ByteArray>>() // sessionHex -> (groupId, rootKey)
    private val cache = mutableMapOf<String, GroupMessagePayload>()

    fun ownSession(groupIdHex: String): SenderSession? = own[groupIdHex.lowercase()]
    fun hasReceived(sessionIdHex: String) = receivers.containsKey(sessionIdHex.lowercase())

    fun createOwn(groupId: ByteArray): Pair<SenderSession, ByteArray> {
        val key = Hex.encode(groupId)
        own[key]?.let { return it to ownRoot[key]!! }
        val (s, root) = SenderSession.create(groupId, me.memberPubkey)
        own[key] = s; ownRoot[key] = root
        return s to root
    }

    /** Returns session id hex if newly accepted for us. */
    fun acceptShare(env: Envelope): String? {
        val opened = Chat.openShareEnvelope(env, me) ?: return null
        val (sessionId, rootKey) = opened
        val share = GroupKeyShare.parse(env.payloadCiphertext)
        val sHex = Hex.encode(sessionId)
        if (!receivers.containsKey(sHex)) {
            receivers[sHex] = ReceiverSession(share.groupId, sessionId, share.senderMemberPubkey, rootKey)
            receivedRoot[sHex] = share.groupId to rootKey
        }
        return sHex
    }

    fun decrypt(msg: TinyMessage): String? = decryptPayload(msg)?.text

    /** In-memory cache for a payload we just sealed (own sends before reload). */
    fun rememberPayload(msg: TinyMessage, payload: GroupMessagePayload) {
        cache[cacheKey(msg)] = payload
    }

    private fun cacheKey(msg: TinyMessage) =
        "${Hex.encode(msg.sessionId)}:${msg.messageIndex}:${Hex.encode(msg.header.senderPubkey)}"

    /** Full group plaintext, so media ref (field 3) and reply timestamp (field 4) survive the read path. */
    fun decryptPayload(msg: TinyMessage): GroupMessagePayload? {
        cacheKey(msg).let { cache[it]?.let { p -> return p } }
        // Own messages: re-derive by replaying own session keys is not
        // possible after restart; cache only lives in-memory.
        val recv = receivers[Hex.encode(msg.sessionId)] ?: return null
        return try {
            val plain = recv.open(msg.messageIndex, msg.payloadCiphertext)
            val payload = GroupMessagePayload.parse(plain)
            cache[cacheKey(msg)] = payload; payload
        } catch (e: Exception) { null }
    }

    /** Export/import own-session state so the app can persist it (hex). */
    fun exportOwn(): Map<String, String> = own.mapValues { (_, s) -> "${Hex.encode(s.sessionId)}:${s.chainKeyHex()}:${s.nextIndex}" }
    fun exportReceivedRoots(): Map<String, Pair<String, String>> =
        receivedRoot.mapValues { (_, v) -> Hex.encode(v.first) to Hex.encode(v.second) }

    fun importOwn(groupIdHex: String, sessionId: ByteArray, chainKey: ByteArray, nextIndex: Long) {
        own[groupIdHex.lowercase()] = SenderSession(Hex.decode(groupIdHex), sessionId, me.memberPubkey, chainKey, nextIndex)
    }

    fun importReceived(sessionIdHex: String, groupId: ByteArray, senderMember: ByteArray, rootKey: ByteArray) {
        val sHex = sessionIdHex.lowercase()
        if (!receivers.containsKey(sHex)) {
            receivers[sHex] = ReceiverSession(groupId, Hex.decode(sHex), senderMember, rootKey)
            receivedRoot[sHex] = groupId to rootKey
        }
    }
}
