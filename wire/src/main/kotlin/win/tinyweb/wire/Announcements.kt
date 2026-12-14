package win.tinyweb.wire

/**
 * House announcements / intercom (content type 179), mirroring the
 * iPhone's `Announcements.swift`: the JSON payload is carried in
 * the clear and the envelope is signed by the DEVICE key; there
 * is no record-internal signature.
 */

/** JSON payload inside a house-announcement envelope (179): exactly `{"text":"..."}`. */
data class AnnouncementPayload(val text: String)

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
) {
    val id: String
        get() = if (announcementId.isNotEmpty()) announcementId else "$memberPubkey|$createdAt|$text"
}

object Announcements {
    /** Composer limit in CHARACTERS (iOS `Announcements.maxTextLength` = `TV.maxChatTextLength`). */
    const val MAX_TEXT_LENGTH: Int = 500

    /** The box's payload cap in UTF-8 BYTES (`parse_house_announcement_payload`). */
    const val MAX_TEXT_BYTES: Int = 4096

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    /** Canonical JSON bytes for an announcement payload: exactly `{"text":"..."}`. */
    fun encodePayload(text: String): ByteArray =
        "{\"text\":\"${esc(text)}\"}".toByteArray(Charsets.UTF_8)

    /**
     * Parses payload bytes with the box's strictness: one JSON
     * object with only the `text` field, a string, non-empty, at
     * most 4096 UTF-8 bytes. Throws on anything else.
     */
    fun decodePayload(bytes: ByteArray): AnnouncementPayload {
        val fields = parseObjectFields(String(bytes, Charsets.UTF_8))
            ?: throw IllegalArgumentException("Announcement payload is not a JSON object.")
        if (fields.size != 1) {
            throw IllegalArgumentException("Announcement payload must contain only text.")
        }
        val (key, value) = fields.single()
        if (key != "text" || value == null) {
            throw IllegalArgumentException("Announcement payload is missing its text.")
        }
        if (value.isEmpty() || value.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) {
            throw IllegalArgumentException("Announcement text is empty or too long.")
        }
        return AnnouncementPayload(value)
    }

    /** The JSON payload inside an announcement envelope built locally. */
    fun payloadInEnvelope(envelope: Envelope): AnnouncementPayload =
        decodePayload(envelope.payloadCiphertext)

    /**
     * Clear-JSON envelope signed by the device key: no recipients,
     * no group, no keywraps, zero nonce, and no inner record
     * signature (the box rejects one for type 179).
     */
    fun buildEnvelope(actor: Identity, text: String, now: Long): Envelope {
        val payload = encodePayload(text)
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

    /**
     * Minimal strict JSON-object reader: the top-level key/value
     * pairs in order, string values decoded (null marks a
     * non-string value). Null when the text is not one object.
     */
    private fun parseObjectFields(text: String): List<Pair<String, String?>>? {
        val s = text.trim()
        if (s.length < 2 || s.first() != '{' || s.last() != '}') return null
        val fields = mutableListOf<Pair<String, String?>>()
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
            val value: String?
            if (i < s.length && s[i] == '"') {
                value = parseString() ?: return null
            } else {
                if (!skipValue()) return null
                value = null
            }
            fields.add(key to value)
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
    /** The newest item unless that exact id was dismissed on this phone. */
    fun bannerCandidate(announcements: List<NodeAnnouncement>, dismissedId: String?): NodeAnnouncement? {
        val newest = announcements.firstOrNull() ?: return null
        if (dismissedId == newest.id) return null
        return newest
    }
}
