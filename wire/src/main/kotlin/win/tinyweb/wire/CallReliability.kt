package win.tinyweb.wire

/** One relay (TURN) entry from GET /calls/turn-credentials. Credentials stay in memory only. */
data class TurnIceServer(
    val urls: List<String>,
    val username: String = "",
    val credential: String = "",
)

data class TurnCredentials(
    val iceServers: List<TurnIceServer> = emptyList(),
    val fetchedAt: Long = 0L,
    val stunUrl: String? = null,
) {
    fun hasIceConfiguration(): Boolean =
        iceServers.isNotEmpty() || !stunUrl.isNullOrBlank()

    /** TURN relays plus the box STUN URL when the credentials response includes one. */
    fun allIceServers(): List<TurnIceServer> {
        val out = iceServers.toMutableList()
        stunUrl?.trim()?.takeIf { it.isNotEmpty() }?.let {
            out.add(0, TurnIceServer(listOf(it)))
        }
        return out
    }
}

/** In-memory cache for TURN credentials, valid for up to [TTL_SECONDS] from fetch time. */
class TurnCredentialsCache(private val ttlSeconds: Long = TTL_SECONDS) {
    private var cached: TurnCredentials? = null
    private var cachedAtSeconds: Long = 0L

    @Synchronized
    fun get(nowSeconds: Long): TurnCredentials? {
        val c = cached ?: return null
        if (nowSeconds - cachedAtSeconds >= ttlSeconds) {
            cached = null
            return null
        }
        return c
    }

    @Synchronized
    fun put(credentials: TurnCredentials, nowSeconds: Long) {
        cached = credentials
        cachedAtSeconds = nowSeconds
    }

    @Synchronized
    fun clear() {
        cached = null
        cachedAtSeconds = 0L
    }

    companion object {
        const val TTL_SECONDS: Long = 3600L
    }
}

object TurnCredentialsFetch {
    sealed class Result {
        data class Relay(val credentials: TurnCredentials) : Result()
        /** No relay servers from the box; ICE list stays empty (host candidates only). */
        data class HostOnly(val reason: String) : Result()
    }

    /**
     * Resolve relay servers for one call setup: cache first, then [fetcher].
     * Any fetch failure (including a box 503 surfaced as an exception) or an
     * empty response yields [Result.HostOnly] — the call is never blocked, but
     * no outside ICE servers are used.
     */
    fun resolve(
        cache: TurnCredentialsCache,
        nowSeconds: Long,
        fetcher: () -> TurnCredentials,
    ): Result {
        cache.get(nowSeconds)?.let { return Result.Relay(it) }
        return try {
            val fresh = fetcher()
            if (!fresh.hasIceConfiguration()) {
                Result.HostOnly("empty")
            } else {
                cache.put(fresh, nowSeconds)
                Result.Relay(fresh)
            }
        } catch (e: Exception) {
            Result.HostOnly(e.message ?: "fetch-failed")
        }
    }
}

/** Ensure the Opus fmtp in an SDP carries in-band FEC and DTX. */
object SdpAudioProtection {
    fun apply(sdp: String): String {
        if (sdp.isEmpty()) return sdp
        val hadTrailingNewline = sdp.endsWith("\n")
        val rawLines = sdp.split('\n').map { it.removeSuffix("\r") }
        val lines = if (hadTrailingNewline && rawLines.isNotEmpty() && rawLines.last().isEmpty()) rawLines.dropLast(1) else rawLines

        // Find audio section payload types and the Opus payload type.
        var inAudio = false
        val opusPayloads = mutableSetOf<String>()
        var rtpmapIndexByPayload = mutableMapOf<String, Int>()
        for ((idx, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("m=")) {
                inAudio = trimmed.startsWith("m=audio")
                continue
            }
            if (inAudio && trimmed.startsWith("a=rtpmap:")) {
                val rest = trimmed.removePrefix("a=rtpmap:")
                val pt = rest.substringBefore(' ').trim()
                val encoding = rest.substringAfter(' ', "").trim().lowercase()
                if (encoding.startsWith("opus/")) {
                    opusPayloads.add(pt)
                    rtpmapIndexByPayload[pt] = idx
                }
            }
        }
        if (opusPayloads.isEmpty()) return sdp

        val out = lines.toMutableList()
        val insertedAfter = mutableSetOf<String>()
        // Rewrite existing fmtp lines for Opus payloads (search whole audio section).
        inAudio = false
        for (idx in out.indices) {
            val trimmed = out[idx].trim()
            if (trimmed.startsWith("m=")) {
                inAudio = trimmed.startsWith("m=audio")
                continue
            }
            if (inAudio && trimmed.startsWith("a=fmtp:")) {
                val rest = trimmed.removePrefix("a=fmtp:")
                val pt = rest.substringBefore(' ').trim()
                if (pt in opusPayloads) {
                    out[idx] = "a=fmtp:$pt ${ensureParams(rest.substringAfter(' ', ""))}"
                    insertedAfter.add(pt)
                }
            }
        }
        // Insert a fmtp line after rtpmap for Opus payloads that had none.
        // Insert from bottom up so indices stay valid.
        val missing = opusPayloads.filter { it !in insertedAfter }.sortedByDescending { rtpmapIndexByPayload[it] ?: 0 }
        for (pt in missing) {
            val at = rtpmapIndexByPayload[pt] ?: continue
            out.add(at + 1, "a=fmtp:$pt minptime=10;useinbandfec=1;usedtx=1")
        }
        val joined = out.joinToString("\r\n")
        return if (hadTrailingNewline) joined + "\r\n" else joined
    }

    private fun ensureParams(params: String): String {
        val parts = params.split(';').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        fun setParam(key: String, value: String) {
            val i = parts.indexOfFirst { it.substringBefore('=').trim().equals(key, ignoreCase = true) }
            if (i >= 0) parts[i] = "$key=$value" else parts.add("$key=$value")
        }
        if (parts.none { it.substringBefore('=').trim().equals("minptime", true) }) parts.add(0, "minptime=10")
        setParam("useinbandfec", "1")
        setParam("usedtx", "1")
        return parts.joinToString(";")
    }
}

/** Quality label from the worst of jitter / loss / RTT. */
object CallQuality {
    enum class Label(val text: String) { GOOD("Good"), WEAK("Weak"), POOR("Poor") }

    fun label(jitterMs: Double?, lossPct: Double?, rttMs: Double?): Label {
        val j = jitterMs ?: 0.0
        val l = lossPct ?: 0.0
        val r = rttMs ?: 0.0
        return when {
            j > 100.0 || l > 20.0 || r > 300.0 -> Label.POOR
            j > 50.0 || l > 10.0 || r > 150.0 -> Label.WEAK
            else -> Label.GOOD
        }
    }

    /** Winning candidate type -> path: relay is relayed, host/srflx (and unknown) are direct. */
    fun pathFor(candidateType: String?): String =
        if (candidateType?.trim()?.lowercase() == "relay") "relayed" else "direct"
}

data class CallQualitySample(
    val jitterMs: Double? = null,
    val lossPct: Double? = null,
    val rttMs: Double? = null,
    val candidateType: String? = null,
) {
    val label: CallQuality.Label get() = CallQuality.label(jitterMs, lossPct, rttMs)
    val path: String get() = CallQuality.pathFor(candidateType)
}

data class CallStatsSummary(
    val callId: String,
    val role: String,
    val durationSeconds: Long,
    val path: String,
    val packetsLostPct: Double,
    val jitterMs: Double,
    val rttMs: Double,
    val endedReason: String,
    /** This device's pubkey hex; empty omits the key (box fallback), like iOS. */
    val devicePubkey: String = "",
) {
    fun toJson(): String = buildString {
        append("{")
        append("\"call_id\":\"${NodeClient.jsonEscapeValue(callId)}\",")
        append("\"role\":\"${NodeClient.jsonEscapeValue(role)}\",")
        append("\"duration_seconds\":$durationSeconds,")
        append("\"path\":\"${NodeClient.jsonEscapeValue(path)}\",")
        append("\"packets_lost_pct\":${formatNumber(packetsLostPct)},")
        append("\"jitter_ms\":${formatNumber(jitterMs)},")
        append("\"rtt_ms\":${formatNumber(rttMs)},")
        append("\"ended_reason\":\"${NodeClient.jsonEscapeValue(endedReason)}\"")
        if (devicePubkey.isNotEmpty()) {
            append(",\"device_pubkey\":\"${NodeClient.jsonEscapeValue(devicePubkey)}\"")
        }
        append("}")
    }

    fun logLine(): String =
        "call stats call=${callId.take(8)} role=$role duration=${durationSeconds}s path=$path lossPct=${formatNumber(packetsLostPct)} jitterMs=${formatNumber(jitterMs)} rttMs=${formatNumber(rttMs)} ended=$endedReason"

    companion object {
        fun formatNumber(v: Double): String {
            if (!v.isFinite()) return "0"
            val rounded = kotlin.math.round(v * 10.0) / 10.0
            return if (rounded == kotlin.math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
        }
    }
}

/** Accumulates samples during one call and builds the end-of-call summary. */
class CallStatsTracker(
    val callIdHex: String,
    val role: String,
    private val startedAtSeconds: Long,
) {
    var lastSample: CallQualitySample? = null
        private set
    var sampleCount: Int = 0
        private set

    fun addSample(sample: CallQualitySample) {
        lastSample = sample
        sampleCount++
    }

    fun summary(endedReason: String, nowSeconds: Long, devicePubkeyHex: String = ""): CallStatsSummary {
        val s = lastSample
        return CallStatsSummary(
            callId = callIdHex,
            role = role,
            durationSeconds = (nowSeconds - startedAtSeconds).coerceAtLeast(0L),
            path = s?.path ?: "direct",
            packetsLostPct = s?.lossPct ?: 0.0,
            jitterMs = s?.jitterMs ?: 0.0,
            rttMs = s?.rttMs ?: 0.0,
            endedReason = endedReason,
            devicePubkey = devicePubkeyHex,
        )
    }
}
