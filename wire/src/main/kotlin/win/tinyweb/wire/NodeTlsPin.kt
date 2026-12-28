package win.tinyweb.wire

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Pin mismatch or missing TLS identity from the family box. Message is plain words for the UI. */
class TlsPinException(message: String) : Exception(message)

/**
 * TLS trust for the family box. A publicly trusted certificate for the
 * connection hostname (for example the Cloudflare edge cert for a
 * tinyweb.win name) is accepted on its own — a stored pin never
 * overrides or rejects it. The stored pin is only a fallback anchor when
 * system trust fails (self-signed box cert on a direct route). With
 * neither, there is no telling the box from someone posing as it, so the
 * connection is refused before anything is sent, as on the iPhone.
 */
object NodeTlsPin {
    private val hex64 = Regex("^[0-9a-f]{64}$")

    const val MISMATCH_PLAIN_MESSAGE: String =
        "The box at this address does not match this family's box. Try again in a moment, or check the box address with a family member."
    const val UNPARSABLE_CERTIFICATE_MESSAGE: String =
        "Could not reach the box to check it. Try again in a moment."
    const val NO_SETUP_PIN_MESSAGE: String =
        "Could not check this box, so this phone did not join. Try again in a moment, or check the box address with a family member."

    const val UNKNOWN_BOX_MESSAGE: String =
        "This phone could not make sure it reached the right box, so it sent nothing. Try again on another connection, or check the box address with a family member."

    enum class PinDecision {
        NOT_APPLICABLE,
        ACCEPT,
        REJECT_MISMATCH,
        REJECT_UNPARSEABLE,
    }

    fun normalizePin(hex: String?): String? =
        hex?.trim()?.lowercase()?.replace(":", "")?.replace(" ", "")?.takeIf { hex64.matches(it) }

    fun sha256Hex(cert: X509Certificate): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(cert.encoded)).lowercase()

    fun isBoxHost(requestHost: String, baseHost: String): Boolean {
        val box = baseHost.trim().lowercase()
        if (box.isEmpty()) return false
        return requestHost.trim().lowercase() == box
    }

    /**
     * Pure trust decision (mirrors iOS `TlsPinning.evaluatePin`). System trust
     * for the exact hostname wins outright; only when it fails does the pin decide.
     */
    fun evaluatePin(
        requestHost: String,
        baseHost: String,
        expectedFingerprint: String?,
        presentedFingerprint: String?,
        systemTrustPassed: Boolean,
    ): PinDecision {
        if (!isBoxHost(requestHost, baseHost)) return PinDecision.NOT_APPLICABLE
        if (systemTrustPassed) return PinDecision.ACCEPT
        val expected = normalizePin(expectedFingerprint) ?: return PinDecision.NOT_APPLICABLE
        val actual = normalizePin(presentedFingerprint) ?: return PinDecision.REJECT_UNPARSEABLE
        return if (expected == actual) PinDecision.ACCEPT else PinDecision.REJECT_MISMATCH
    }

    /**
     * Pin learned at setup (mirrors iOS `TlsPinning.learnedSetupPin`, where the
     * presented leaf only exists after a trusted capture): the presented leaf
     * may be saved only when its handshake passed system trust. When system
     * trust failed, nothing presented is recorded and the box's published
     * fingerprint is the learned pin; with neither, nothing is learned.
     */
    fun learnedSetupPin(presented: String?, published: String?, systemTrustPassed: Boolean): String? =
        if (systemTrustPassed) normalizePin(presented) ?: normalizePin(published)
        else normalizePin(published)

    /**
     * A first join on an HTTPS box must end with a learned pin: the learned
     * pin itself, or a plain failure when neither a trusted presented leaf
     * nor a published fingerprint exists. Never an unvetted leaf.
     */
    fun requireLearnedSetupPin(learned: String?): String =
        normalizePin(learned) ?: throw TlsPinException(NO_SETUP_PIN_MESSAGE)

    /** Reply `tls_cert_sha256` never creates or replaces a stored pin. */
    fun pinAfterReply(existing: String?, reply: String?): String? = normalizePin(existing)

    /**
     * The pin to store after a verified rotation: the observed leaf when the
     * handshake passed system trust and presents a different valid pin than
     * [storedPin]. Null when nothing verified changed — including every
     * unverified mismatch, which refuses instead (never fail open).
     */
    fun verifiedRotationPin(storedPin: String?, observedPin: String?, systemTrustPassed: Boolean): String? {
        if (!systemTrustPassed) return null
        val observed = normalizePin(observedPin) ?: return null
        return observed.takeIf { it != normalizePin(storedPin) }
    }

    /**
     * Pick the pin to store after a HTTPS response. When the route passed system
     * trust, a stale stored pin must not block learning or persistence: a
     * verified rotation replaces it with the observed leaf.
     */
    fun pinAfterTlsResponse(
        storedPin: String?,
        observedPin: String?,
        jsonPin: String?,
        systemTrustPassed: Boolean,
    ): String? {
        val stored = normalizePin(storedPin)
        val observed = normalizePin(observedPin)
        val json = normalizePin(jsonPin)
        val afterReply = pinAfterReply(stored, json)
        if (systemTrustPassed) {
            verifiedRotationPin(stored, observed, systemTrustPassed)?.let { return it }
            return afterReply ?: learnedSetupPin(observed, json, systemTrustPassed = true)
        }
        if (stored != null && observed != null && stored != observed) {
            throw TlsPinException(MISMATCH_PLAIN_MESSAGE)
        }
        // Untrusted handshake: an established pin stands; a first join learns
        // only the published fingerprint, never the presented leaf.
        return afterReply ?: learnedSetupPin(observed, json, systemTrustPassed = false)
    }

    /** @deprecated Prefer [pinAfterTlsResponse]; kept for tests calling the old name. */
    fun resolvePin(storedPin: String?, observedPin: String?, jsonPin: String?): String? =
        pinAfterTlsResponse(storedPin, observedPin, jsonPin, systemTrustPassed = false)

    private fun defaultTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as java.security.KeyStore?)
        return factory.trustManagers.first { it is X509TrustManager } as X509TrustManager
    }

    /** Configure [conn] for HTTPS to the family box; returns a trust manager that records the peer pin. */
    fun apply(
        conn: HttpsURLConnection, expectedPinHex: String?, peerHost: String, onlyPin: Boolean = false,
    ): PinningTrustManager {
        val defaultTm = defaultTrustManager()
        val pinning = PinningTrustManager(normalizePin(expectedPinHex), peerHost, defaultTm, onlyPin)
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(pinning), null)
        conn.sslSocketFactory = ctx.socketFactory
        conn.hostnameVerifier = HostnameVerifier { host, session ->
            if (pinning.systemTrustPassed) {
                HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
            } else {
                true
            }
        }
        return pinning
    }

    class PinningTrustManager(
        private val expectedPin: String?,
        private val peerHost: String,
        private val defaultTm: X509TrustManager,
        /** Public trust counts for nothing here ([BoxPlace.onlyPin]). */
        private val onlyPin: Boolean = false,
    ) : X509TrustManager {
        var observedPin: String? = null
            private set

        var systemTrustPassed: Boolean = false
            private set

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            if (chain.isEmpty()) {
                throw TlsPinException(UNPARSABLE_CERTIFICATE_MESSAGE)
            }
            val pin = sha256Hex(chain[0])
            observedPin = pin
            val systemOk = !onlyPin && try {
                defaultTm.checkServerTrusted(chain, authType)
                true
            } catch (_: CertificateException) {
                false
            }
            systemTrustPassed = systemOk
            when (
                evaluatePin(
                    requestHost = peerHost,
                    baseHost = peerHost,
                    expectedFingerprint = expectedPin,
                    presentedFingerprint = pin,
                    systemTrustPassed = systemOk,
                )
            ) {
                PinDecision.ACCEPT -> return
                // No saved pin to vouch for a certificate the system doesn't trust.
                PinDecision.NOT_APPLICABLE -> throw TlsPinException(UNKNOWN_BOX_MESSAGE)
                PinDecision.REJECT_UNPARSEABLE -> throw TlsPinException(UNPARSABLE_CERTIFICATE_MESSAGE)
                PinDecision.REJECT_MISMATCH -> throw TlsPinException(MISMATCH_PLAIN_MESSAGE)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}