package win.tinyweb.wire

data class SyncPeerStatus(
    val hostname: String,
    val apiPort: Int,
    val trusted: Boolean,
    val lastRoundUnix: Long?,
    val inSync: Boolean?,
    val pulled: Long?,
    val refused: Long?,
    val blobs: Long?,
    val blobsRefused: Long?,
    val error: String?,
)

data class SyncStatus(
    val ownRecords: Long,
    val ownBlobs: Long,
    val peers: List<SyncPeerStatus>,
)

fun parseSyncStatus(json: String): SyncStatus {
    val peers = NodeClient.extractJsonObjects(json, "peers").map { obj ->
        SyncPeerStatus(
            hostname = NodeClient.extractJsonString(obj, "hostname") ?: "",
            apiPort = (NodeClient.extractJsonLong(obj, "api_port") ?: 0).toInt(),
            trusted = NodeClient.extractJsonBool(obj, "trusted") ?: false,
            lastRoundUnix = NodeClient.extractJsonLong(obj, "last_round_unix"),
            inSync = NodeClient.extractJsonBool(obj, "in_sync"),
            pulled = NodeClient.extractJsonLong(obj, "pulled"),
            refused = NodeClient.extractJsonLong(obj, "refused"),
            blobs = NodeClient.extractJsonLong(obj, "blobs"),
            blobsRefused = NodeClient.extractJsonLong(obj, "blobs_refused"),
            error = NodeClient.extractJsonString(obj, "error"),
        )
    }
    return SyncStatus(
        ownRecords = NodeClient.extractJsonLong(json, "own_records") ?: 0L,
        ownBlobs = NodeClient.extractJsonLong(json, "own_blobs") ?: 0L,
        peers = peers,
    )
}

/** Plain detail line for a peer's last sync round (Utility Room copy). */
fun syncPeerDetailLine(peer: SyncPeerStatus): String {
    if (peer.inSync == true) return "In sync"
    if (!peer.error.isNullOrBlank()) return peer.error
    val pulled = peer.pulled ?: 0L
    val refused = peer.refused ?: 0L
    val base = "Pulled $pulled · Refused $refused"
    val blobs = peer.blobs
    return if (blobs != null && blobs != 0L) "$base · $blobs photos/files" else base
}