package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.TurnCredentialsFetch
import win.tinyweb.wire.TurnIceServer

/** The servers that carry a call when two phones cannot reach each other directly. */
class RelayServers internal constructor(private val host: FeatureHost) {

    private val turnCaches = FamilyStateManifest.TurnCaches()

    /** Relay servers for one call setup: cache, then box; failure or empty → no ICE servers (host only). */
    internal suspend fun fetchRelayServers(): List<TurnIceServer> {
        val id = host.identity() ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        return when (val result = withContext(Dispatchers.IO) {
            TurnCredentialsFetch.resolve(turnCaches.cacheFor(id.memberHex()), now) { host.client().turnCredentials(id) }
        }) {
            is TurnCredentialsFetch.Result.Relay -> {
                val servers = result.credentials.allIceServers()
                android.util.Log.i(CALL_LOG_TAG, "relay: ICE servers included count=${servers.size} (turn=${result.credentials.iceServers.size} stun=${if (result.credentials.stunUrl.isNullOrBlank()) 0 else 1})")
                servers
            }
            is TurnCredentialsFetch.Result.HostOnly -> {
                android.util.Log.i(CALL_LOG_TAG, "relay: relay servers included count=0 (host candidates only, reason=${result.reason})")
                emptyList()
            }
        }
    }
}
