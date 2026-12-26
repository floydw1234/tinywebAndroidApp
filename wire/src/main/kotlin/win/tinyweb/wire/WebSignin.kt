package win.tinyweb.wire

import java.net.URI
import java.net.URLDecoder

/** A browser asking to be let in, as its QR code names it. */
data class WebSigninRequest(
    val box: String,
    val requestIdHex: String,
    val browserPubkeyHex: String,
    val label: String,
)

/** A browser this member let in and has not taken back (GET /web/passes). */
data class WebPassRow(
    val browserPubkeyHex: String,
    val label: String,
    val issuedAt: Long,
    val expiresAt: Long,
)

/**
 * Sign in on a computer with this phone (the box's webpass module; the
 * page's utils/webSignin.ts). The computer shows a QR code naming its box,
 * a request and its own key. This phone, which alone holds the member key,
 * signs a web pass for exactly that key: thirty days of adding to the
 * Living Room, nothing else. The phone never connects to an address the
 * QR names; the box only tells which family the computer is signing into.
 */
object WebSignin {
    const val QR_PREFIX = "tinyweb://web-signin?"
    const val SCOPE = "living-room-uploads"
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
        return WebSigninRequest(box, request, browser, label)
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
    fun isForBox(request: WebSigninRequest, familyBaseUrl: String): Boolean {
        val theirs = origin(request.box) ?: return false
        return theirs == origin(familyBaseUrl)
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
        val digest = passDigest(identity.memberPubkey, Hex.decode(request.browserPubkeyHex), SCOPE, request.label, issuedAt, expiresAt)
        val signature = Crypto.ed25519Sign(digest, identity.memberSecret)
        val esc = NodeClient::jsonEscapeValue
        return "{\"request_id\":\"${request.requestIdHex}\",\"browser_pubkey\":\"${request.browserPubkeyHex}\"," +
            "\"scope\":\"$SCOPE\",\"label\":\"${esc(request.label)}\",\"issued_at\":$issuedAt," +
            "\"expires_at\":$expiresAt,\"signature\":\"${Hex.encode(signature)}\"}"
    }

    fun parsePasses(json: String): List<WebPassRow> =
        NodeClient.extractJsonObjects(json, "passes").mapNotNull { obj ->
            WebPassRow(
                browserPubkeyHex = NodeClient.extractJsonString(obj, "browser_pubkey") ?: return@mapNotNull null,
                label = NodeClient.extractJsonString(obj, "label") ?: "",
                issuedAt = NodeClient.extractJsonLong(obj, "issued_at") ?: 0L,
                expiresAt = NodeClient.extractJsonLong(obj, "expires_at") ?: return@mapNotNull null,
            )
        }
}
