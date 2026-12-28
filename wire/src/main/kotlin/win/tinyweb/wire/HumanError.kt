package win.tinyweb.wire

import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** This phone has no signed-in identity to send a request with. */
class NotConnectedException : Exception(HumanError.NOT_CONNECTED)

/**
 * The one place failures become words for the screen.
 *
 * Every message here is plain words a parent understands: no HTML, no
 * JSON, no status codes, no exception names. Technical detail belongs
 * in the log (see [detail]); it never reaches the UI.
 */
object HumanError {
    const val NO_CONNECTION: String = "Can't reach the family box. Check it's plugged in and you're online."
    const val BOX_NOT_ANSWERING: String = "The family box isn't answering right now. Try again in a moment."
    const val NOT_A_MEMBER: String = "This phone isn't part of the family yet."
    const val PHONE_TAKEN_OFF: String = "This phone's access was taken away."
    const val PHONE_NEEDS_UPDATE: String = "Update Tinyweb on this phone to keep using it."
    const val NOT_CONNECTED: String = "Not connected to the family box."
    const val SOMETHING_WRONG: String = "Something went wrong. Try again."

    private val httpStatusPattern = Regex("""HTTP\s+(\d{3})""")
    private val statusDigitsPattern = Regex("""\b\d{3}\b""")

    private val connectionPhrases = listOf(
        "unable to resolve host", "failed to connect", "connection refused",
        "connection reset", "connection abort", "network is unreachable",
        "no route to host", "timed out", "timeout", "cannot connect",
        "can't connect", "could not connect", "unreachable",
    )

    private val gatewayPhrases = listOf(
        "bad gateway", "service unavailable", "gateway timeout",
        "cloudflare", "tunnel", "origin unreachable", "host error",
    )

    /** Plain-words message for any failure. Safe to show as-is. */
    fun forThrowable(error: Throwable?): String {
        if (error == null) return SOMETHING_WRONG
        if (error is NotConnectedException) return NOT_CONNECTED
        if (error is NodeUrlMissingException) return NodeUrlGate.MISSING_MESSAGE
        if (error is BoxAddressException) return error.message ?: SOMETHING_WRONG
        if (error is NodeHttpException) return forHttp(error.statusCode, error.responseBody)
        if (error is TlsPinException) {
            val msg = error.message?.trim().orEmpty()
            if (msg.isNotEmpty() && looksLikePlainWords(msg)) return msg
            return SOMETHING_WRONG
        }
        // Connection failures anywhere in the cause chain.
        var cursor: Throwable? = error
        val seen = mutableSetOf<Throwable>()
        while (cursor != null && seen.add(cursor)) {
            if (cursor is ConnectException || cursor is UnknownHostException ||
                cursor is SocketTimeoutException || cursor is SocketException
            ) return NO_CONNECTION
            cursor = cursor.cause
        }
        val text = buildString {
            var c: Throwable? = error
            val s = mutableSetOf<Throwable>()
            while (c != null && s.add(c)) {
                c.message?.let { append(it).append('\n') }
                c = c.cause
            }
        }
        val lower = text.lowercase()
        if (connectionPhrases.any { lower.contains(it) }) return NO_CONNECTION
        // A status buried in a legacy exception message still classifies by kind.
        httpStatusPattern.find(text)?.let { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null) return forHttpStatus(code, text)
        }
        if (gatewayPhrases.any { lower.contains(it) }) return BOX_NOT_ANSWERING
        if (containsHtml(text)) return BOX_NOT_ANSWERING
        PresenceFailure.message(text)?.let { return it }
        val singleLine = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        if (looksLikePlainWords(singleLine)) return singleLine
        return SOMETHING_WRONG
    }

    /** What the box says about this very phone when it no longer answers it, or null for any other failure. */
    fun phoneRefusal(error: Throwable?): String? =
        (error as? NodeHttpException)?.let { phoneRefusal(it.statusCode, it.serverError) }

    private fun phoneRefusal(statusCode: Int, reason: String?): String? =
        if (statusCode != 401) null
        else listOf(PHONE_TAKEN_OFF, PHONE_NEEDS_UPDATE).firstOrNull { it.trimEnd('.') == reason?.trim()?.trimEnd('.') }

    /** Plain-words message for an HTTP failure with a raw response [body]. */
    fun forHttp(statusCode: Int, body: String?): String {
        val reason = safeServerReason(body)
        phoneRefusal(statusCode, reason)?.let { return it }
        if (reason != null) {
            PresenceFailure.message(reason)?.let { return it }
        }
        // A refusal with a code is worded for people, though without its full stop.
        if (statusCode in 400..499 && reason != null && !NodeClient.extractJsonString(body.orEmpty(), "code").isNullOrEmpty()) {
            return if (reason.last() in ".!?") reason else "$reason."
        }
        when {
            statusCode == 401 || statusCode == 403 -> {
                // A specific plain reason from the box wins over the generic line.
                if (reason != null && isSentence(reason)) return reason
                return NOT_A_MEMBER
            }
            statusCode in 500..599 -> return BOX_NOT_ANSWERING
            statusCode in 400..499 -> {
                if (reason != null && isSentence(reason)) return reason
                return SOMETHING_WRONG
            }
            else -> {
                if (body != null && containsHtml(body)) return BOX_NOT_ANSWERING
                if (reason != null && isSentence(reason)) return reason
                return SOMETHING_WRONG
            }
        }
    }

    private fun forHttpStatus(statusCode: Int, rawText: String): String {
        PresenceFailure.message(rawText)?.let { return it }
        return when {
            statusCode == 401 || statusCode == 403 -> NOT_A_MEMBER
            statusCode in 500..599 -> BOX_NOT_ANSWERING
            else -> SOMETHING_WRONG
        }
    }

    /**
     * The box's own short plain reason for a refusal, when it sent one:
     * the JSON `error` field (or a bare body) that is short, plain words.
     * Null when the body is HTML, JSON, technical, or too long to show.
     */
    fun safeServerReason(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val trimmed = body.trim()
        val candidate = NodeClient.extractJsonString(trimmed, "error") ?: trimmed
        val single = candidate.trim()
        if (!looksLikePlainWords(single)) return null
        return single
    }

    /** Server text a caller may classify further (e.g. presence failures), never for display. */
    fun serverText(error: Throwable?): String {
        if (error is NodeHttpException) return error.serverError ?: error.message ?: ""
        return error?.message ?: ""
    }

    /** Technical detail for the log: status, exception kind, a trimmed body snippet. */
    fun detail(error: Throwable?): String {
        if (error == null) return "error=<none>"
        val parts = mutableListOf<String>()
        if (error is NodeHttpException) {
            parts += "status=${error.statusCode}"
            error.serverError?.let { parts += "serverError=${it.take(200)}" }
            val snippet = error.responseBody.trim().replace(Regex("""\s+"""), " ").take(200)
            if (snippet.isNotEmpty() && snippet != error.serverError) parts += "body=${snippet}"
        }
        parts += "exception=${error.javaClass.simpleName}"
        error.message?.let { parts += "message=${it.replace(Regex("""\s+"""), " ").take(200)}" }
        return parts.joinToString(" ")
    }

    /** Technical detail for a raw HTTP failure, for the log. */
    fun detail(statusCode: Int, body: String?): String {
        val snippet = body?.trim()?.replace(Regex("""\s+"""), " ")?.take(200).orEmpty()
        return if (snippet.isEmpty()) "status=$statusCode" else "status=$statusCode body=$snippet"
    }

    internal fun containsHtml(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("<html") || lower.contains("<!doctype") ||
            lower.contains("<head") || lower.contains("<body") || lower.contains("<div")
    }

    /** True when [text] is short plain words safe to show a parent. */
    internal fun looksLikePlainWords(text: String): Boolean {
        if (text.isEmpty() || text.length > 160) return false
        if (text.contains('<') || text.contains('>')) return false
        if (text.contains('{') || text.contains('}') || text.contains('[') || text.contains(']')) return false
        if (text.contains('"') && text.contains(':')) return false
        if (httpStatusPattern.containsMatchIn(text)) return false
        if (statusDigitsPattern.containsMatchIn(text)) return false
        val lower = text.lowercase()
        if (lower.contains("exception") || lower.contains("http ")) return false
        if (lower.contains("failed:") || lower.contains("failed (")) return false
        if (text.contains('\n')) return false
        // Mostly letters, spaces and sentence punctuation.
        val allowed = text.all { it.isLetter() || it.isWhitespace() || it in ".,'’—–-!?;:()/" }
        if (!allowed) return false
        return text.any { it.isLetter() }
    }

    private fun isSentence(text: String): Boolean =
        text.contains(' ') && (text.endsWith('.') || text.endsWith('!') || text.endsWith('?'))
}
