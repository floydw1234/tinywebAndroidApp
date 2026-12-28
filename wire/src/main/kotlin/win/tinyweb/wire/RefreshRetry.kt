package win.tinyweb.wire

import java.io.IOException
import java.security.cert.CertificateException

/** A 2xx reply body did not decode as the expected shape. */
class BodyDecodeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Launch-refresh retry classification, banner kind labels and the
 * retry driver (mirror of iOS `AppModel.isRefreshRetryable` /
 * `refreshErrorKindLabel` / `refreshStep`, AppModel.swift:313-410).
 *
 * Error taxonomy on Android:
 * - transport: any [IOException] in the cause chain (connect, DNS,
 *   socket timeout/reset — all `java.io.IOException` subclasses).
 * - HTTP: [NodeHttpException] (`statusCode`) in the cause chain.
 * - decode: [BodyDecodeException], plus the generic surfaces the
 *   wire parsers actually throw on malformed bodies today —
 *   `IllegalStateException("The family box sent an incomplete
 *   reply…")` from extractors that require a field, and
 *   `IllegalArgumentException` from `ProtoReader`/`Hex` requires
 *   (truncated / varint / hex wording). Unwrapped through the
 *   cause chain, the same approach iOS uses for `TinyWebClientError`.
 * - certificate/pin: [TlsPinException] or [CertificateException]
 *   anywhere in the cause chain (a pin rejection surfaces from
 *   `NodeTlsPin.PinningTrustManager` and `NodeClient` rethrows it
 *   unwrapped; JSSE may wrap it in `SSLHandshakeException` /
 *   [CertificateException]). Checked before everything else and
 *   never retryable, for any step.
 */
object RefreshRetry {

    /** Backoff between attempts (after the initial attempt): 4 retries. */
    val BACKOFF_MS: List<Long> = listOf(2_000L, 4_000L, 8_000L, 16_000L)

    private fun chain(error: Throwable?): List<Throwable> {
        val out = mutableListOf<Throwable>()
        var cur = error
        val seen = mutableSetOf<Throwable>()
        while (cur != null && seen.add(cur)) {
            out += cur
            cur = cur.cause
        }
        return out
    }

    /** Certificate/pin refusal, however it surfaces. Checked first everywhere. */
    fun isCertificateOrPinError(error: Throwable?): Boolean =
        chain(error).any { it is TlsPinException || it is CertificateException }

    /** Transport failure: an [IOException] in the chain (pin errors excluded by callers checking cert first). */
    fun isTransportError(error: Throwable?): Boolean =
        chain(error).any { it is IOException }

    /** Body-decode failure (see class doc for the exact surfaces classified). */
    fun isBodyDecodeError(error: Throwable?): Boolean =
        chain(error).any { e ->
            when {
                e is BodyDecodeException -> true
                e is IllegalStateException ->
                    e.message?.contains("incomplete reply") == true
                e is IllegalArgumentException -> {
                    val m = e.message ?: ""
                    m.contains("truncated") || m.contains("varint too long") ||
                        m.contains("hex string") || m.contains("invalid hex")
                }
                else -> false
            }
        }

    /** The HTTP failure in the chain, if any. */
    fun httpError(error: Throwable?): NodeHttpException? =
        chain(error).filterIsInstance<NodeHttpException>().firstOrNull()

    /**
     * Whether one failed attempt may be retried. Transport failures
     * retry for ALL steps; idempotent (read-only GET) steps additionally
     * retry HTTP 502/503/504 and body-decode failures. Certificate/pin
     * errors are never retryable. Write steps get no extended retry.
     */
    fun isRefreshRetryable(error: Throwable?, idempotent: Boolean): Boolean {
        if (error == null) return false
        if (isCertificateOrPinError(error)) return false
        if (isTransportError(error)) return true
        if (!idempotent) return false
        httpError(error)?.let { return it.statusCode == 502 || it.statusCode == 503 || it.statusCode == 504 }
        if (isBodyDecodeError(error)) return true
        return false
    }

    /** Short plain-language kind label for the banner, or null when no kind can be determined. */
    fun errorKindLabel(error: Throwable?): String? {
        if (error == null) return null
        if (isCertificateOrPinError(error)) return "security check failed"
        httpError(error)?.let { http ->
            return when (http.statusCode) {
                502, 503, 504 -> "server busy"
                404 -> "not found"
                else -> "server error"
            }
        }
        if (isBodyDecodeError(error)) return "garbled reply"
        if (isTransportError(error)) return "connection problem"
        return null
    }

    /** The banner line for [failures] (step name to final error), or null when empty. */
    fun bannerText(failures: List<Pair<String, Throwable?>>): String? {
        if (failures.isEmpty()) return null
        // The box no longer answers this phone: say that, not a list of what is missing.
        failures.firstNotNullOfOrNull { (_, error) -> HumanError.phoneRefusal(error) }?.let { return it }
        val entries = failures.joinToString(", ") { (name, error) ->
            val kind = errorKindLabel(error)
            if (kind != null) "$name ($kind)" else name
        }
        return "Some things could not be loaded: $entries. Pull to refresh to try again."
    }
}

/**
 * Synchronous retry driver with an injectable sleep seam (tests pass
 * a recorder instead of sleeping real seconds). Returns the final
 * error, or null on success.
 */
class RefreshStepRunner(private val sleepMs: (Long) -> Unit = { Thread.sleep(it) }) {

    /** Runs [block] with retry per [RefreshRetry.isRefreshRetryable]: at most 1 + 4 attempts. */
    fun runStep(idempotent: Boolean, block: () -> Unit): Throwable? {
        for (attempt in 0..RefreshRetry.BACKOFF_MS.size) {
            try {
                block()
                return null
            } catch (e: Throwable) {
                if (attempt == RefreshRetry.BACKOFF_MS.size ||
                    !RefreshRetry.isRefreshRetryable(e, idempotent)
                ) return e
                sleepMs(RefreshRetry.BACKOFF_MS[attempt])
            }
        }
        return null
    }

    /** One single attempt, no retry: the post-pass re-run. */
    fun runOnce(block: () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (e: Throwable) {
            e
        }
}
