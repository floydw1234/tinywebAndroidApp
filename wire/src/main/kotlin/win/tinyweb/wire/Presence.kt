package win.tinyweb.wire

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Bluetooth presence-proof joining: pure values and derivations,
 * byte-identical to iOS Presence.swift / Digests.swift and to
 * SETUP_API.md. Android BLE state machines live in the app module;
 * everything here is plain JVM so it is unit-testable without a radio.
 */
object Presence {
    const val SERVICE_UUID = "8A7F544A-0001-4000-8000-4A4F494E0001"
    const val NAME_UUID = "8A7F544A-0002-4000-8000-4A4F494E0001"
    /** The …0002 characteristic is the IDENTITY characteristic (formerly NAME). */
    const val IDENTITY_UUID = NAME_UUID
    const val CHALLENGE_UUID = "8A7F544A-0003-4000-8000-4A4F494E0001"
    const val RESPONSE_UUID = "8A7F544A-0004-4000-8000-4A4F494E0001"

    const val NONCE_SIZE = 32
    const val SIGNATURE_SIZE = 64
    const val SERVICE_DATA_SIZE = 8

    /** Canonical enrollment id: the 32-byte code_hash (SHA256 of the normalized pairing code). */
    fun enrollmentId(pairingCode: String): ByteArray = Digests.pairingCodeHash(pairingCode)

    /** First 8 bytes of SHA256(enrollment_id): matches a radio sighting to a pending enrollment. */
    fun serviceData(enrollmentId: ByteArray): ByteArray {
        require(enrollmentId.size == 32) { "enrollment id must be 32 bytes" }
        return Crypto.sha256(enrollmentId).copyOf(SERVICE_DATA_SIZE)
    }

    fun serviceDataForCode(pairingCode: String): ByteArray = serviceData(enrollmentId(pairingCode))

    /**
     * Identity token for a hash-identified pending: the pending's
     * code_hash is the enrollment id itself, so the token is
     * [serviceData] of those bytes. This equals [serviceDataForCode]
     * for the raw code that hashes to [codeHashHex].
     */
    fun serviceDataForCodeHash(codeHashHex: String): ByteArray {
        val hash = Hex.decode(codeHashHex.trim().lowercase())
        require(hash.size == 32) { "code_hash must be 32 bytes (64 hex chars)" }
        return serviceData(hash)
    }

    /** Token for [watched], from its code_hash when hash-identified, else its raw code. Null when it carries neither. */
    fun expectedIdentityToken(watched: WatchedEnrollment): ByteArray? = watched.expectedIdentityToken()

    /** Parsed IDENTITY characteristic value: the token and the display name after it. */
    data class IdentityValue(val token: ByteArray, val displayName: String) {
        override fun equals(other: Any?): Boolean =
            other is IdentityValue && token.contentEquals(other.token) && displayName == other.displayName
        override fun hashCode(): Int = token.contentHashCode() * 31 + displayName.hashCode()
    }

    /**
     * IDENTITY characteristic read value: the 8 token bytes (the same bytes
     * formerly carried as advertisement service data) followed by the UTF-8
     * display name. Carried over GATT after connect, never in the advertisement.
     */
    fun identityValue(token: ByteArray, displayName: String): ByteArray {
        require(token.size == SERVICE_DATA_SIZE) { "identity token must be $SERVICE_DATA_SIZE bytes" }
        return token + displayName.toByteArray(Charsets.UTF_8)
    }

    fun identityValueForCode(pairingCode: String, displayName: String): ByteArray =
        identityValue(serviceDataForCode(pairingCode), displayName)

    /** Splits an IDENTITY value into token + display name. Null when too short to hold a token. */
    fun parseIdentity(value: ByteArray?): IdentityValue? {
        if (value == null || value.size < SERVICE_DATA_SIZE) return null
        val token = value.copyOfRange(0, SERVICE_DATA_SIZE)
        val name = if (value.size > SERVICE_DATA_SIZE) String(value, SERVICE_DATA_SIZE, value.size - SERVICE_DATA_SIZE, Charsets.UTF_8) else ""
        return IdentityValue(token, name)
    }

    /** The 8 token bytes of an identity value or enrollment id derivation, for token matching. */
    fun identityToken(identityValue: ByteArray?): ByteArray? = parseIdentity(identityValue)?.token

    /**
     * Slice of [value] starting at [offset], for answering a GATT read that
     * honours the offset (long reads). Null when the offset is out of range.
     */
    fun readSlice(value: ByteArray, offset: Int): ByteArray? {
        if (offset < 0 || offset > value.size) return null
        return value.copyOfRange(offset, value.size)
    }

    /**
     * Matches a GATT identity value against watched pending enrollments by
     * first-8-bytes token, with no advertisement service data involved. When
     * [inviteId] is non-null (the invite on the parent's screen), only an
     * enrollment carrying that invite can match.
     */
    fun matchIdentity(
        identityValue: ByteArray?,
        watched: Collection<WatchedEnrollment>,
        inviteId: String? = null,
    ): WatchedEnrollment? {
        val parsed = parseIdentity(identityValue) ?: return null
        return watched.firstOrNull { entry ->
            (inviteId == null || entry.inviteId?.equals(inviteId, ignoreCase = true) == true) &&
                entry.expectedIdentityToken()?.contentEquals(parsed.token) == true
        }
    }

    /** CHALLENGE write value: nonce (32) || parent_device_pubkey (32). Null when malformed. */
    fun challengeWriteValue(nonce: ByteArray, parentDevicePubkey: ByteArray): ByteArray? {
        if (nonce.size != NONCE_SIZE || parentDevicePubkey.size != 32) return null
        return nonce + parentDevicePubkey
    }

    /** Splits a CHALLENGE write into (nonce, parentDevicePubkey). Null when malformed. */
    fun parseChallengeWrite(value: ByteArray): Pair<ByteArray, ByteArray>? {
        if (value.size != NONCE_SIZE + 32) return null
        return value.copyOfRange(0, NONCE_SIZE) to value.copyOfRange(NONCE_SIZE, value.size)
    }

    /** Presence transcript digest the JOINER device key signs (Ed25519 over this 32-byte digest). */
    fun transcriptDigest(nonce: ByteArray, enrollmentId: ByteArray, parentDevicePubkey: ByteArray): ByteArray =
        Digests.presenceDigest(nonce, enrollmentId, parentDevicePubkey)
}

/** How close a nearby joiner sounds, in plain words. Never a numeric distance. */
enum class RssiBand(val label: String) {
    VERY_CLOSE("Very close"),
    NEARBY("Nearby"),
    WEAK(""); // greyed, no label

    val isWeak: Boolean get() = this == WEAK

    companion object {
        /** Stronger than -60: very close; -75..-60: nearby; weaker/unreadable: weak. */
        fun of(rssi: Int): RssiBand = when {
            rssi > -60 && rssi < 0 -> VERY_CLOSE
            rssi >= -75 && rssi < 0 -> NEARBY
            else -> WEAK
        }
    }
}

/** Plain-words answers for the ways a presence approval can fail at the node. */
object PresenceFailure {
    const val TOO_LONG_MESSAGE = "That took too long — try again"
    const val NOT_TOGETHER_MESSAGE = "The box couldn't confirm you were together. Try again side by side."

    fun isStaleChallenge(nodeMessage: String): Boolean =
        nodeMessage.contains("Presence challenge expired") ||
            nodeMessage.contains("Presence challenge already used") ||
            nodeMessage.contains("No live presence challenge") ||
            nodeMessage.contains("Presence nonce mismatch")

    fun isRefusedSignature(nodeMessage: String): Boolean =
        nodeMessage.contains("Invalid presence signature")

    /** Plain line for a node refusal of a presence approval, or null when it is not a presence failure. */
    fun message(nodeMessage: String): String? = when {
        isRefusedSignature(nodeMessage) -> NOT_TOGETHER_MESSAGE
        isStaleChallenge(nodeMessage) -> TOO_LONG_MESSAGE
        else -> null
    }
}

/** Bluetooth radio state in plain words, shared by both roles. */
enum class PresenceBluetoothState {
    UNKNOWN, READY, BLUETOOTH_OFF, PERMISSION_DENIED, UNSUPPORTED, FAILED;

    fun parentMessage(detail: String? = null): String? = when (this) {
        BLUETOOTH_OFF -> "Turn on Bluetooth to join in person."
        PERMISSION_DENIED -> "Bluetooth is off for TinyWeb. Open Settings, tap Apps, TinyWeb, Permissions, allow Nearby devices, then come back here."
        UNSUPPORTED -> "This phone cannot use Bluetooth to approve in person."
        FAILED -> detail ?: "Bluetooth could not start. Try again."
        UNKNOWN, READY -> null
    }

    fun joinerMessage(detail: String? = null): String? = when (this) {
        BLUETOOTH_OFF -> "Turn on Bluetooth so a parent nearby can approve you."
        PERMISSION_DENIED -> "Bluetooth is off for TinyWeb. Open Settings, tap Apps, TinyWeb, Permissions, allow Nearby devices so a parent nearby can find you."
        UNSUPPORTED -> "This phone cannot use Bluetooth to join in person."
        FAILED -> detail ?: "Bluetooth could not start. Try again."
        UNKNOWN, READY -> null
    }
}

// ---- First-scan entry codes (mirror of iOS QRPayload.swift) ------

sealed class EntryRoute {
    /** The box the scanned code names: the only one this entry may talk to. */
    abstract val nodeUrl: String

    /**
     * Set when the code is a neighborhood's (`clan-setup`, `clan-invite`):
     * the family is set up or joined on the box itself and belongs to this
     * neighborhood from the start.
     */
    open val neighborhoodUrl: String? get() = null

    data class Setup(override val nodeUrl: String, override val neighborhoodUrl: String? = null) : EntryRoute()
    data class Join(override val nodeUrl: String, val inviteCode: String) : EntryRoute()
    data class Invite(override val nodeUrl: String, val inviteId: String, override val neighborhoodUrl: String? = null) : EntryRoute()
}

enum class EntryCodeError(val plainMessage: String) {
    EMPTY("That code is not for this app. Try scanning the code again."),
    NOT_OUR_CODE("That code is not for this app. Try scanning the code again."),
    MISSING_NODE("That code does not say where your family box is. Ask for a fresh code and try again."),
    BAD_NODE("That code does not say where your family box is. Ask for a fresh code and try again."),
    MISSING_INVITE_CODE("That code is missing its join code. Ask for a fresh code and try again."),
    MISSING_INVITE_ID("That code is missing its invite. Ask the person letting you in for a fresh code and try again."),
    BAD_INVITE_ID("That code is missing its invite. Ask the person letting you in for a fresh code and try again.");
}

class EntryCodeException(val error: EntryCodeError) : Exception(error.plainMessage)

/**
 * Builds and reads `tinyweb://v1/...` entry strings.
 * Setup:  tinyweb://v1/setup?node=<base-url>
 * Join:   tinyweb://v1/join?node=<base-url>&code=<invite-code>
 * Invite: tinyweb://v1/invite?node=<base-url>&inv=<invite-id-hex>
 * A neighborhood's codes are the same two as `clan-setup` and
 * `clan-invite`, with the neighborhood's `/d/<name>` base as the node.
 * The node value is a full base URL, so it always rides URL-encoded.
 * An invite id is 16 random bytes as 32 lowercase hex chars; it only
 * identifies which pending enrollment belongs to which person — the
 * Bluetooth presence proof and the parent's tap still do the letting in.
 */
object EntryCode {
    fun setupString(nodeBase: String): String =
        "tinyweb://v1/setup?node=${encode(nodeBase)}"

    fun joinString(nodeBase: String, inviteCode: String): String =
        "tinyweb://v1/join?node=${encode(nodeBase)}&code=${encode(inviteCode)}"

    fun inviteString(nodeBase: String, inviteId: String): String =
        "tinyweb://v1/invite?node=${encode(nodeBase)}&inv=${encode(inviteId)}"

    /** Fresh invite id: 16 random bytes, hex (32 lowercase chars). */
    fun newInviteId(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return Hex.encode(bytes)
    }

    fun isValidInviteId(value: String): Boolean =
        value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun parse(raw: String): EntryRoute {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw EntryCodeException(EntryCodeError.EMPTY)
        // Manual parse (mirrors URLComponents checks in iOS, without android.net.Uri in wire).
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) throw EntryCodeException(EntryCodeError.NOT_OUR_CODE)
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme != "tinyweb") throw EntryCodeException(EntryCodeError.NOT_OUR_CODE)
        val rest = trimmed.substring(schemeEnd + 3)
        val pathStart = rest.indexOf('/')
        if (pathStart < 0) throw EntryCodeException(EntryCodeError.NOT_OUR_CODE)
        val host = rest.substring(0, pathStart).lowercase()
        if (host != "v1") throw EntryCodeException(EntryCodeError.NOT_OUR_CODE)
        val pathAndQuery = rest.substring(pathStart)
        val qIdx = pathAndQuery.indexOf('?')
        val path = if (qIdx < 0) pathAndQuery else pathAndQuery.substring(0, qIdx)
        val isNeighborhood = path == "/clan-setup" || path == "/clan-invite"
        val isSetup = path == "/setup" || path == "/clan-setup"
        val isJoin = path == "/join"
        val isInvite = path == "/invite" || path == "/clan-invite"
        if (!isSetup && !isJoin && !isInvite) throw EntryCodeException(EntryCodeError.NOT_OUR_CODE)
        val query = if (qIdx < 0) "" else pathAndQuery.substring(qIdx + 1)
        val items = mutableMapOf<String, String>()
        if (query.isNotEmpty()) {
            for (part in query.split("&")) {
                val eq = part.indexOf('=')
                if (eq < 0) continue
                val name = urlDecode(part.substring(0, eq))
                val value = urlDecode(part.substring(eq + 1)).trim()
                if (!items.containsKey(name)) items[name] = value
            }
        }
        val nodeText = items["node"]?.takeIf { it.isNotEmpty() }
            ?: throw EntryCodeException(EntryCodeError.MISSING_NODE)
        if (!isValidNodeUrl(nodeText)) throw EntryCodeException(EntryCodeError.BAD_NODE)
        val neighborhood = nodeText.takeIf { isNeighborhood }
        val box = if (isNeighborhood) NeighborhoodUrls.primaryBase(nodeText) else nodeText
        if (isSetup) return EntryRoute.Setup(box, neighborhood)
        if (isInvite) {
            val inv = items["inv"]?.takeIf { it.isNotEmpty() }
                ?: throw EntryCodeException(EntryCodeError.MISSING_INVITE_ID)
            if (!isValidInviteId(inv)) throw EntryCodeException(EntryCodeError.BAD_INVITE_ID)
            return EntryRoute.Invite(box, inv, neighborhood)
        }
        val code = items["code"]?.takeIf { it.isNotEmpty() }
            ?: throw EntryCodeException(EntryCodeError.MISSING_INVITE_CODE)
        return EntryRoute.Join(nodeText, code)
    }

    private fun urlDecode(s: String): String =
        try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { s }

    /**
     * The one rule for whether [text] may be accepted as a box address:
     * only `https://` with a host. An `http://` address would run all API
     * traffic with no certificate check at all, and the box listener is
     * TLS-only, so no working setup depends on it. Every path that accepts
     * a box address (entry codes, remote invite links, a typed neighborhood
     * target) routes through this owner instead of copying the check.
     */
    fun isValidNodeUrl(text: String): Boolean {
        if (!text.lowercase().startsWith("https://")) return false
        val afterScheme = text.substringAfter("://")
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore(':')
        return host.isNotEmpty()
    }
}

// ---- Join payload (joiner -> parent, out of band, mirror of iOS) --

/** What the joining phone hands to a parent phone (QR) so the parent can look it up and approve it. */
data class JoinPayload(
    val code: String,
    val displayName: String,
    val deviceLabel: String,
    val memberPubkey: String,
    val devicePubkey: String,
    val deviceCertHex: String,
) {
    fun encodedString(): String = buildString {
        append("{")
        append("\"code\":\"${jsonEscape(code)}\",")
        append("\"displayName\":\"${jsonEscape(displayName)}\",")
        append("\"deviceLabel\":\"${jsonEscape(deviceLabel)}\",")
        append("\"memberPubkey\":\"${jsonEscape(memberPubkey)}\",")
        append("\"devicePubkey\":\"${jsonEscape(devicePubkey)}\",")
        append("\"deviceCertHex\":\"${jsonEscape(deviceCertHex)}\"")
        append("}")
    }

    fun certData(): ByteArray {
        val data = try { Hex.decode(deviceCertHex) } catch (e: Exception) {
            throw IllegalArgumentException("That join info is incomplete. Ask them to show it again.")
        }
        require(data.isNotEmpty()) { "That join info is incomplete. Ask them to show it again." }
        return data
    }

    fun certHash(): ByteArray = Crypto.sha256(certData())

    companion object {
        private fun jsonEscape(s: String): String = s
            .replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

        /** Parses and validates a payload string. Accepts also a bare pairing code (parent scan fallback). */
        fun decoded(from: String): JoinPayload {
            val trimmed = from.trim()
            require(trimmed.isNotEmpty()) { "That code could not be read. Ask them to show it again and hold it steady." }
            if (!trimmed.startsWith("{")) {
                // Bare pairing code shown as a QR: the parent only needs the code to look it up.
                return JoinPayload(trimmed, "", "", "", "", "")
            }
            val code = NodeClient.extractJsonString(trimmed, "code")
            val displayName = NodeClient.extractJsonString(trimmed, "displayName")
            val deviceLabel = NodeClient.extractJsonString(trimmed, "deviceLabel")
            val member = NodeClient.extractJsonString(trimmed, "memberPubkey")
            val device = NodeClient.extractJsonString(trimmed, "devicePubkey")
            val cert = NodeClient.extractJsonString(trimmed, "deviceCertHex")
            if (code.isNullOrBlank() || displayName.isNullOrBlank() || deviceLabel.isNullOrBlank() ||
                member == null || device == null || cert == null
            ) throw IllegalArgumentException("That join info is incomplete. Ask them to show it again.")
            requireKey(member); requireKey(device)
            val payload = JoinPayload(code, displayName, deviceLabel, member, device, cert)
            payload.certData()
            return payload
        }

        private fun requireKey(hex: String) {
            val data = try { Hex.decode(hex) } catch (e: Exception) {
                throw IllegalArgumentException("That join info is incomplete. Ask them to show it again.")
            }
            require(data.size == 32) { "That join info is incomplete. Ask them to show it again." }
        }
    }
}

// ---- Pure state machines (unit-testable without a radio) ----------

/** Joiner advertisement lifecycle. */
enum class JoinerPresenceState { IDLE, ADVERTISING, CHALLENGE_RECEIVED, RESPONDED, STOPPED, FAILED }

class JoinerPresenceMachine {
    var state: JoinerPresenceState = JoinerPresenceState.IDLE
        private set
    var signature: ByteArray? = null
        private set

    fun onStart() {
        if (state == JoinerPresenceState.IDLE || state == JoinerPresenceState.STOPPED || state == JoinerPresenceState.FAILED) {
            state = JoinerPresenceState.ADVERTISING; signature = null
        }
    }

    /** Returns true when the challenge was well-formed and a signature is now on RESPONSE. */
    fun onChallenge(value: ByteArray, signer: (nonce: ByteArray, parentPubkey: ByteArray) -> ByteArray): Boolean {
        if (state != JoinerPresenceState.ADVERTISING && state != JoinerPresenceState.RESPONDED) return false
        val parsed = Presence.parseChallengeWrite(value) ?: return false
        val sig = signer(parsed.first, parsed.second)
        if (sig.size != Presence.SIGNATURE_SIZE) return false
        signature = sig
        state = JoinerPresenceState.RESPONDED
        return true
    }

    fun onStop() { state = JoinerPresenceState.STOPPED; signature = null }
    fun onFail() { state = JoinerPresenceState.FAILED }
}

/**
 * The one pending enrollment that owns a join's presence answer: the
 * pairing code the box recorded at enroll-begin and the joiner identity
 * that began it. The BLE layer asks this owner to sign when a challenge
 * arrives, so the answer is built from the enrollment that is actually
 * pending at answer time — never from a snapshot taken when advertising
 * started. A re-begin replaces the owner wholesale (new identity and/or
 * new code); there is no other writer for the code or the device key.
 */
class PendingPresenceEnrollment {
    private var joiner: Identity? = null
    private var pairingCode: String? = null

    /** The box created an enrollment: [joiner] began it under [pairingCode]. */
    @Synchronized
    fun begin(joiner: Identity, pairingCode: String) {
        this.joiner = joiner
        this.pairingCode = pairingCode
    }

    /** No enrollment is pending anymore (approved, expired, or abandoned). */
    @Synchronized
    fun clear() {
        joiner = null
        pairingCode = null
    }

    /** Pairing code of the enrollment now pending, or null when none is. */
    @Synchronized
    fun currentPairingCode(): String? = pairingCode

    /**
     * Presence answer for a challenge, signed by the pending enrollment's
     * device key over the TWPRESENCE transcript. Null when no enrollment
     * is pending, so the caller fails the challenge instead of signing
     * with a stale or borrowed key.
     */
    fun sign(nonce: ByteArray, parentDevicePubkey: ByteArray): ByteArray? {
        val (joinerNow, codeNow) = synchronized(this) { joiner to pairingCode }
        if (joinerNow == null || codeNow == null) return null
        val digest = Presence.transcriptDigest(nonce, Presence.enrollmentId(codeNow), parentDevicePubkey)
        return Crypto.ed25519Sign(digest, joinerNow.deviceSecret)
    }
}

/**
 * A pending enrollment the parent is watching for, with the invite it
 * carries when it has one. Identified by its raw pairing [code] or,
 * when the pending list carried no raw code, by its [codeHash] (the
 * hex of the pairing code hash, 64 lowercase hex chars).
 */
data class WatchedEnrollment(
    val code: String? = null,
    val inviteId: String? = null,
    val codeHash: String? = null,
) {
    /** True when this pending is identified by its code hash alone (no raw code). */
    val isHashIdentified: Boolean
        get() = code.isNullOrBlank() && !codeHash.isNullOrBlank()

    /** Map key for this pending: the raw code when it has one, else its code hash. */
    fun pendingKey(): String? =
        code?.takeIf { it.isNotBlank() } ?: codeHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    /**
     * Expected Bluetooth identity token: from the code hash (via
     * [Presence.serviceDataForCodeHash]) when hash-identified, else
     * from the raw code. Null when neither is carried.
     */
    fun expectedIdentityToken(): ByteArray? = when {
        isHashIdentified -> try {
            Presence.serviceDataForCodeHash(codeHash!!)
        } catch (e: Exception) {
            null
        }
        !code.isNullOrBlank() -> Presence.serviceDataForCode(code)
        !codeHash.isNullOrBlank() -> try {
            Presence.serviceDataForCodeHash(codeHash)
        } catch (e: Exception) {
            null
        }
        else -> null
    }
}

/** Parent GATT exchange steps, in order. */
enum class ParentExchangeStep { IDLE, CONNECTING, DISCOVERING, READING_IDENTITY, WRITING_CHALLENGE, READING_RESPONSE, DONE, FAILED }

class ParentExchangeMachine {
    var step: ParentExchangeStep = ParentExchangeStep.IDLE
        private set
    var joinerName: String? = null
        private set
    var identityToken: ByteArray? = null
        private set
    var signature: ByteArray? = null
        private set
    var failure: String? = null
        private set

    private fun move(expected: ParentExchangeStep, next: ParentExchangeStep): Boolean {
        if (step != expected) return false
        step = next; return true
    }

    fun begin() = move(ParentExchangeStep.IDLE, ParentExchangeStep.CONNECTING)
    fun onConnected() = move(ParentExchangeStep.CONNECTING, ParentExchangeStep.DISCOVERING)
    fun onDiscovered(hasIdentity: Boolean): Boolean {
        if (step != ParentExchangeStep.DISCOVERING) return false
        step = if (hasIdentity) ParentExchangeStep.READING_IDENTITY else ParentExchangeStep.WRITING_CHALLENGE
        return true
    }
    fun onIdentityRead(value: ByteArray?): Boolean {
        if (step != ParentExchangeStep.READING_IDENTITY) return false
        val parsed = Presence.parseIdentity(value)
        identityToken = parsed?.token
        joinerName = parsed?.displayName?.trim()?.takeIf { it.isNotEmpty() }
        step = ParentExchangeStep.WRITING_CHALLENGE; return true
    }
    fun onChallengeWritten(): Boolean {
        if (step != ParentExchangeStep.WRITING_CHALLENGE) return false
        step = ParentExchangeStep.READING_RESPONSE; return true
    }
    fun onResponse(value: ByteArray): Boolean {
        if (step != ParentExchangeStep.READING_RESPONSE) return false
        if (value.size != Presence.SIGNATURE_SIZE) return false
        signature = value; step = ParentExchangeStep.DONE; return true
    }
    fun fail(plainMessage: String) {
        if (step == ParentExchangeStep.DONE) return
        failure = plainMessage; step = ParentExchangeStep.FAILED
    }
}
