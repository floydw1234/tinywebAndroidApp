package win.tinyweb.wire

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Remote invites (link + 3 words), mirroring the iPhone's
 * `RemoteInvite.swift` and the box handlers in api.rs
 * (`handle_remote_invite_issue/get/cancel`, `handle_remote_redeem`,
 * `handle_family_remote_add_get/put`). Field names are the box's
 * exact names; no fallback keys are accepted.
 *
 * A link is `https://<box>/join#<invite id>` (Will, Dec 26): it names
 * the box and the invite, nothing else. The 3 words never travel in it;
 * only the box can check them, and it allows 5 tries. The box stores only
 * the verifier hash of the word key, never the words or the word key.
 * Older links (`<box>#/remote/<id>/<sealed>`) still read when pasted; the
 * sealed part is not needed to join.
 */

/** Kind on the wire: `resident` (byte 0) or `helper` (byte 1). */
enum class RemoteInviteKind(val wire: String, val displayName: String) {
    RESIDENT("resident", "Resident"),
    HELPER("helper", "Helper");

    companion object {
        fun fromWire(value: String?): RemoteInviteKind? =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
    }
}

/** Sealed payload (v=2) carried in the link, exactly the wire keys. */
data class RemoteSealedPayload(
    val v: Int = 2,
    val inviteId: String,
    val householdId: String,
    val role: String,
    val membershipKind: String,
    val sponsor: String,
    val issuer: String,
    val expiresAt: Long,
    val signature: String,
)

/** One parsed invite link: the box it names (without `/join`) and the invite id. */
data class RemoteInviteLink(
    val nodeBase: String?,
    val inviteId: String,
)

/** `GET|PUT /family/remote-add` reply: `{enabled, set_by, updated_at}`. */
data class RemoteAddState(
    val enabled: Boolean,
    val setBy: String? = null,
    val updatedAt: Long = 0L,
    val can: Capabilities = Capabilities.NONE,
)

/** One invite as `remote_invite_json` sends it (issue reply and the status wrapper's `invite`). */
data class RemoteInviteRecord(
    val inviteId: String,
    val issuer: String? = null,
    val role: String? = null,
    val sponsor: String? = null,
    val membershipKind: String? = null,
    val householdId: String? = null,
    val expiresAt: Long? = null,
    val createdAt: Long? = null,
    val signature: String? = null,
    val sealedPayload: String? = null,
    val failedAttempts: Int = 0,
    val failedAttemptsMax: Int = 5,
    val status: String? = null,
    val usedAt: Long? = null,
)

/** `GET /enroll/remote-invite` reply: `{invite, remote_add_enabled, remote_used_last_24h, remote_per_day_max, household_id}`. */
data class RemoteInviteStatus(
    val invite: RemoteInviteRecord? = null,
    val remoteAddEnabled: Boolean = false,
    val remoteUsedLast24h: Int = 0,
    val remotePerDayMax: Int = 3,
    val householdId: String? = null,
) {
    val hasInvite: Boolean get() = invite != null
}

/** `POST /enroll/remote-invite/cancel` reply: `{status, invite_id}`. */
data class RemoteInviteCancelResult(
    val status: String,
    val inviteId: String,
)

/** `POST /enroll/remote-redeem` reply (unsigned, joiner side). */
data class RemoteRedeemResult(
    val status: String? = null,
    val memberPubkey: String? = null,
    val devicePubkey: String? = null,
    val role: String? = null,
    val membershipKind: String? = null,
    val sponsor: String? = null,
    val householdId: String? = null,
    val remote: Boolean = false,
    val remoteAdded: Boolean = false,
    /** As in [EnrollStatusResult]. */
    val parentsReadChats: Boolean = false,
    /** The pin [NodeTlsPin] learned before the redeem POST (published fingerprint or trusted leaf) — never a reply hash. */
    val tlsCertSha256: String? = null,
) {
    val isEnrolled: Boolean get() = status == "enrolled"
}

/** Everything the founder needs after preparing one invite locally. */
data class PreparedRemoteInvite(
    val inviteIdHex: String,
    val words: List<String>,
    val expiresAt: Long,
    val sealedPayload: String,
    val link: String,
    val body: String,
    val record: RemoteInviteRecord,
)

object RemoteInviteWords {
    private var cachedList: List<String>? = null

    /** Embedded 816 plain, everyday words (resource `remote-words.txt`, same file as the iPhone). */
    val wordList: List<String>
        get() {
            cachedList?.let { return it }
            val loaded = loadWordList()
            cachedList = loaded
            return loaded
        }

    internal fun loadWordList(): List<String> {
        val stream = RemoteInviteWords::class.java.getResourceAsStream("/remote-words.txt") ?: return emptyList()
        return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toList()
        }
    }

    /** Normalize: capitals, commas and extra spaces don't count; one space between words. */
    fun normalize(raw: String): String =
        raw.split(Regex("[\\s,]+")).map { it.lowercase() }.filter { it.isNotEmpty() }.joinToString(" ")

    /** The words in what was typed, as [normalize] reads them. */
    fun split(raw: String): List<String> = normalize(raw).split(' ').filter { it.isNotEmpty() }

    fun normalize(words: List<String>): String = normalize(words.joinToString(" "))

    /** Three random distinct words from the embedded list. */
    fun pickThree(random: SecureRandom = SecureRandom()): List<String> {
        val list = wordList
        if (list.size < 3) return emptyList()
        val picked = mutableListOf<String>()
        val seen = mutableSetOf<Int>()
        while (picked.size < 3) {
            val idx = random.nextInt(list.size)
            if (seen.add(idx)) picked.add(list[idx])
        }
        return picked
    }

    /** Deterministic pick for tests. */
    fun pick(from: List<String>, indices: List<Int>): List<String> =
        indices.mapNotNull { from.getOrNull(it) }
}

object RemoteInvite {
    const val INVITE_BYTE_COUNT: Int = 16
    const val EXPIRY_SECONDS: Long = 24 * 60 * 60L
    const val MAX_FAILED_ATTEMPTS: Int = 5

    fun isWellFormedInviteId(hex: String): Boolean {
        val t = hex.trim().lowercase()
        if (t.length != 32) return false
        return try { Hex.decode(t).size == 16 } catch (e: Exception) { false }
    }

    /** `word_key = SHA256("TWREMOTEWORDS1\0" || invite raw || normalized words UTF-8)` */
    fun wordKey(inviteId: ByteArray, normalizedWords: String): ByteArray {
        require(inviteId.size == 16)
        return Crypto.sha256(
            "TWREMOTEWORDS1\u0000".toByteArray(Charsets.UTF_8),
            inviteId,
            normalizedWords.toByteArray(Charsets.UTF_8),
        )
    }

    fun wordKey(inviteIdHex: String, words: List<String>): ByteArray {
        val invite = try { Hex.decode(inviteIdHex.trim().lowercase()) } catch (e: Exception) {
            throw IllegalArgumentException("Invalid invite id.")
        }
        require(invite.size == 16) { "Invalid invite id." }
        return wordKey(invite, RemoteInviteWords.normalize(words))
    }

    /** `verifier_hash = SHA256("TWREMOTEVERIFIER\0" || word_key)` */
    fun verifierHash(wordKey: ByteArray): ByteArray {
        require(wordKey.size == 32)
        return Crypto.sha256("TWREMOTEVERIFIER\u0000".toByteArray(Charsets.UTF_8), wordKey)
    }

    /** user/founder=0, super_user=1, fledgling=2 (identity.rs ENROLL_ROLE_BYTE_*). */
    fun roleByte(forRole: String): Int = EnrollApproval.roleByte(forRole).toInt()

    /** resident=0, helper=1 (identity.rs ENROLL_KIND_BYTE_*). */
    fun kindByte(forKind: String): Int = EnrollApproval.kindByte(forKind).toInt()

    /**
     * Founder digest signed with the MEMBER key:
     * `SHA256("TWREMOTEINVITE2\0" || invite raw || role_byte || sponsor raw || kind_byte || SHA256(household UTF-8) || expires u64 LE || verifier raw)`
     */
    fun founderDigest(
        inviteId: ByteArray, role: String, sponsorPubkey: ByteArray,
        kind: String, householdId: String, expiresAt: Long, verifierHash: ByteArray,
    ): ByteArray {
        require(inviteId.size == 16) { "Invalid invite id." }
        require(sponsorPubkey.size == 32) { "Invalid sponsor." }
        require(verifierHash.size == 32) { "Invalid word key." }
        require(householdId.isNotEmpty()) { "Invalid household." }
        return Crypto.sha256(
            "TWREMOTEINVITE2\u0000".toByteArray(Charsets.UTF_8),
            inviteId,
            byteArrayOf(roleByte(forRole = role).toByte()),
            sponsorPubkey,
            byteArrayOf(kindByte(forKind = kind).toByte()),
            Crypto.sha256(householdId.toByteArray(Charsets.UTF_8)),
            Digests.u64leBytes(expiresAt),
            verifierHash,
        )
    }

    // -- AES-GCM seal (wire: IV(12) || ct || tag(16), base64url no padding) --

    fun seal(payload: RemoteSealedPayload, wordKey: ByteArray, iv: ByteArray? = null): String =
        sealJson(encodeSealedPayload(payload), wordKey, iv)

    internal fun sealJson(payloadJson: String, wordKey: ByteArray, iv: ByteArray? = null): String {
        require(wordKey.size == 32) { "Invalid word key." }
        val nonce = iv ?: Crypto.randomBytes(12)
        require(nonce.size == 12) { "Seal failed." }
        val json = payloadJson.toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wordKey, "AES"), GCMParameterSpec(128, nonce))
        val ctAndTag = cipher.doFinal(json)
        return base64UrlEncode(nonce + ctAndTag)
    }

    fun unseal(sealedPayload: String, wordKey: ByteArray): RemoteSealedPayload =
        parseSealedPayload(unsealJson(sealedPayload, wordKey))

    internal fun unsealJson(sealedPayload: String, wordKey: ByteArray): String {
        require(wordKey.size == 32) { "Invalid word key." }
        val wire = base64UrlDecode(sealedPayload) ?: throw IllegalArgumentException("Could not read this invite.")
        if (wire.size <= 12 + 16) throw IllegalArgumentException("Could not read this invite.")
        val nonce = wire.copyOfRange(0, 12)
        val ctAndTag = wire.copyOfRange(12, wire.size)
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wordKey, "AES"), GCMParameterSpec(128, nonce))
            cipher.doFinal(ctAndTag)
        } catch (e: Exception) {
            throw IllegalArgumentException("Could not read this invite with those words.")
        }
        return String(plain, Charsets.UTF_8)
    }

    fun base64UrlEncode(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    fun base64UrlDecode(value: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(value.trim())
    } catch (e: Exception) { null }

    /** Sealed payload JSON with exactly the wire keys. */
    fun encodeSealedPayload(p: RemoteSealedPayload): String = buildString {
        append("{")
        append("\"v\":${p.v},")
        append("\"invite_id\":\"${NodeClient.jsonEscapeValue(p.inviteId.trim().lowercase())}\",")
        append("\"household_id\":\"${NodeClient.jsonEscapeValue(p.householdId)}\",")
        append("\"role\":\"${NodeClient.jsonEscapeValue(p.role.trim().lowercase())}\",")
        append("\"membership_kind\":\"${NodeClient.jsonEscapeValue(p.membershipKind.trim().lowercase())}\",")
        append("\"sponsor\":\"${NodeClient.jsonEscapeValue(p.sponsor.trim().lowercase())}\",")
        append("\"issuer\":\"${NodeClient.jsonEscapeValue(p.issuer.trim().lowercase())}\",")
        append("\"expires_at\":${p.expiresAt},")
        append("\"signature\":\"${NodeClient.jsonEscapeValue(p.signature.trim().lowercase())}\"")
        append("}")
    }

    fun parseSealedPayload(json: String): RemoteSealedPayload {
        val inviteId = NodeClient.extractJsonString(json, "invite_id")
            ?: throw IllegalArgumentException("Invite is missing its invite_id.")
        val householdId = NodeClient.extractJsonString(json, "household_id")
            ?: throw IllegalArgumentException("Invite is missing its household_id.")
        val role = NodeClient.extractJsonString(json, "role")
            ?: throw IllegalArgumentException("Invite is missing its role.")
        val kind = NodeClient.extractJsonString(json, "membership_kind")
            ?: throw IllegalArgumentException("Invite is missing its membership_kind.")
        val sponsor = NodeClient.extractJsonString(json, "sponsor")
            ?: throw IllegalArgumentException("Invite is missing its sponsor.")
        val issuer = NodeClient.extractJsonString(json, "issuer")
            ?: throw IllegalArgumentException("Invite is missing its issuer.")
        val expiresAt = NodeClient.extractJsonLong(json, "expires_at")
            ?: throw IllegalArgumentException("Invite is missing its expires_at.")
        val signature = NodeClient.extractJsonString(json, "signature")
            ?: throw IllegalArgumentException("Invite is missing its signature.")
        return RemoteSealedPayload(
            v = NodeClient.extractJsonLong(json, "v")?.toInt() ?: 2,
            inviteId = inviteId, householdId = householdId, role = role,
            membershipKind = kind, sponsor = sponsor, issuer = issuer,
            expiresAt = expiresAt, signature = signature,
        )
    }

    // -- Bodies and parsers, field-for-field vs api.rs --

    /** Body for `PUT /family/remote-add`: exactly `{"enabled": <bool>}`. */
    fun remoteAddPutBody(enabled: Boolean): String = "{\"enabled\":$enabled}"

    /** `GET|PUT /family/remote-add` reply. */
    fun parseRemoteAdd(json: String): RemoteAddState = RemoteAddState(
        enabled = NodeClient.extractJsonBool(json, "enabled") ?: false,
        setBy = NodeClient.extractJsonString(json, "set_by"),
        updatedAt = NodeClient.extractJsonLong(json, "updated_at") ?: 0L,
        can = Capabilities.parse(json),
    )

    /**
     * Body for `POST /enroll/remote-invite`. `fledgling_sponsor_member_pubkey`
     * rides only for a fledgling invite; other roles are sponsored by the founder.
     */
    fun remoteInviteIssueBody(
        inviteIdHex: String, role: String, membershipKind: String,
        sponsorHex: String?, expiresAt: Long, signatureHex: String,
        householdId: String, verifierHashHex: String, sealedPayload: String,
    ): String = buildString {
        append("{")
        append("\"invite_id\":\"${inviteIdHex.trim().lowercase()}\"")
        append(",\"role\":\"${NodeClient.jsonEscapeValue(role.trim().lowercase())}\"")
        append(",\"membership_kind\":\"${NodeClient.jsonEscapeValue(membershipKind.trim().lowercase())}\"")
        if (role.trim().lowercase() == "fledgling" && !sponsorHex.isNullOrBlank()) {
            append(",\"fledgling_sponsor_member_pubkey\":\"${sponsorHex.trim().lowercase()}\"")
        }
        append(",\"expires_at\":$expiresAt")
        append(",\"signature\":\"${signatureHex.trim().lowercase()}\"")
        append(",\"household_id\":\"${NodeClient.jsonEscapeValue(householdId)}\"")
        append(",\"verifier_hash\":\"${verifierHashHex.trim().lowercase()}\"")
        append(",\"sealed_payload\":\"${NodeClient.jsonEscapeValue(sealedPayload)}\"")
        append("}")
    }

    /** Body for `POST /enroll/remote-invite/cancel`: exactly `{"invite_id": "<hex>"}`. */
    fun remoteInviteCancelBody(inviteIdHex: String): String =
        "{\"invite_id\":\"${inviteIdHex.trim().lowercase()}\"}"

    /** Body for `POST /enroll/remote-redeem` (unsigned). */
    fun remoteRedeemBody(
        inviteIdHex: String, wordKeyHex: String, memberHex: String,
        deviceHex: String, displayName: String, deviceCertHex: String,
    ): String = buildString {
        append("{")
        append("\"invite_id\":\"${inviteIdHex.trim().lowercase()}\",")
        append("\"word_key\":\"${wordKeyHex.trim().lowercase()}\",")
        append("\"member_pubkey\":\"${memberHex.trim().lowercase()}\",")
        append("\"device_pubkey\":\"${deviceHex.trim().lowercase()}\",")
        append("\"display_name\":\"${NodeClient.jsonEscapeValue(displayName.trim())}\",")
        append("\"device_cert\":\"${deviceCertHex.trim().lowercase()}\"")
        append("}")
    }

    /** One `remote_invite_json` object. */
    fun parseRemoteInviteRecord(json: String): RemoteInviteRecord? {
        val inviteId = NodeClient.extractJsonString(json, "invite_id") ?: return null
        return RemoteInviteRecord(
            inviteId = inviteId,
            issuer = NodeClient.extractJsonString(json, "issuer"),
            role = NodeClient.extractJsonString(json, "role"),
            sponsor = NodeClient.extractJsonString(json, "sponsor"),
            membershipKind = NodeClient.extractJsonString(json, "membership_kind"),
            householdId = NodeClient.extractJsonString(json, "household_id"),
            expiresAt = NodeClient.extractJsonLong(json, "expires_at"),
            createdAt = NodeClient.extractJsonLong(json, "created_at"),
            signature = NodeClient.extractJsonString(json, "signature"),
            sealedPayload = NodeClient.extractJsonString(json, "sealed_payload"),
            failedAttempts = (NodeClient.extractJsonLong(json, "failed_attempts") ?: 0L).toInt(),
            failedAttemptsMax = (NodeClient.extractJsonLong(json, "failed_attempts_max") ?: 5L).toInt(),
            status = NodeClient.extractJsonString(json, "status"),
            usedAt = NodeClient.extractJsonLong(json, "used_at"),
        )
    }

    /** The object text under [key], brace-matched; null when the value is not an object. */
    internal fun extractJsonObject(json: String, key: String): String? {
        val needle = "\"$key\""
        var idx = json.indexOf(needle)
        while (idx >= 0) {
            val after = json.substring(idx + needle.length).trimStart()
            if (after.startsWith(":")) break
            idx = json.indexOf(needle, idx + needle.length)
        }
        if (idx < 0) return null
        val start = json.indexOf('{', idx + needle.length)
        if (start < 0) return null
        // Require the brace to be this key's value (only whitespace/colon between).
        val between = json.substring(idx + needle.length, start).trim()
        if (between != ":") return null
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

    /** `GET /enroll/remote-invite` reply: the invite rides under `invite` (null when none). */
    fun parseRemoteInviteStatus(json: String): RemoteInviteStatus {
        val invite = extractJsonObject(json, "invite")?.let { parseRemoteInviteRecord(it) }
        return RemoteInviteStatus(
            invite = invite,
            remoteAddEnabled = NodeClient.extractJsonBool(json, "remote_add_enabled") ?: false,
            remoteUsedLast24h = (NodeClient.extractJsonLong(json, "remote_used_last_24h") ?: 0L).toInt(),
            remotePerDayMax = (NodeClient.extractJsonLong(json, "remote_per_day_max") ?: 3L).toInt(),
            householdId = NodeClient.extractJsonString(json, "household_id"),
        )
    }

    fun parseRemoteInviteCancel(json: String): RemoteInviteCancelResult = RemoteInviteCancelResult(
        status = NodeClient.extractJsonString(json, "status") ?: "",
        inviteId = NodeClient.extractJsonString(json, "invite_id") ?: "",
    )

    fun parseRemoteRedeemResult(json: String): RemoteRedeemResult = RemoteRedeemResult(
        status = NodeClient.extractJsonString(json, "status"),
        memberPubkey = NodeClient.extractJsonString(json, "member_pubkey"),
        devicePubkey = NodeClient.extractJsonString(json, "device_pubkey"),
        role = NodeClient.extractJsonString(json, "role"),
        membershipKind = NodeClient.extractJsonString(json, "membership_kind"),
        sponsor = NodeClient.extractJsonString(json, "sponsor"),
        householdId = NodeClient.extractJsonString(json, "household_id"),
        remote = NodeClient.extractJsonBool(json, "remote") ?: false,
        remoteAdded = NodeClient.extractJsonBool(json, "remote_added") ?: false,
        parentsReadChats = NodeClient.extractJsonBool(json, "parents_read_chats") ?: false,
    )

    /**
     * Prepares one invite locally: words, word key, verifier, founder
     * signature (MEMBER key), sealed payload, link and issue body.
     * Sponsor is the picked sponsor for fledgling, else the founder.
     */
    fun prepareInvite(
        founder: Identity, role: String, kind: String, sponsorHex: String?,
        householdId: String, nodeBase: String, nowSeconds: Long,
        inviteId: ByteArray = Crypto.randomBytes(INVITE_BYTE_COUNT),
        words: List<String> = RemoteInviteWords.pickThree(),
        iv: ByteArray? = null,
    ): PreparedRemoteInvite {
        require(words.size == 3) { "The word list is missing. Reinstall the app and try again." }
        val normalizedRole = role.trim().lowercase()
        val normalizedKind = kind.trim().lowercase()
        EnrollApproval.validate(normalizedRole, normalizedKind, sponsorHex)
        val sponsor = if (normalizedRole == "fledgling") sponsorHex!!.trim().lowercase() else founder.memberHex()
        val sponsorBytes = try { Hex.decode(sponsor) } catch (e: Exception) {
            throw IllegalArgumentException("The sponsor is not valid. Pick a sponsor from the list.")
        }
        require(sponsorBytes.size == 32) { "The sponsor is not valid. Pick a sponsor from the list." }
        val inviteIdHex = Hex.encode(inviteId)
        val normalized = RemoteInviteWords.normalize(words)
        val key = wordKey(inviteId, normalized)
        val verifier = verifierHash(key)
        val expiresAt = nowSeconds + EXPIRY_SECONDS
        val digest = founderDigest(inviteId, normalizedRole, sponsorBytes, normalizedKind, householdId, expiresAt, verifier)
        val signature = Crypto.ed25519Sign(digest, founder.memberSecret)
        val signatureHex = Hex.encode(signature)
        val payload = RemoteSealedPayload(
            inviteId = inviteIdHex, householdId = householdId,
            role = normalizedRole, membershipKind = normalizedKind,
            sponsor = sponsor, issuer = founder.memberHex(),
            expiresAt = expiresAt, signature = signatureHex,
        )
        val sealed = seal(payload, key, iv)
        val body = remoteInviteIssueBody(
            inviteIdHex, normalizedRole, normalizedKind,
            if (normalizedRole == "fledgling") sponsor else null,
            expiresAt, signatureHex, householdId, Hex.encode(verifier), sealed,
        )
        return PreparedRemoteInvite(
            inviteIdHex = inviteIdHex, words = words, expiresAt = expiresAt,
            sealedPayload = sealed,
            link = RemoteInviteLinkCodec.buildLink(nodeBase, inviteIdHex),
            body = body,
            record = RemoteInviteRecord(
                inviteId = inviteIdHex, issuer = founder.memberHex(),
                role = normalizedRole, sponsor = sponsor, membershipKind = normalizedKind,
                householdId = householdId, expiresAt = expiresAt,
                signature = signatureHex, sealedPayload = sealed,
                failedAttempts = 0, failedAttemptsMax = MAX_FAILED_ATTEMPTS, status = "pending",
            ),
        )
    }

    /** Plain-words expiry line for the waiting card (iOS wording). */
    fun expiryText(expiresAt: Long, nowSeconds: Long): String {
        if (expiresAt <= nowSeconds) return "This invite has expired."
        val seconds = expiresAt - nowSeconds
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        return if (hours > 0) "Expires in $hours hours $minutes minutes (24 hours from creation)."
        else "Expires in $minutes minutes (24 hours from creation)."
    }
}

/** What a joiner is told when the box turns an invite down: plain words, and who to ask. */
object RemoteInviteRefusal {
    private const val ASK = "Ask the person who invited you for a new link."

    /** [boxError] is the box's own reason; anything not known here is shown as the box said it. */
    fun plain(boxError: String): String {
        val e = boxError.trim()
        val tries = Regex("failed attempt (\\d+) of (\\d+)").find(e)
        return when {
            e.startsWith("Remote invite already used") -> "This invite has already been used. $ASK"
            e.startsWith("Remote invite cancelled") -> "This invite was cancelled. $ASK"
            e.startsWith("Remote invite expired") -> "This invite has expired: invites last 24 hours. $ASK"
            e.contains("burned") -> "This invite no longer works: the words were wrong too many times. $ASK"
            tries != null -> "Those aren't the right words. Check them with the person who invited you. " +
                "(${tries.groupValues[1]} of ${tries.groupValues[2]} tries used)"
            e.startsWith("Unknown remote invite") -> "This family box doesn't know this invite. Check you have the whole link, or ask the person who invited you for a new one."
            e.startsWith("Remote add is disabled") -> "This family isn't taking invite links right now. Ask the person who invited you to turn on remote invites."
            e.startsWith("Daily remote enrollment cap reached") -> "This family has let in as many people by link as it can today. Try again tomorrow, or ask the person who invited you."
            e.startsWith("Remote invite is for a different household") -> "This invite is for a different family box. $ASK"
            else -> e
        }
    }
}

object RemoteInviteLinkCodec {
    private const val INCOMPLETE = "That link is not a complete invite link. Paste the whole link and try again."

    /** `https://<box>/join#<invite id>`: the box's own address, whatever path the phone uses for it. */
    fun buildLink(nodeBase: String, inviteId: String): String =
        "${origin(nodeBase.trim())}/join#${inviteId.trim().lowercase()}"

    /** `scheme://host[:port]` of [url]. */
    private fun origin(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url.trimEnd('/')
        val rest = url.substring(schemeEnd + 3)
        val hostEnd = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        return url.substring(0, schemeEnd + 3) + rest.substring(0, hostEnd)
    }

    /**
     * Reads an invite from a pasted or tapped link: `https://<box>/join#<id>`,
     * `tinyweb://join?box=<https box>&invite=<id>`, or the old
     * `<box>#/remote/<id>/<sealed>`. Throws on anything else.
     */
    fun parse(raw: String): RemoteInviteLink {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { INCOMPLETE }
        if (trimmed.lowercase().startsWith("tinyweb://")) return parseAppLink(trimmed)
        val hashIdx = trimmed.indexOf('#')
        require(hashIdx >= 0) { INCOMPLETE }
        val before = trimmed.substring(0, hashIdx).substringBefore('?')
        val route = trimmed.substring(hashIdx + 1)
        val joinBase = before.removeSuffix("/").takeIf { it.endsWith("/join") }?.removeSuffix("/join")
        if (joinBase != null) {
            val inviteId = route.trim().lowercase()
            require(RemoteInvite.isWellFormedInviteId(inviteId)) { INCOMPLETE }
            return RemoteInviteLink(joinBase.ifEmpty { null }, inviteId)
        }
        val marker = route.indexOf("/remote/")
        require(marker >= 0) { INCOMPLETE }
        val parts = route.substring(marker + "/remote/".length).split("/")
        require(parts.size >= 2) { INCOMPLETE }
        val inviteId = parts[0].trim().lowercase()
        require(RemoteInvite.isWellFormedInviteId(inviteId) && parts.drop(1).joinToString("/").isNotBlank()) { INCOMPLETE }
        return RemoteInviteLink(before.trimEnd('/').ifEmpty { null }, inviteId)
    }

    /** `tinyweb://join?box=<https address>&invite=<id>`, for https boxes only. */
    private fun parseAppLink(link: String): RemoteInviteLink {
        val afterScheme = link.substring("tinyweb://".length)
        require(afterScheme.substringBefore('?').trimEnd('/').equals("join", ignoreCase = true)) { INCOMPLETE }
        val query = afterScheme.substringAfter('?', "")
        val params = query.split('&').mapNotNull { pair ->
            val k = pair.substringBefore('=', "")
            if (k.isEmpty()) null else k to java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
        }.toMap()
        val box = params["box"].orEmpty().trim().trimEnd('/')
        val inviteId = params["invite"].orEmpty().trim().lowercase()
        require(EntryCode.isValidNodeUrl(box) && origin(box) == box) { INCOMPLETE }
        require(RemoteInvite.isWellFormedInviteId(inviteId)) { INCOMPLETE }
        return RemoteInviteLink(box, inviteId)
    }
}
