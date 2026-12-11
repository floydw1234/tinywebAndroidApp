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

/** Reply of `GET /monitoring/conversations`. */
data class MonitoringConversationsResponse(
    val memberPubkey: String,
    val level: MonitoringLevel,
    val conversations: List<MonitoringConversation>,
)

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
)

/** Reply of `GET /monitoring/thread`. */
data class MonitoringThreadResponse(
    val memberPubkey: String,
    val groupId: String,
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
        // iOS name: storedButInactiveNote.
        const val switchOffNote: String =
            "Saved but not active — the Monitored switch is off, so nothing is shared."
        const val storedButInactiveNote: String = switchOffNote
    }
}

/** Who may do what for visibility, mirroring the box's own enforcement (iOS FamilyPermissions). */
object FamilyPermissions {
    fun isAdminRole(role: String?): Boolean = role == "founder" || role == "super_user"

    /** Admins only, and only for `user` (kid) targets — the box rejects every other role. */
    fun canChangeVisibility(viewerRole: String?, targetRole: String): Boolean =
        isAdminRole(viewerRole) && targetRole == "user"

    fun canChangeVisibility(viewerRole: String?, target: NodeFamilyRole): Boolean =
        canChangeVisibility(viewerRole, target.role)

    /** Kid (`user`) members only; other roles get no row, not even a disabled one. */
    fun showsMonitoringControls(targetRole: String): Boolean = targetRole == "user"

    fun showsMonitoringControls(target: NodeFamilyRole): Boolean = showsMonitoringControls(target.role)

    /**
     * Roles the viewer may assign at all (iOS `assignableRoles`): the
     * founder may use the whole picker; a super user may only make
     * Members and Fledglings; everyone else may assign nothing. The
     * founder role itself is never assignable from the picker.
     */
    fun assignableRoles(viewerRole: String?): List<String> = when (viewerRole) {
        "founder" -> listOf("super_user", "user", "fledgling")
        "super_user" -> listOf("user", "fledgling")
        else -> emptyList()
    }

    /**
     * Whether tapping this member may open their detail sheet (iOS
     * `canManage`): nobody manages themselves, and nobody manages
     * the founder. A super user manages non-admins only.
     */
    fun canManage(viewerRole: String?, viewerMember: String?, target: NodeFamilyRole): Boolean {
        if (viewerRole == null || viewerMember.isNullOrBlank()) return false
        if (target.memberHex.equals(viewerMember, ignoreCase = true)) return false
        if (target.role == "founder") return false
        return when (viewerRole) {
            "founder" -> true
            "super_user" -> target.role == "user" || target.role == "fledgling"
            else -> false
        }
    }

    /**
     * Whether the viewer may remove this member (iOS `canRemove`):
     * the founder can never be removed and nobody removes
     * themselves; admins may remove fledglings, and only the
     * founder removes Members and Super users.
     */
    fun canRemove(viewerRole: String?, viewerMember: String?, target: NodeFamilyRole): Boolean {
        if (target.role == "founder") return false
        if (!viewerMember.isNullOrBlank() && target.memberHex.equals(viewerMember, ignoreCase = true)) return false
        return when (viewerRole) {
            "founder" -> true
            "super_user" -> target.role == "fledgling"
            else -> false
        }
    }

    /** Only the founder may change household monitoring (iOS `canChangeMonitoring`). */
    fun canChangeMonitoring(viewerRole: String?): Boolean = viewerRole == "founder"

    /**
     * Settled revoke rule: only the founder may revoke a device, and
     * the founder is never a target (so there is no self-revoke for
     * anyone, and no super-user or parent revoke). Only active
     * devices are offered; an already-revoked device needs no action.
     */
    fun canRevokeDevice(viewerRole: String?, viewerMember: String?, target: NodeFamilyRole, device: NodeDevice): Boolean {
        if (target.role == "founder") return false
        return canRevokeDeviceMember(viewerRole, viewerMember, target.memberHex, viewerMember, device)
    }

    /** Member-hex form of [canRevokeDevice] for household device lists, where the founder is known by hex. */
    fun canRevokeDeviceMember(
        viewerRole: String?, viewerMember: String?,
        targetMemberHex: String, founderMemberHex: String?, device: NodeDevice,
    ): Boolean {
        if (viewerRole != "founder") return false
        if (viewerMember.isNullOrBlank()) return false
        if (!founderMemberHex.isNullOrBlank() && targetMemberHex.equals(founderMemberHex, ignoreCase = true)) return false
        if (targetMemberHex.equals(viewerMember, ignoreCase = true)) return false
        return device.isActive
    }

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

    /** Conversations sorted client-side by `last_activity` descending (server does not guarantee order). */
    fun sortedConversations(conversations: List<MonitoringConversation>): List<MonitoringConversation> =
        conversations.sortedByDescending { it.lastActivity }

    /** Newest record per conversation from the newest-first feed (first seen per group wins; null group skipped). */
    fun newestRecordByGroup(feed: List<MonitoringRecord>): Map<String, MonitoringRecord> {
        val result = LinkedHashMap<String, MonitoringRecord>()
        for (record in feed) {
            val groupId = record.groupId ?: continue
            if (!result.containsKey(groupId)) result[groupId] = record
        }
        return result
    }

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
        val start = json.indexOf('{', idx)
        if (start < 0) return null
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

    fun parseConversationsResponse(json: String): MonitoringConversationsResponse =
        MonitoringConversationsResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            level = VisibilityLevel.fromWire(NodeClient.extractJsonString(json, "level") ?: "none"),
            conversations = NodeClient.extractJsonObjects(json, "conversations").mapNotNull { parseConversation(it) },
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
        )
    }

    fun parseThreadResponse(json: String): MonitoringThreadResponse =
        MonitoringThreadResponse(
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
            groupId = NodeClient.extractJsonString(json, "group_id") ?: "",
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
}
