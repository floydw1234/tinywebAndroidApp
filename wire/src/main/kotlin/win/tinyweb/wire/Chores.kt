package win.tinyweb.wire

/**
 * Chore chart (content types 181/182), mirroring the iPhone's
 * `Chores.swift`: the JSON record is carried in the clear and
 * the envelope is signed by the DEVICE key — the same shape as
 * iOS photo comments / Android EventRsvps, NOT Android reactions.
 */

/** How a chore repeats, as the box spells it ("none"|"daily"|"weekly"). */
enum class ChoreRepeat(val wire: String) {
    NONE("none"), DAILY("daily"), WEEKLY("weekly");

    /** Chart wording ("every day"); null hides the repeat line. */
    val chartLabel: String?
        get() = when (this) {
            NONE -> null
            DAILY -> "every day"
            WEEKLY -> "every week"
        }

    /** Composer wording for the repeat picker. */
    val pickerLabel: String
        get() = when (this) {
            NONE -> "Just once"
            DAILY -> "Every day"
            WEEKLY -> "Every week"
        }

    companion object {
        /** An unrecognized value reads as NONE so the chart never invents a schedule. */
        fun fromWire(value: String): ChoreRepeat =
            entries.firstOrNull { it.wire == value } ?: NONE
    }
}

/** One chore-chart update action, spelled exactly as the box expects in the type-182 payload. */
enum class ChoreUpdateAction(val wire: String) {
    MARK_DONE("mark_done"), CONFIRM("confirm"), REOPEN("reopen"), DELETE("delete"),
}

/** JSON payload inside a chore-definition envelope (181): exactly `title` + `kid` + `repeat`. */
data class ChoreDefinitionPayload(val title: String, val kid: String, val repeat: String)

/** JSON payload inside a chore-update envelope (182): exactly `chore` (decimal STRING) + `action`. */
data class ChoreUpdatePayload(val chore: String, val action: String)

/** One chore as `GET /chores` returns it; `chore_id` is a STRING in the reply too. */
data class NodeChore(
    val choreId: String,
    val title: String,
    val kidPubkey: String,
    val repeatValue: String,
    val state: String,
    val createdAt: Long = 0L,
    val creatorPubkey: String = "",
) {
    val id: String get() = choreId
    val repeatKind: ChoreRepeat get() = ChoreRepeat.fromWire(repeatValue)

    /** State in plain words for the chart. */
    val stateLabel: String
        get() = when (state) {
            "awaiting_confirmation" -> "waiting for a parent to check"
            "done" -> "done"
            else -> "to do"
        }
}

/** One member and their role, from `GET /family/roles` (`members` rows). */
data class NodeFamilyRole(
    val memberHex: String,
    val role: String,
    /** `membership_kind` on the box: `resident` or `helper`. */
    val membershipKind: String = "resident",
    /** `fledgling_sponsor_member_pubkey`; only fledgling rows carry it (null otherwise). */
    val sponsorHex: String? = null,
    /** `remote_added`: the member joined through a remote invite. */
    val remoteAdded: Boolean = false,
    /** `remote_cleared_at`: when a remote-added mark was cleared; null while it stands. */
    val remoteClearedAt: Long? = null,
) {
    /** Parents are founders and super users — the box's `is_household_parent` rule. */
    val isParent: Boolean get() = role == "founder" || role == "super_user"

    /** Helpers hold admin standing without a founder/super_user role (box `member_is_helper`). */
    val isHelper: Boolean get() = membershipKind == "helper"
}

object Chores {
    /**
     * JSON string escaping per RFC 8259: quote, backslash, the short
     * forms (\b \f \n \r \t), and every other control character
     * below 0x20 as \u00XX. The box parses the 181 payload with
     * serde_json (chores.rs `parse_chore_definition_payload`), which
     * rejects raw control characters inside a string.
     */
    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c.code < 0x20) {
                    append("\\u")
                    append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
    }

    /** Canonical JSON bytes for a definition payload (sorted keys: kid, repeat, title). */
    fun encodeDefinitionPayload(title: String, kidPubkeyHex: String, repeat: ChoreRepeat): ByteArray {
        val kid = kidPubkeyHex.trim().lowercase()
        return "{\"kid\":\"${esc(kid)}\",\"repeat\":\"${esc(repeat.wire)}\",\"title\":\"${esc(title)}\"}"
            .toByteArray(Charsets.UTF_8)
    }

    fun decodeDefinitionPayload(bytes: ByteArray): ChoreDefinitionPayload {
        val text = String(bytes, Charsets.UTF_8)
        val title = NodeClient.extractJsonString(text, "title")
            ?: throw IllegalArgumentException("Chore definition is missing its title.")
        val kid = NodeClient.extractJsonString(text, "kid")
            ?: throw IllegalArgumentException("Chore definition is missing its kid.")
        val repeat = NodeClient.extractJsonString(text, "repeat")
            ?: throw IllegalArgumentException("Chore definition is missing its repeat.")
        return ChoreDefinitionPayload(title, kid, repeat)
    }

    /** Canonical JSON bytes for an update payload (sorted keys: action, chore). Chore id stays a STRING. */
    fun encodeUpdatePayload(choreId: String, action: ChoreUpdateAction): ByteArray =
        "{\"action\":\"${esc(action.wire)}\",\"chore\":\"${esc(choreId)}\"}"
            .toByteArray(Charsets.UTF_8)

    fun decodeUpdatePayload(bytes: ByteArray): ChoreUpdatePayload {
        val text = String(bytes, Charsets.UTF_8)
        val chore = NodeClient.extractJsonString(text, "chore")
            ?: throw IllegalArgumentException("Chore update is missing its chore.")
        val action = NodeClient.extractJsonString(text, "action")
            ?: throw IllegalArgumentException("Chore update is missing its action.")
        return ChoreUpdatePayload(chore, action)
    }

    /**
     * Clear-JSON envelope signed by the device key: no recipients,
     * no group, no keywraps, zero nonce, and no inner record
     * signature (the box rejects one for types 181/182).
     */
    fun buildDefinitionEnvelope(actor: Identity, title: String, kidPubkeyHex: String, repeat: ChoreRepeat, now: Long): Envelope {
        val payload = encodeDefinitionPayload(title, kidPubkeyHex, repeat)
        val header = EnvelopeHeader(1, ContentTypes.CHORE_DEFINITION, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun buildUpdateEnvelope(actor: Identity, choreId: String, action: ChoreUpdateAction, now: Long): Envelope {
        val payload = encodeUpdatePayload(choreId, action)
        val header = EnvelopeHeader(1, ContentTypes.CHORE_UPDATE, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** The JSON payload inside a chore-definition envelope built locally. */
    fun definitionPayloadInEnvelope(envelope: Envelope): ChoreDefinitionPayload =
        decodeDefinitionPayload(envelope.payloadCiphertext)

    /** The JSON payload inside a chore-update envelope built locally. */
    fun updatePayloadInEnvelope(envelope: Envelope): ChoreUpdatePayload =
        decodeUpdatePayload(envelope.payloadCiphertext)

    /** True when this phone belongs to the kid a chore is assigned to. */
    fun isMyChore(chore: NodeChore, myMemberHex: String?): Boolean {
        if (myMemberHex.isNullOrBlank()) return false
        return myMemberHex.lowercase() == chore.kidPubkey.lowercase()
    }

    /** True when [myMemberHex] is a household parent in the box's flat roles. */
    fun isParent(myMemberHex: String?, roles: List<NodeFamilyRole>): Boolean {
        if (myMemberHex.isNullOrBlank()) return false
        val key = myMemberHex.lowercase()
        return roles.firstOrNull { it.memberHex.lowercase() == key }?.isParent == true
    }
}
