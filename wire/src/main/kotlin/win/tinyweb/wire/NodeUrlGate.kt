package win.tinyweb.wire

/**
 * The one place a family box base URL is resolved for wire/push.
 * Persisted [nodeBaseUrl] wins; else an in-memory draft from a scan.
 * Never invents a default host.
 */
object NodeUrlGate {
    const val MISSING_MESSAGE: String =
        "This family's box address isn't set yet. Scan a code from your family box to continue."

    fun resolvedBaseUrl(nodeBaseUrl: String, draftNodeUrl: String = ""): String? {
        val persisted = nodeBaseUrl.trim()
        if (persisted.isNotEmpty()) return persisted
        val draft = draftNodeUrl.trim()
        if (draft.isNotEmpty()) return draft
        return null
    }
}

/** Wire or push was attempted with no resolved family box URL. */
class NodeUrlMissingException : Exception(NodeUrlGate.MISSING_MESSAGE)