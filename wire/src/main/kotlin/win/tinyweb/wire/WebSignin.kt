package win.tinyweb.wire

import java.net.URI
import java.net.URLDecoder

/**
 * What a computer may do once let in (the box's `webpass::Scope`). No
 * scope reaches anything encrypted, and none lets a person or a phone
 * into the family: the box refuses those routes to every computer.
 */
enum class WebPassScope(val wire: String) {
    /** Add movies and shows to the Living Room. */
    LIVING_ROOM_UPLOADS("living-room-uploads"),
    /** The Kitchen, the Game Room, the Living Room and the photo wall, without what is encrypted. */
    HOUSEHOLD("household");

    /** What the computer will be able to do, in plain words, for the person to confirm. */
    val canDo: String
        get() = when (this) {
            LIVING_ROOM_UPLOADS -> "It can add movies and shows to the Living Room."
            HOUSEHOLD -> "It can do what you do in the Kitchen, the Game Room, the Living Room and on the photo wall: events and answers, chores, house announcements, games and their chat, movies and shows, the TV and couch chat, family photos and their comments."
        }

    /** What it can never do, in plain words. */
    val cannotDo: String
        get() = when (this) {
            LIVING_ROOM_UPLOADS -> "It can't read your messages."
            HOUSEHOLD -> "It can't read your messages or group chats, make calls, or let anyone or any phone into the family."
        }

    /** A short name for a computer signed in now. */
    val shortName: String
        get() = when (this) {
            LIVING_ROOM_UPLOADS -> "Living Room uploads"
            HOUSEHOLD -> "Kitchen, Game Room, Living Room and Photos"
        }

    companion object {
        fun fromWire(text: String?): WebPassScope? = entries.firstOrNull { it.wire == text }
    }
}

/** A browser asking to be let in, as its QR code names it. */
data class WebSigninRequest(
    val box: String,
    val requestIdHex: String,
    val browserPubkeyHex: String,
    val label: String,
    /** What it asks to do; a code that names nothing asks for uploads, as the first pages did. */
    val scope: WebPassScope = WebPassScope.LIVING_ROOM_UPLOADS,
)

/** A browser this member let in and has not taken back (GET /web/passes). */
data class WebPassRow(
    val browserPubkeyHex: String,
    val label: String,
    val issuedAt: Long,
    val expiresAt: Long,
    /** Null for a scope this phone does not know; it is still listed, so it can be signed out. */
    val scope: WebPassScope? = WebPassScope.LIVING_ROOM_UPLOADS,
)

/**
 * Sign in on a computer with this phone (the box's webpass module; the
 * page's utils/webSignin.ts). The computer shows a QR code naming its box,
 * a request and its own key. This phone, which alone holds the member key,
 * signs a web pass for exactly that key, for thirty days, for what the
 * code asks ([WebPassScope]) and the person confirmed. The phone never
 * connects to an address the QR names; the box only tells which family
 * the computer is signing into.
 */
object WebSignin {
    const val QR_PREFIX = "tinyweb://web-signin?"
    const val PASS_SECONDS = 30L * 24 * 60 * 60
    private const val MAX_LABEL_BYTES = 80

    fun isSigninCode(raw: String): Boolean = raw.trim().startsWith(QR_PREFIX)

    /** The request a sign-in code names, or null when it is not a complete one. */
    fun parse(raw: String): WebSigninRequest? {
        val text = raw.trim()
        if (!text.startsWith(QR_PREFIX)) return null
        val fields = text.removePrefix(QR_PREFIX).split('&').mapNotNull { pair ->
            val at = pair.indexOf('=')
            if (at <= 0) null
            else URLDecoder.decode(pair.substring(0, at), "UTF-8") to URLDecoder.decode(pair.substring(at + 1), "UTF-8")
        }.toMap()
        val box = fields["box"] ?: return null
        val request = fields["request"]?.lowercase() ?: return null
        val browser = fields["browser"]?.lowercase() ?: return null
        val label = fields["label"]?.trim() ?: return null
        if (!isHex(request, 16) || !isHex(browser, 32)) return null
        if (label.toByteArray(Charsets.UTF_8).size > MAX_LABEL_BYTES || label.any { it.isISOControl() }) return null
        if (origin(box) == null) return null
        // A scope this phone does not know is not signed as something else.
        val scope = if (fields.containsKey("scope")) WebPassScope.fromWire(fields["scope"]) ?: return null else WebPassScope.LIVING_ROOM_UPLOADS
        return WebSigninRequest(box, request, browser, label, scope)
    }

    /** Whether a sign-in code asks for something this phone does not know how to grant. */
    fun asksForUnknownScope(raw: String): Boolean {
        val text = raw.trim()
        if (!text.startsWith(QR_PREFIX)) return false
        val scope = text.removePrefix(QR_PREFIX).split('&').firstOrNull { it.startsWith("scope=") } ?: return false
        return WebPassScope.fromWire(URLDecoder.decode(scope.removePrefix("scope="), "UTF-8")) == null
    }

    private fun isHex(text: String, bytes: Int): Boolean =
        text.length == bytes * 2 && text.all { it in '0'..'9' || it in 'a'..'f' }

    /** scheme://host:port with the default port written out, or null. */
    private fun origin(url: String): String? = try {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if ((scheme != "https" && scheme != "http") || host.isNullOrEmpty()) null
        else {
            val port = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
            "$scheme://$host:$port"
        }
    } catch (e: Exception) {
        null
    }

    /** Whether the code is for this family's box. */
    fun isForBox(request: WebSigninRequest, familyBaseUrl: String, places: BoxPlaces? = null): Boolean {
        val theirs = origin(request.box) ?: return false
        // A computer at home may have the box open by its local name.
        return listOfNotNull(familyBaseUrl, places?.address, places?.local).any { origin(it) == theirs }
    }

    /** The host to name to the person when the code is for another box. */
    fun boxHost(request: WebSigninRequest): String =
        try { URI(request.box.trim()).host ?: request.box } catch (e: Exception) { request.box }

    /** Byte-identical to identity.rs `web_pass_digest`. */
    fun passDigest(
        memberPubkey: ByteArray,
        browserPubkey: ByteArray,
        scope: String,
        label: String,
        issuedAt: Long,
        expiresAt: Long,
    ): ByteArray {
        require(memberPubkey.size == 32 && browserPubkey.size == 32)
        return Crypto.sha256(
            "TWWEBPASS\u0000".toByteArray(Charsets.UTF_8),
            memberPubkey,
            browserPubkey,
            Digests.u64leBytes(issuedAt),
            Digests.u64leBytes(expiresAt),
            Crypto.sha256(scope.toByteArray(Charsets.UTF_8)),
            Crypto.sha256(label.toByteArray(Charsets.UTF_8)),
        )
    }

    /** POST /web/signin/approve body: the pass, signed with the member key. */
    fun approveBody(identity: Identity, request: WebSigninRequest, issuedAt: Long): String {
        val expiresAt = issuedAt + PASS_SECONDS
        val scope = request.scope.wire
        val digest = passDigest(identity.memberPubkey, Hex.decode(request.browserPubkeyHex), scope, request.label, issuedAt, expiresAt)
        val signature = Crypto.ed25519Sign(digest, identity.memberSecret)
        val esc = NodeClient::jsonEscapeValue
        return "{\"request_id\":\"${request.requestIdHex}\",\"browser_pubkey\":\"${request.browserPubkeyHex}\"," +
            "\"scope\":\"$scope\",\"label\":\"${esc(request.label)}\",\"issued_at\":$issuedAt," +
            "\"expires_at\":$expiresAt,\"signature\":\"${Hex.encode(signature)}\"}"
    }

    fun parsePasses(json: String): List<WebPassRow> =
        NodeClient.extractJsonObjects(json, "passes").mapNotNull { obj ->
            WebPassRow(
                browserPubkeyHex = NodeClient.extractJsonString(obj, "browser_pubkey") ?: return@mapNotNull null,
                label = NodeClient.extractJsonString(obj, "label") ?: "",
                issuedAt = NodeClient.extractJsonLong(obj, "issued_at") ?: 0L,
                expiresAt = NodeClient.extractJsonLong(obj, "expires_at") ?: return@mapNotNull null,
                scope = WebPassScope.fromWire(NodeClient.extractJsonString(obj, "scope")),
            )
        }
}
