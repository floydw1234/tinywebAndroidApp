package win.tinyweb.wire

import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Pin mismatch or missing TLS identity from the family box. Message is plain words for the UI. */
class TlsPinException(message: String) : Exception(message)

/**
 * Trust the box by its TLS certificate SHA-256 (DER), not the system CAs.
 * When [expectedPinHex] is set, only that fingerprint is accepted — no fallback.
 */
object NodeTlsPin {
    private val hex64 = Regex("^[0-9a-f]{64}$")

    fun normalizePin(hex: String?): String? =
        hex?.trim()?.lowercase()?.takeIf { hex64.matches(it) }

    fun sha256Hex(cert: X509Certificate): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(cert.encoded)).lowercase()

    /**
     * Pick the pin to store after a HTTPS response. JSON and observed cert must agree when both present.
     */
    fun resolvePin(storedPin: String?, observedPin: String?, jsonPin: String?): String? {
        val stored = normalizePin(storedPin)
        val observed = normalizePin(observedPin)
        val json = normalizePin(jsonPin)
        if (json != null && observed != null && json != observed) {
            throw TlsPinException(
                "The family box certificate in its reply does not match the certificate it presented.",
            )
        }
        if (stored != null && observed != null && stored != observed) {
            throw TlsPinException(
                "This is not your family box. Its security certificate does not match what we saved.",
            )
        }
        return json ?: observed ?: stored
    }

    /** Configure [conn] for HTTPS to the family box; returns a trust manager that records the peer pin. */
    fun apply(conn: HttpsURLConnection, expectedPinHex: String?): PinningTrustManager {
        val pinning = PinningTrustManager(normalizePin(expectedPinHex))
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(pinning), null)
        conn.sslSocketFactory = ctx.socketFactory
        // Hostnames on self-signed LAN certs are not authoritative; the pin is.
        conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
        return pinning
    }

    class PinningTrustManager(private val expectedPin: String?) : X509TrustManager {
        var observedPin: String? = null
            private set

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            if (chain.isEmpty()) {
                throw TlsPinException("The family box did not present a security certificate.")
            }
            val pin = sha256Hex(chain[0])
            observedPin = pin
            val expected = expectedPin
            if (expected != null && pin != expected) {
                throw TlsPinException(
                    "This is not your family box. Its security certificate does not match what we saved.",
                )
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}