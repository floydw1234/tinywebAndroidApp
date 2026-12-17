package win.tinyweb.wire

/** GET /node/info — box discovery, including the TLS pin when HTTPS is enabled. */
data class NodeInfo(
    val tlsCertSha256: String? = null,
    val status: String? = null,
    val service: String? = null,
    /** The box's own key, by which another box knows it. */
    val nodePubkey: String? = null,
)