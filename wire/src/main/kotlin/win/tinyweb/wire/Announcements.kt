package win.tinyweb.wire

/**
 * House announcements / intercom (content type 179), mirroring the
 * iPhone's `Announcements.swift`: the JSON payload is carried in
 * the clear and the envelope is signed by the DEVICE key; there
 * is no record-internal signature.
 */

/**
 * JSON payload inside a house-announcement envelope (179):
 * `{"text":"..."}`, or with `"show_for_seconds"` naming 4 hours or 1
 * week. Left out means 1 day, as the box reads it.
 */
data class AnnouncementPayload(val text: String, val showForSeconds: Long = Announcements.DEFAULT_SHOW_FOR_SECONDS)

/**
 * One house announcement as `GET /announcements` returns it
 * (newest first; the node caps the list). The box never sends
 * `announcement_id`, so identity is synthesized from
 * member + created_at + text when no id was sent.
 */
data class NodeAnnouncement(
    val text: String,
    val memberPubkey: String,
    val devicePubkey: String = "",
    val createdAt: Long = 0L,
    val announcementId: String = "",
    /** Unix second it stops showing; 0 when not known, read as 1 day after [createdAt]. */
    val showUntil: Long = 0L,
) {
    val id: String
        get() = if (announcementId.isNotEmpty()) announcementId else "$memberPubkey|$createdAt|$text"

    /** When it stops showing: the box's `show_until`, or 1 day after it was posted. */
    val endsAt: Long
        get() = if (showUntil > 0) showUntil else createdAt + Announcements.DEFAULT_SHOW_FOR_SECONDS

    /** Whether it still shows at [now] (Unix seconds). */
    fun showsAt(now: Long): Boolean = now < endsAt
}

object Announcements {
    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    const val FOUR_HOURS: Long = 4 * 3600L
    const val ONE_DAY: Long = 24 * 3600L
    const val ONE_WEEK: Long = 7 * 24 * 3600L
    /** How long a poster may ask a message to show, shortest first. */
    val SHOW_FOR_CHOICES: List<Long> = listOf(FOUR_HOURS, ONE_DAY, ONE_WEEK)
    /** Picked to start with, and what a message that names no time shows for. */
    const val DEFAULT_SHOW_FOR_SECONDS: Long = ONE_DAY

    /**
     * Canonical JSON bytes for an announcement payload. 1 day leaves
     * `show_for_seconds` out (the box reads that as 1 day), so the
     * Dec 20 iPhone app, which refuses any other field, still shows it.
     */
    fun encodePayload(text: String, showForSeconds: Long = DEFAULT_SHOW_FOR_SECONDS): ByteArray {
        require(showForSeconds in SHOW_FOR_CHOICES) { "A message shows for 4 hours, 1 day or 1 week." }
        val time = if (showForSeconds == DEFAULT_SHOW_FOR_SECONDS) "" else ",\"show_for_seconds\":$showForSeconds"
        return "{\"text\":\"${esc(text)}\"$time}".toByteArray(Charsets.UTF_8)
    }

    /**
     * Parses payload bytes: one JSON object with a non-empty `text`
     * string and, optionally, `show_for_seconds` (14400, 86400 or
     * 604800). Throws on anything else, as the box does. How long the
     * text may be is the box's to say.
     */
    fun decodePayload(bytes: ByteArray): AnnouncementPayload {
        val fields = parseObjectFields(String(bytes, Charsets.UTF_8))
            ?: throw IllegalArgumentException("Announcement payload is not a JSON object.")
        val keys = fields.map { it.key }
        if (keys.any { it != "text" && it != "show_for_seconds" } || keys.size != keys.toSet().size) {
            throw IllegalArgumentException("Announcement payload may hold only text and show_for_seconds.")
        }
        val text = fields.firstOrNull { it.key == "text" }?.text
            ?: throw IllegalArgumentException("Announcement payload is missing its text.")
        if (text.isEmpty()) {
            throw IllegalArgumentException("Announcement text is empty.")
        }
        val showFor = fields.firstOrNull { it.key == "show_for_seconds" }?.let { f ->
            f.raw?.takeIf { raw -> raw.all { it.isDigit() } }?.toLongOrNull()?.takeIf { it in SHOW_FOR_CHOICES }
                ?: throw IllegalArgumentException("show_for_seconds must be 14400, 86400 or 604800.")
        } ?: DEFAULT_SHOW_FOR_SECONDS
        return AnnouncementPayload(text, showFor)
    }

    /** The JSON payload inside an announcement envelope built locally. */
    fun payloadInEnvelope(envelope: Envelope): AnnouncementPayload =
        decodePayload(envelope.payloadCiphertext)

    /**
     * Clear-JSON envelope signed by the device key: no recipients,
     * no group, no keywraps, zero nonce, and no inner record
     * signature (the box rejects one for type 179).
     */
    fun buildEnvelope(actor: Identity, text: String, now: Long, showForSeconds: Long = DEFAULT_SHOW_FOR_SECONDS): Envelope {
        val payload = encodePayload(text, showForSeconds)
        val header = EnvelopeHeader(1, ContentTypes.ANNOUNCEMENT, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** True when the header's sender (a DEVICE key) signed the envelope digest. */
    fun verifyEnvelope(envelope: Envelope): Boolean {
        if (envelope.header.senderPubkey.size != 32 || envelope.signature.size != 64) return false
        val digest = try {
            Digests.envelopeDigest(envelope.header, envelope.payloadCiphertext)
        } catch (e: Exception) {
            return false
        }
        return Crypto.ed25519Verify(envelope.signature, digest, envelope.header.senderPubkey)
    }

    /**
     * The announcement carried by one fetched type-179 envelope;
     * null for the wrong content type, a bad envelope signature,
     * or a malformed JSON payload. The envelope carries no member
     * pubkey, so `memberPubkey` stays empty here; callers resolve it
     * from the household roster with [withResolvedMember].
     */
    fun nodeAnnouncement(envelope: Envelope): NodeAnnouncement? {
        if (envelope.header.contentType != ContentTypes.ANNOUNCEMENT) return null
        if (envelope.header.senderPubkey.size != 32) return null
        if (!verifyEnvelope(envelope)) return null
        val payload = try {
            decodePayload(envelope.payloadCiphertext)
        } catch (e: Exception) {
            return null
        }
        return NodeAnnouncement(
            text = payload.text,
            memberPubkey = "",
            devicePubkey = Hex.encode(envelope.header.senderPubkey),
            createdAt = envelope.header.timestamp,
            showUntil = envelope.header.timestamp + payload.showForSeconds,
        )
    }

    /** The announcement carried by serialized envelope bytes; null when it does not parse or verify. */
    fun nodeAnnouncement(envelopeBytes: ByteArray): NodeAnnouncement? {
        val envelope = try {
            Envelope.parse(envelopeBytes)
        } catch (e: Exception) {
            return null
        }
        return nodeAnnouncement(envelope)
    }

    /**
     * This announcement with its member resolved from the household
     * roster by device pubkey when the member is still empty (the
     * iOS recent-179 path). A member already set is kept; an
     * unmappable device leaves the member empty.
     */
    fun withResolvedMember(node: NodeAnnouncement, members: List<HouseholdMemberDevices>): NodeAnnouncement {
        if (node.memberPubkey.isNotEmpty()) return node
        val member = FamilyAdmin.memberHexForDevice(node.devicePubkey, members) ?: return node
        return node.copy(memberPubkey = member)
    }

    /**
     * Newest first, deduped by (createdAt, text, devicePubkey)
     * preferring the primary (endpoint) row — the endpoint row
     * carries the real member pubkey, and recent rows carry the
     * member resolved by [withResolvedMember].
     */
    fun merge(primary: List<NodeAnnouncement>, extras: List<NodeAnnouncement>): List<NodeAnnouncement> {
        val seen = mutableSetOf<Triple<Long, String, String>>()
        val out = mutableListOf<NodeAnnouncement>()
        for (item in (primary + extras).sortedByDescending { it.createdAt }) {
            val key = Triple(item.createdAt, item.text, item.devicePubkey.lowercase())
            if (!seen.add(key)) continue
            out.add(item)
        }
        return out
    }

    /** One top-level field: [text] for a string value, [raw] for a number, true/false/null; both null for an object or array. */
    private data class JsonField(val key: String, val text: String?, val raw: String?)

    /**
     * Minimal strict JSON-object reader: the top-level fields in
     * order. Null when the text is not one object.
     */
    private fun parseObjectFields(text: String): List<JsonField>? {
        val s = text.trim()
        if (s.length < 2 || s.first() != '{' || s.last() != '}') return null
        val fields = mutableListOf<JsonField>()
        var i = 1
        fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun parseString(): String? {
            if (i >= s.length || s[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'u' -> {
                            val hex = if (i + 5 < s.length) s.substring(i + 2, i + 6) else ""
                            val code = hex.toIntOrNull(16)
                            if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append('u'); i += 2 }
                        }
                        else -> { sb.append(s[i + 1]); i += 2 }
                    }
                    continue
                }
                if (c == '"') { i++; return sb.toString() }
                sb.append(c); i++
            }
            return null
        }
        fun skipValue(): Boolean {
            skipWs()
            if (i >= s.length) return false
            return when (s[i]) {
                '"' -> parseString() != null
                '{', '[' -> {
                    val open = s[i]; val close = if (open == '{') '}' else ']'
                    var depth = 0; var inStr = false; var esc = false
                    while (i < s.length) {
                        val c = s[i]
                        if (inStr) {
                            if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                        } else {
                            when (c) {
                                '"' -> inStr = true
                                open -> depth++
                                close -> { depth--; if (depth == 0) { i++; return true } }
                            }
                        }
                        i++
                    }
                    false
                }
                else -> {
                    val start = i
                    while (i < s.length && s[i] != ',' && s[i] != '}') i++
                    i > start
                }
            }
        }
        skipWs()
        if (i < s.length && s[i] == '}') {
            return if (i == s.length - 1) fields else null
        }
        while (i < s.length) {
            skipWs()
            val key = parseString() ?: return null
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++
            skipWs()
            if (i < s.length && s[i] == '"') {
                fields.add(JsonField(key, parseString() ?: return null, null))
            } else {
                val start = i
                val scalar = i < s.length && s[i] != '{' && s[i] != '['
                if (!skipValue()) return null
                fields.add(JsonField(key, null, if (scalar) s.substring(start, i).trim() else null))
            }
            skipWs()
            if (i < s.length && s[i] == ',') { i++; continue }
            if (i < s.length && s[i] == '}') {
                return if (i == s.length - 1) fields else null
            }
            return null
        }
        return null
    }
}

/** Which announcement to show on the house home screen (iOS `HouseAnnouncements`). */
object HouseAnnouncements {
    /**
     * The newest message (list is newest first) that still shows at
     * [now] and was not closed on this phone. An older 1-week message
     * comes back once a newer 4-hour one ends.
     */
    fun bannerCandidate(announcements: List<NodeAnnouncement>, closedIds: Set<String>, now: Long): NodeAnnouncement? =
        announcements.firstOrNull { it.showsAt(now) && it.id !in closedIds }

    /**
     * The ids to keep after closing [closing]: it, plus those closed
     * before that are still in [shown] (what the box lists, which
     * leaves out ended messages), so the set never grows past the list.
     */
    fun closedAfter(closedIds: Set<String>, closing: NodeAnnouncement, shown: List<NodeAnnouncement>): Set<String> {
        val live = shown.map { it.id }.toSet()
        return closedIds.filter { it in live }.toSet() + closing.id
    }
}
