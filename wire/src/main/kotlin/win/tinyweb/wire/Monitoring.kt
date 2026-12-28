package win.tinyweb.wire

/**
 * Parent monitoring (brief A2/A3), mirroring the iPhone's
 * `Monitoring.swift` + `FamilyPermissions.swift`: read-only view of
 * a kid's conversations from the monitoring GET endpoints, plus the per-kid
 * Monitored switch and visibility level from `/family/visibility`.
 * Shapes are exactly as the brief lists them (field-checked Dec 7,
 * 2026 against the box parser); no fallback keys are accepted except
 * the flag id fields, which decode as a flexible int-or-string.
 */

/** How much of a kid's messaging an admin may see (`GET`/`PUT /family/visibility`). */
enum class VisibilityLevel(val wire: String) {
    NONE("none"), RECIPIENTS_AND_TIMES("recipients_and_times"), FULL("full");

    /** Plain words for the visibility picker and read-only rows (iOS displayName). */
    val displayName: String
        get() = when (this) {
            NONE -> "No monitoring"
            RECIPIENTS_AND_TIMES -> "Who they message and when"
            FULL -> "Full access"
        }

    companion object {
        /** Tolerant parse of a wire level; an unrecognized value reads as NONE. */
        fun fromWire(value: String): VisibilityLevel {
            val normalized = value.trim().lowercase().replace(" ", "_").replace("-", "_")
            return when (normalized) {
                "none", "off", "no_monitoring" -> NONE
                "recipients_and_times", "recipients_times", "recipients+times" -> RECIPIENTS_AND_TIMES
                "full", "full_access" -> FULL
                else -> NONE
            }
        }
    }
}

/** Level in force on a monitoring reply: the brief's wire values are the visibility levels. */
typealias MonitoringLevel = VisibilityLevel

/** Flexible int-or-string value (flag `flag_id` / `message_id` may be number, hex string, or plain string). */
sealed class FlexibleID {
    data class Number(val value: Long) : FlexibleID()
    data class Text(val value: String) : FlexibleID()

    /** The string form used for matching: numbers render decimal, strings pass through verbatim. */
    val stringValue: String
        get() = when (this) {
            is Number -> value.toString()
            is Text -> value
        }

    /** True when the value is a 64-hex-char digest string — the only jump-matchable form. */
    val isHexDigest: Boolean
        get() {
            if (this !is Text) return false
            return value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        }
}

/** One conversation row from `GET /monitoring/conversations`. */
data class MonitoringConversation(
    val groupId: String,
    val kind: Kind,
    val counterparties: List<String>,
    val lastActivity: Long,
    val messageCount: Int,
) {
    val id: String get() = groupId

    enum class Kind(val wire: String) {
        DM("dm"), GROUP("group");

        companion object {
            fun fromWire(value: String): Kind = entries.firstOrNull { it.wire == value } ?: DM
        }
    }
}

/** Which of the kid's chats: a group's, or the one with one person. */
sealed class MonitoringChat {
    data class Group(val groupId: String) : MonitoringChat()
    data class Direct(val withHex: String) : MonitoringChat()
}

/** One of the kid's chats as the list shows it. */
data class MonitoringChatRow(
    val chat: MonitoringChat,
    /** Everyone in it but the kid. */
    val people: List<String>,
    val lastActivity: Long,
    val messageCount: Int,
)

/** Reply of `GET /monitoring/conversations`. */
data class MonitoringConversationsResponse(
    val memberPubkey: String,
    val level: MonitoringLevel,
    val conversations: List<MonitoringConversation>,
    /** The kid's one-on-one chats. Empty from a box too old to show these. */
    val direct: List<MonitoringChatRow> = emptyList(),
) {
    /** Every chat, the one with the newest message first (the server does not guarantee order). */
    val chats: List<MonitoringChatRow>
        get() = (conversations.map { MonitoringChatRow(MonitoringChat.Group(it.groupId), it.counterparties, it.lastActivity, it.messageCount) } + direct)
            .sortedByDescending { it.lastActivity }
}

/** The stored envelope inside a monitoring record: the same shape the normal chat path decodes. */
data class MonitoringEnvelope(
    val version: Int = 1,
    val timestamp: Long = 0L,
    val senderPubkey: String = "",
    val recipientsPubkey: List<String> = emptyList(),
    val groupId: String? = null,
    val payloadNonce: String = "",
    val ephemeralPubkey: String = "",
    val payloadCiphertext: String = "",
    val keywraps: List<Keywrap> = emptyList(),
    val signature: String = "",
    val sessionId: String? = null,
    val messageIndex: Long = 0L,
) {
    data class Keywrap(val recipientPubkey: String, val keyNonce: String, val wrappedKey: String)
}

/** One stored record from `GET /monitoring/thread` or `GET /monitoring/messages`. */
data class MonitoringRecord(
    val id: Long,
    val messageId: String,
    val groupId: String?,
    val senderMemberPubkey: String,
    val senderDevicePubkey: String?,
    val timestamp: Long,
    val envelope: MonitoringEnvelope,
    /** The other person, when it is one on one. */
    val withHex: String? = null,
    /** The message's key, locked for the parent asking. Null when none was made for them. */
    val readerCopy: ReaderCopy? = null,
) {
    data class ReaderCopy(val keyNonce: String, val wrappedKey: String)

    /** Which chat it is in; null when the box does not say. */
    val chat: MonitoringChat? get() = groupId?.let { MonitoringChat.Group(it) } ?: withHex?.let { MonitoringChat.Direct(it) }
}

/** Reply of `GET /monitoring/thread`. */
data class MonitoringThreadResponse(
    val memberPubkey: String,
    val level: MonitoringLevel,
    val messages: List<MonitoringRecord>,
)

/** Reply of `GET /monitoring/messages` (newest first). */
data class MonitoringMessagesResponse(
    val memberPubkey: String,
    val level: MonitoringLevel,
    val messages: List<MonitoringRecord>,
)

/** One flag from `GET /monitoring/flags`. */
data class MonitoringFlag(
    val flagId: FlexibleID,
    val childMember: String,
    val groupId: String?,
    val messageId: FlexibleID,
    val senderMember: String?,
    val category: String,
    val score: Double,
    val createdAt: Long,
) {
    val id: String get() = flagId.stringValue

    /** Readable category label (display only; nothing keys off the raw string beyond display). */
    val categoryDisplayName: String
        get() = when (category) {
            "profanity" -> "Profanity"
            "self_harm" -> "Self-harm"
            "drugs" -> "Drugs"
            "alcohol" -> "Alcohol"
            "smoking" -> "Smoking"
            "sexual_content" -> "Sexual content"
            "violence" -> "Violence"
            "bullying" -> "Bullying"
            "secrecy" -> "Secrecy"
            "meet_up" -> "Meeting up"
            else -> category.replace("_", " ").replaceFirstChar { it.uppercase() }
        }

    /** True when this flag can be jump-matched to a record: its `message_id` is a 64-hex digest. */
    val canJumpToMessage: Boolean get() = messageId.isHexDigest
}

/** Reply of `GET /monitoring/flags` (newest first). */
data class MonitoringFlagsResponse(
    val memberPubkey: String,
    val level: MonitoringLevel,
    val flags: List<MonitoringFlag>,
)

/** One member's visibility setting, from `GET /family/visibility` (single or list form). */
data class FamilyVisibilitySetting(
    val member: String,
    val level: VisibilityLevel,
    val effectiveLevel: VisibilityLevel = level,
    val monitored: Boolean = false,
    val setBy: String? = null,
    val updatedAt: Long? = null,
) {
    val id: String get() = member
}

/** Reply of `GET /family/visibility`: list form, single form, plus `monitoring_enabled`. */
data class FamilyVisibilityResponse(
    val settings: List<FamilyVisibilitySetting>,
    val monitoringEnabled: Boolean? = null,
)

/** Stored values the box confirms after `PUT /family/visibility`: `{member_pubkey, level, monitored}`. */
data class FamilyVisibilityWriteResult(
    val memberPubkey: String,
    val level: VisibilityLevel,
    val monitored: Boolean,
)

/**
 * What a visibility surface should show for one kid. `liveLevel`
 * compensates for the single-row GET, which does not fold the kid's
 * monitored flag in: `(monitoringEnabled && monitored) ? effective : none`.
 */
data class FamilyVisibilityPresentation(
    val storedLevel: VisibilityLevel,
    val effectiveLevel: VisibilityLevel,
    val monitored: Boolean,
    val monitoringEnabled: Boolean,
) {
    val isDormant: Boolean get() = !monitoringEnabled
    val liveLevel: VisibilityLevel get() = if (monitoringEnabled && monitored) effectiveLevel else VisibilityLevel.NONE
    val showsStoredButInactive: Boolean get() = monitoringEnabled && !monitored && storedLevel != VisibilityLevel.NONE

    /** The note this presentation shows, if any (dormant wins over switch-off). */
    val note: String?
        get() = when {
            isDormant -> dormantNote
            showsStoredButInactive -> switchOffNote
            else -> null
        }

    companion object {
        const val dormantNote: String =
            "Household monitoring is off. These settings are saved but dormant until the founder turns it on."
        const val switchOffNote: String =
            "Saved but not active — the Monitored switch is off, so nothing is shared."
        /** Full access, as the kid reads it on their own page. */
        const val fullForKidNote: String =
            "Parents can read your chats, one-on-one chats too. A chat they can read says so above the message box."
        /** Full access, as the parent who set it reads it. */
        const val fullForParentNote: String =
            "Parents can read this kid's chats from now on, one-on-one chats too. Everyone in those one-on-one chats is told."
    }
}

/** What a visibility surface shows for each member. */
object FamilyPermissions {
    fun setting(forMember: String, inSettings: List<FamilyVisibilitySetting>): FamilyVisibilitySetting? =
        inSettings.firstOrNull { it.member.equals(forMember, ignoreCase = true) }

    /** A kid with no stored row reads as level none, monitored false (the box's default). */
    fun presentation(
        forMember: String, inSettings: List<FamilyVisibilitySetting>, monitoringEnabled: Boolean,
    ): FamilyVisibilityPresentation {
        val row = setting(forMember, inSettings)
        return FamilyVisibilityPresentation(
            storedLevel = row?.level ?: VisibilityLevel.NONE,
            effectiveLevel = row?.effectiveLevel ?: VisibilityLevel.NONE,
            monitored = row?.monitored ?: false,
            monitoringEnabled = monitoringEnabled,
        )
    }
}

/** Pure monitoring logic (iOS MonitoringLogic equivalents). */
object MonitoringLogic {
    /** Index-fetch limit for `GET /monitoring/messages`. */
    const val searchIndexLimit: Int = 500

    /** Page size for `GET /monitoring/thread`. */
    const val threadPageLimit: Int = 100

    /** Newest record per chat from the newest-first feed (first seen per chat wins; a record in no chat is skipped). */
    fun newestRecordByChat(feed: List<MonitoringRecord>): Map<MonitoringChat, MonitoringRecord> {
        val result = LinkedHashMap<MonitoringChat, MonitoringRecord>()
        for (record in feed) {
            val chat = record.chat ?: continue
            if (!result.containsKey(chat)) result[chat] = record
        }
        return result
    }

    /**
     * The chat a flag is about. One on a one-on-one message names no
     * group; its record says whose chat it is, or its sender does when
     * that is not the kid.
     */
    fun chatFor(flag: MonitoringFlag, feed: List<MonitoringRecord>): MonitoringChat? {
        flag.groupId?.takeIf { it.isNotEmpty() }?.let { return MonitoringChat.Group(it) }
        targetRecord(flag, feed)?.chat?.let { return it }
        return flag.senderMember?.takeIf { it != flag.childMember }?.let { MonitoringChat.Direct(it) }
    }

    /** Why a message shows without its words. */
    const val unopenedNote: String =
        "This message can't be opened. It was sent before monitoring was on, or from an app that needs an update."

    /** The same, for a chat with someone from another family. */
    const val unopenedNeighborNote: String =
        "Chats with people from other families can't be opened here."

    /** Finds a flag's target record by `message_id` equality; nil when the flag cannot be jump-matched. */
    fun targetRecord(flag: MonitoringFlag, records: List<MonitoringRecord>): MonitoringRecord? {
        if (!flag.canJumpToMessage) return null
        return records.firstOrNull { it.messageId == flag.messageId.stringValue }
    }

    /** Case-insensitive substring search over decrypted texts (`texts` maps record row id -> text). */
    fun search(query: String, feed: List<MonitoringRecord>, texts: Map<Long, String>): List<MonitoringRecord> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return feed.filter { record ->
            texts[record.id]?.lowercase()?.contains(needle) == true
        }
    }

    /** Whether previews/snippets may be shown at a level. */
    fun showsContents(level: MonitoringLevel): Boolean = level == VisibilityLevel.FULL
}

/** Decoders + envelope conversion + PUT body, in the Chores.kt house style (no JSON library). */
object Monitoring {
    private fun extractNestedObject(json: String, key: String): String? {
        val needle = "\"$key\""
        val idx = json.indexOf(needle)
        if (idx < 0) return null
        // The key's own value, or none when that is not an object.
        val start = json.indexOfFirstFrom(idx + needle.length) { !it.isWhitespace() && it != ':' }
        if (start < 0 || json[start] != '{') return null
        var depth = 0; var inStr = false; var esc = false
        var i = start
        while (i < json.length) {
            val c = json[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) return json.substring(start, i + 1) }
                }
            }
            i++
        }
        return null
    }

    private fun String.indexOfFirstFrom(from: Int, matches: (Char) -> Boolean): Int {
        for (i in from until length) if (matches(this[i])) return i
        return -1
    }

    /** Flexible id: JSON number -> Number, JSON string -> Text, null/missing -> empty Text. */
    fun parseFlexibleID(json: String, key: String): FlexibleID {
        val needle = "\"$key\""
        var idx = json.indexOf(needle)
        while (idx >= 0) {
            val after = json.substring(idx + needle.length).trimStart()
            if (after.startsWith(":")) break
            idx = json.indexOf(needle, idx + needle.length)
        }
        if (idx < 0) return FlexibleID.Text("")
        val colon = json.indexOf(':', idx + needle.length)
        if (colon < 0) return FlexibleID.Text("")
        val rest = json.substring(colon + 1).trimStart()
        return when {
            rest.startsWith("\"") -> FlexibleID.Text(NodeClient.extractJsonString(json, key) ?: "")
            rest.startsWith("null") -> FlexibleID.Text("")
            else -> {
                val num = rest.takeWhile { it.isDigit() || it == '-' }
                val parsed = num.toLongOrNull()
                if (parsed != null) FlexibleID.Number(parsed) else FlexibleID.Text("")
            }
        }
    }

    fun parseConversation(obj: String): MonitoringConversation? {
        val groupId = NodeClient.extractJsonString(obj, "group_id") ?: return null
        return MonitoringConversation(
            groupId = groupId,
            kind = MonitoringConversation.Kind.fromWire(NodeClient.extractJsonString(obj, "kind") ?: "dm"),
            counterparties = NodeClient.extractJsonStringArrayGeneric(obj, "counterparties"),
            lastActivity = NodeClient.extractJsonLong(obj, "last_activity") ?: 0L,
            messageCount = (NodeClient.extractJsonLong(obj, "message_count") ?: 0L).toInt(),
        )
    }

    private fun parseDirectChat(obj: String): MonitoringChatRow? {
        val with = NodeClient.extractJsonString(obj, "with") ?: return null
        return MonitoringChatRow(
            chat = MonitoringChat.Direct(with), people = listOf(with),
            lastActivity = NodeClient.extractJsonLong(obj, "last_activity") ?: 0L,
            messageCount = (NodeClient.extractJsonLong(obj, "message_count") ?: 0L).toInt(),
        )
    }

    fun parseConversationsResponse(json: String): MonitoringConversationsResponse =
        MonitoringConversationsResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            conversations = NodeClient.extractJsonObjects(json, "conversations").mapNotNull { parseConversation(it) },
            direct = NodeClient.extractJsonObjects(json, "direct").mapNotNull { parseDirectChat(it) },
        )

    fun parseEnvelope(obj: String): MonitoringEnvelope {
        val envText = extractNestedObject(obj, "envelope") ?: obj
        return MonitoringEnvelope(
            version = (NodeClient.extractJsonLong(envText, "version") ?: 1L).toInt(),
            timestamp = NodeClient.extractJsonLong(envText, "timestamp") ?: 0L,
            senderPubkey = NodeClient.extractJsonString(envText, "sender_pubkey") ?: "",
            recipientsPubkey = NodeClient.extractJsonStringArrayGeneric(envText, "recipients_pubkey"),
            groupId = NodeClient.extractJsonString(envText, "group_id"),
            payloadNonce = NodeClient.extractJsonString(envText, "payload_nonce") ?: "",
            ephemeralPubkey = NodeClient.extractJsonString(envText, "ephemeral_pubkey") ?: "",
            payloadCiphertext = NodeClient.extractJsonString(envText, "payload_ciphertext") ?: "",
            keywraps = NodeClient.extractJsonObjects(envText, "keywraps").map { wrap ->
                MonitoringEnvelope.Keywrap(
                    recipientPubkey = NodeClient.extractJsonString(wrap, "recipient_pubkey") ?: "",
                    keyNonce = NodeClient.extractJsonString(wrap, "key_nonce") ?: "",
                    wrappedKey = NodeClient.extractJsonString(wrap, "wrapped_key") ?: "",
                )
            },
            signature = NodeClient.extractJsonString(envText, "signature") ?: "",
            sessionId = NodeClient.extractJsonString(envText, "session_id"),
            messageIndex = NodeClient.extractJsonLong(envText, "message_index") ?: 0L,
        )
    }

    fun parseRecord(obj: String): MonitoringRecord? {
        val id = NodeClient.extractJsonLong(obj, "id") ?: return null
        return MonitoringRecord(
            id = id,
            messageId = NodeClient.extractJsonString(obj, "message_id") ?: "",
            groupId = NodeClient.extractJsonString(obj, "group_id"),
            senderMemberPubkey = NodeClient.extractJsonString(obj, "sender_member_pubkey") ?: "",
            senderDevicePubkey = NodeClient.extractJsonString(obj, "sender_device_pubkey"),
            timestamp = NodeClient.extractJsonLong(obj, "timestamp") ?: 0L,
            envelope = parseEnvelope(obj),
            withHex = NodeClient.extractJsonString(obj, "with"),
            readerCopy = extractNestedObject(obj, "reader_copy")?.let { copy ->
                val nonce = NodeClient.extractJsonString(copy, "key_nonce")
                val key = NodeClient.extractJsonString(copy, "wrapped_key")
                if (nonce != null && key != null) MonitoringRecord.ReaderCopy(nonce, key) else null
            },
        )
    }

    fun parseThreadResponse(json: String): MonitoringThreadResponse =
        MonitoringThreadResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            messages = NodeClient.extractJsonObjects(json, "messages").mapNotNull { parseRecord(it) },
        )

    fun parseMessagesResponse(json: String): MonitoringMessagesResponse =
        MonitoringMessagesResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            messages = NodeClient.extractJsonObjects(json, "messages").mapNotNull { parseRecord(it) },
        )

    fun parseFlag(obj: String): MonitoringFlag? {
        val child = NodeClient.extractJsonString(obj, "child_member") ?: return null
        return MonitoringFlag(
            flagId = parseFlexibleID(obj, "flag_id"),
            childMember = child,
            groupId = NodeClient.extractJsonString(obj, "group_id"),
            messageId = parseFlexibleID(obj, "message_id"),
            senderMember = NodeClient.extractJsonString(obj, "sender_member"),
            category = NodeClient.extractJsonString(obj, "category") ?: "",
            score = NodeClient.extractJsonDouble(obj, "score") ?: 0.0,
            createdAt = NodeClient.extractJsonLong(obj, "created_at") ?: 0L,
        )
    }

    fun parseFlagsResponse(json: String): MonitoringFlagsResponse =
        MonitoringFlagsResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            flags = NodeClient.extractJsonObjects(json, "flags").mapNotNull { parseFlag(it) },
        )

    fun parseVisibilitySetting(obj: String): FamilyVisibilitySetting? {
        val member = NodeClient.extractJsonString(obj, "member_pubkey") ?: return null
        val level = VisibilityLevel.fromWire(NodeClient.extractJsonString(obj, "level") ?: "none")
        return FamilyVisibilitySetting(
            member = member,
            level = level,
            effectiveLevel = NodeClient.extractJsonString(obj, "effective_level")
                ?.let { VisibilityLevel.fromWire(it) } ?: level,
            monitored = NodeClient.extractJsonBool(obj, "monitored") ?: false,
            setBy = NodeClient.extractJsonString(obj, "set_by"),
            updatedAt = NodeClient.extractJsonLong(obj, "updated_at"),
        )
    }

    /** Both GET shapes: list (`{"visibility":[...]}`) and single (`{"member_pubkey":...}`). */
    fun parseFamilyVisibilityResponse(json: String): FamilyVisibilityResponse {
        val monitoringEnabled = NodeClient.extractJsonBool(json, "monitoring_enabled")
        val listed = NodeClient.extractJsonObjects(json, "visibility")
        if (listed.isNotEmpty() || json.contains("\"visibility\"")) {
            return FamilyVisibilityResponse(
                settings = listed.mapNotNull { parseVisibilitySetting(it) },
                monitoringEnabled = monitoringEnabled,
            )
        }
        val single = parseVisibilitySetting(json)
        return FamilyVisibilityResponse(
            settings = if (single != null) listOf(single) else emptyList(),
            monitoringEnabled = monitoringEnabled,
        )
    }

    fun parseVisibilityWriteResult(json: String): FamilyVisibilityWriteResult =
        FamilyVisibilityWriteResult(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            monitored = NodeClient.extractJsonBool(json, "monitored") ?: false,
        )

    /**
     * Body for `PUT /family/visibility`. `level` is required on every
     * PUT (no partial update); `monitored` rides only when non-null, so
     * a switch flip carries the current level and a level change omits it.
     */
    fun familyVisibilityPutBody(memberHex: String, level: VisibilityLevel, monitored: Boolean?): String =
        buildString {
            append("{")
            append("\"member_pubkey\":\"${memberHex.trim().lowercase()}\",")
            append("\"level\":\"${level.wire}\"")
            if (monitored != null) append(",\"monitored\":$monitored")
            append("}")
        }

    /** Rebuilds the existing `TinyMessage` wire type so decryption reuses the normal chat path. */
    fun envelopeToMessage(envelope: MonitoringEnvelope): TinyMessage {
        val header = MessageHeader(
            version = envelope.version,
            timestamp = envelope.timestamp,
            senderPubkey = Hex.decode(envelope.senderPubkey),
            recipientsPubkey = envelope.recipientsPubkey.map { Hex.decode(it) },
            groupId = envelope.groupId?.let { Hex.decode(it) } ?: ByteArray(0),
        )
        return TinyMessage(
            header = header,
            payloadNonce = Hex.decode(envelope.payloadNonce),
            ephemeralPubkey = Hex.decode(envelope.ephemeralPubkey),
            payloadCiphertext = Hex.decode(envelope.payloadCiphertext),
            keywraps = envelope.keywraps.map {
                MessageRecipientKeyWrap(Hex.decode(it.recipientPubkey), Hex.decode(it.keyNonce), Hex.decode(it.wrappedKey))
            },
            signature = Hex.decode(envelope.signature),
            sessionId = envelope.sessionId?.let { Hex.decode(it) } ?: ByteArray(0),
            messageIndex = envelope.messageIndex,
        )
    }

    /** Convenience: a record's envelope as a `TinyMessage` (iOS makeMessage equivalent). */
    fun recordToMessage(record: MonitoringRecord): TinyMessage = envelopeToMessage(record.envelope)

    /**
     * Opens a one-on-one record for the parent [me]: with the copy made
     * for them, or, in their own chat with the kid, with the key they
     * have. All fields null when neither opens it.
     */
    fun openDirect(record: MonitoringRecord, me: Identity): Chat.DecodedDirect {
        val message = recordToMessage(record)
        val copy = record.readerCopy ?: return Chat.decodeDirect(message, me)
        val wrap = MessageRecipientKeyWrap(me.memberPubkey, Hex.decode(copy.keyNonce), Hex.decode(copy.wrappedKey))
        return Chat.decodeDirect(message.copy(keywraps = listOf(wrap)), me)
    }
}
