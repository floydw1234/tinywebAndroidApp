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
 * group, what opens each session's messages, and the texts already opened.
 * After the app was closed the box gives it all back: the keys shared with
 * this phone, and those this person saved, this phone's own among them.
 */
class GroupSessions(private val me: Identity) {
    private val own = mutableMapOf<String, SenderSession>()
    private val ownRoot = mutableMapOf<String, ByteArray>()
    private val receivers = mutableMapOf<String, ReceiverSession>()
    private val cache = mutableMapOf<String, GroupMessagePayload>()

    /** From which message on each session is saved on the box. */
    private val savedFrom = mutableMapOf<String, Long>()
    private val notTaken = mutableSetOf<String>()
    /** When the box was last asked for a session's keys. */
    private val askedAt = mutableMapOf<String, Long>()

    @Synchronized
    fun ownSession(groupIdHex: String): SenderSession? = own[groupIdHex.lowercase()]

    /**
     * Leaves this phone's own session for a group, so the next send starts
     * a fresh one shared with every device the box lists (iOS
     * `markGroupSessionStale`). For when the box answers [isSessionRetired].
     * What was sent under it can still be read.
     */
    @Synchronized
    fun dropOwn(groupIdHex: String) {
        own.remove(groupIdHex.lowercase()); ownRoot.remove(groupIdHex.lowercase())
    }

    companion object {
        /**
         * The box refused a group message because its session is retired: a
         * membership change, or a session that does not reach every device
         * in the group. The sender rotates and sends again (iOS
         * `GroupSessionError.sessionRetired`: 403 and the word "retired").
         */
        fun isSessionRetired(e: Throwable): Boolean =
            e is NodeHttpException && e.statusCode == 403 &&
                (e.serverError ?: e.responseBody).contains("retired", ignoreCase = true)

        /** The most sessions one request names. */
        private const val AT_ONCE = 50
        private const val ASK_AGAIN_AFTER_MS = 60_000L
    }

    @Synchronized
    fun createOwn(groupId: ByteArray): Pair<SenderSession, ByteArray> {
        val key = Hex.encode(groupId)
        own[key]?.let { return it to ownRoot[key]!! }
        val (s, root) = SenderSession.create(groupId, me.memberPubkey)
        own[key] = s; ownRoot[key] = root
        receivers[Hex.encode(s.sessionId)] = ReceiverSession(groupId, s.sessionId, me.memberPubkey, root, senderDevice = me.devicePubkey)
        return s to root
    }

    /** Returns session id hex if newly accepted for us. */
    @Synchronized
    fun acceptShare(env: Envelope): String? {
        val sHex = try { Hex.encode(GroupKeyShare.parse(env.payloadCiphertext).sessionId) } catch (e: Exception) { return null }
        // One that opens everything is not looked at twice.
        if (receivers[sHex]?.firstIndex == 0L) return sHex
        val opened = Chat.openShareEnvelope(env, me) ?: return null
        val (sessionId, rootKey) = opened
        val share = GroupKeyShare.parse(env.payloadCiphertext)
        take(ReceiverSession(share.groupId, sessionId, share.senderMemberPubkey, rootKey, senderDevice = share.senderDevicePubkey))
        return sHex
    }

    /** Takes a session this phone lacks, or one it has from an earlier message on. Never another key in place of a right one. */
    private fun take(found: ReceiverSession) {
        val id = Hex.encode(found.sessionId)
        val held = receivers[id]
        if (held == null || held.goesBackFurther(found)) receivers[id] = found
    }

    fun decrypt(msg: TinyMessage): String? = decryptPayload(msg)?.text

    /** In-memory cache for a payload we just sealed (own sends before reload). */
    @Synchronized
    fun rememberPayload(msg: TinyMessage, payload: GroupMessagePayload) {
        cache[cacheKey(msg)] = payload
    }

    private fun cacheKey(msg: TinyMessage) =
        "${Hex.encode(msg.sessionId)}:${msg.messageIndex}:${Hex.encode(msg.header.senderPubkey)}"

    /** Full group plaintext, so media ref (field 3) and reply timestamp (field 4) survive the read path. */
    @Synchronized
    fun decryptPayload(msg: TinyMessage): GroupMessagePayload? {
        cacheKey(msg).let { cache[it]?.let { p -> return p } }
        val recv = receivers[Hex.encode(msg.sessionId)] ?: return null
        // The session's key says whose session it is, and the signature who
        // wrote the message. The name on the message must be that same person.
        if (!recv.senderMember.contentEquals(msg.header.senderPubkey) || !Chat.isSignedBySender(msg)) return null
        return try {
            val plain = recv.open(msg.messageIndex, msg.payloadCiphertext)
            val payload = GroupMessagePayload.parse(plain)
            cache[cacheKey(msg)] = payload; payload
        } catch (e: Exception) { null }
    }

    /** Whether this phone has no key for the message, which the box may still have for it. */
    @Synchronized
    fun lacksKey(msg: TinyMessage): Boolean =
        cacheKey(msg) !in cache && receivers[Hex.encode(msg.sessionId)]?.lacks(msg.messageIndex) != false

    /**
     * Asks the box for the keys of these messages' sessions that this phone
     * lacks: those shared with it, then those another phone of this person,
     * or this one before it was closed, saved. Not again for a while: a box
     * without them won't have them five seconds later.
     */
    fun fetchKeys(client: NodeClient, messages: Collection<TinyMessage>, nowMs: Long = System.currentTimeMillis()) {
        val wanted = synchronized(this) {
            messages.filter { lacksKey(it) }.map { Hex.encode(it.sessionId) }.distinct()
                .filter { id -> askedAt[id]?.let { nowMs - it >= ASK_AGAIN_AFTER_MS } ?: true }
                .onEach { askedAt[it] = nowMs }
        }
        try {
            for (some in wanted.chunked(AT_ONCE)) {
                for (share in client.contentRecent(me, me.deviceHex(), ContentTypes.GROUP_KEY_SHARE, 200, some)) acceptShare(share.envelope)
                val missing = synchronized(this) { some.filter { receivers[it]?.firstIndex != 0L } }
                if (missing.isNotEmpty()) takeSaved(client, missing)
            }
        } catch (e: Exception) {
            // Not reached: the next look asks again.
            synchronized(this) { wanted.forEach { askedAt.remove(it) } }
            throw e
        }
    }

    private fun takeSaved(client: NodeClient, sessions: List<String>) {
        val asked = sessions.toSet()
        for (envelope in client.savedGroupKeys(me, sessions)) {
            val found = SavedGroupKey.open(envelope, me, asked) ?: continue
            synchronized(this) { take(found); savedFrom[Hex.encode(found.sessionId)] = found.firstIndex }
        }
    }

    /**
     * Saves this phone's group keys on the box, sealed to the person's own
     * key: for their next phone, and for this one once the app was closed,
     * which holds them in memory only. Asks first what is there already.
     */
    fun saveKeys(client: NodeClient, now: Long = System.currentTimeMillis() / 1000) {
        fun unsaved() = synchronized(this) {
            receivers.filter { (id, session) -> id !in notTaken && (savedFrom[id] ?: Long.MAX_VALUE) > session.firstIndex }
        }
        for (some in unsaved().keys.filter { synchronized(this) { it !in savedFrom } }.chunked(AT_ONCE)) takeSaved(client, some)
        for ((id, session) in unsaved()) {
            val envelope = SavedGroupKey.envelope(session, me, now)
            val taken = envelope != null && try {
                client.submitContent(me, envelope); true
            } catch (e: NodeHttpException) {
                // 409: it has one that opens as much. An older box takes none.
                if (e.statusCode !in 400..499) throw e
                e.statusCode == 409
            }
            synchronized(this) { if (taken) savedFrom[id] = session.firstIndex else notTaken.add(id) }
        }
    }
}
