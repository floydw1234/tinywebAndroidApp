package win.tinyweb.wire

/**
 * Watch Together (living-room TV): TvState (169, TWTV), CouchSeat
 * (170, TWSEAT) and CouchChat (171, TWCHAT). Signed-not-encrypted
 * records in the clear envelope house style (events/locations/watch).
 * There is ONE TV; while playing, clients advance the position
 * locally from (position_seconds, stamped_at).
 */

/** TvState (content.proto fields 1-12). Empty item_id + "off" = TV off. */
data class TvState(
    val itemId: ByteArray = ByteArray(0),
    val status: String = "off",
    val positionSeconds: Long = 0L,
    val stampedAt: Long = 0L,
    val remoteMemberPubkey: ByteArray = ByteArray(0),
    val remoteDevicePubkey: ByteArray = ByteArray(0),
    val sessionId: ByteArray = ByteArray(0),
    val updatedAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
    val playbackRate: Double = 0.0,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, itemId),
        ProtoWriter.stringField(2, status),
        ProtoWriter.varintField(3, positionSeconds),
        ProtoWriter.varintField(4, stampedAt),
        ProtoWriter.bytesField(5, remoteMemberPubkey),
        ProtoWriter.bytesField(6, remoteDevicePubkey),
        ProtoWriter.bytesField(7, sessionId),
        ProtoWriter.varintField(8, updatedAt),
        ProtoWriter.bytesField(9, actorMemberPubkey),
        ProtoWriter.bytesField(10, actorDevicePubkey),
        ProtoWriter.bytesField(11, signature),
        ProtoWriter.doubleField(12, playbackRate),
    )

    companion object {
        fun parse(bytes: ByteArray): TvState {
            var item = ByteArray(0); var status = ""; var pos = 0L; var stamped = 0L
            var rm = ByteArray(0); var rd = ByteArray(0); var session = ByteArray(0)
            var updated = 0L; var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0)
            var playback = 0.0
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> item = r.readBytes()
                    2 -> status = String(r.readBytes(), Charsets.UTF_8)
                    3 -> pos = r.readVarintValue()
                    4 -> stamped = r.readVarintValue()
                    5 -> rm = r.readBytes()
                    6 -> rd = r.readBytes()
                    7 -> session = r.readBytes()
                    8 -> updated = r.readVarintValue()
                    9 -> am = r.readBytes()
                    10 -> ad = r.readBytes()
                    11 -> sig = r.readBytes()
                    12 -> playback = java.lang.Double.longBitsToDouble(r.readFixed64())
                    else -> r.skip(wt)
                }
            }
            return TvState(item, status, pos, stamped, rm, rd, session, updated, am, ad, sig, playback)
        }
    }
}

/** CouchSeat (content.proto fields 1-6). seated=false is the leave tombstone. */
data class CouchSeat(
    val sessionId: ByteArray = ByteArray(0),
    val seated: Boolean = false,
    val updatedAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, sessionId),
        ProtoWriter.boolField(2, seated),
        ProtoWriter.varintField(3, updatedAt),
        ProtoWriter.bytesField(4, actorMemberPubkey),
        ProtoWriter.bytesField(5, actorDevicePubkey),
        ProtoWriter.bytesField(6, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): CouchSeat {
            var session = ByteArray(0); var seated = false; var updated = 0L
            var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> session = r.readBytes()
                    2 -> seated = r.readVarintValue() != 0L
                    3 -> updated = r.readVarintValue()
                    4 -> am = r.readBytes()
                    5 -> ad = r.readBytes()
                    6 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return CouchSeat(session, seated, updated, am, ad, sig)
        }
    }
}

/** CouchChat (content.proto fields 1-8). kind = "text" | "remote_request"; text <= 500 chars. */
data class CouchChat(
    val sessionId: ByteArray = ByteArray(0),
    val messageId: ByteArray = ByteArray(0),
    val kind: String = "text",
    val text: String = "",
    val createdAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, sessionId),
        ProtoWriter.bytesField(2, messageId),
        ProtoWriter.stringField(3, kind),
        ProtoWriter.stringField(4, text),
        ProtoWriter.varintField(5, createdAt),
        ProtoWriter.bytesField(6, actorMemberPubkey),
        ProtoWriter.bytesField(7, actorDevicePubkey),
        ProtoWriter.bytesField(8, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): CouchChat {
            var session = ByteArray(0); var msg = ByteArray(0); var kind = ""; var text = ""
            var created = 0L; var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> session = r.readBytes()
                    2 -> msg = r.readBytes()
                    3 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    4 -> text = String(r.readBytes(), Charsets.UTF_8)
                    5 -> created = r.readVarintValue()
                    6 -> am = r.readBytes()
                    7 -> ad = r.readBytes()
                    8 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return CouchChat(session, msg, kind, text, created, am, ad, sig)
        }
    }
}

/** GET /watch/tv row (hex ids). The documented off shape has empty hex fields and status "off". */
data class TvStateRow(
    val itemIdHex: String, val status: String, val positionSeconds: Long, val stampedAt: Long,
    val remoteMemberHex: String, val remoteDeviceHex: String, val sessionIdHex: String,
    val updatedAt: Long, val actorMemberHex: String, val actorDeviceHex: String,
    val playbackRate: Double = 1.0,
) {
    val isOn: Boolean get() = status != "off" && itemIdHex.isNotEmpty()
}

/** GET /watch/couch row: one currently-seated member (fresh within 120 s). */
data class CouchSeatRow(val memberHex: String, val updatedAt: Long)

/** GET /watch/chat row. */
data class CouchChatRow(
    val messageIdHex: String, val memberHex: String, val kind: String,
    val text: String, val createdAt: Long,
)

object Tv {
    const val MAX_CHAT_CHARS: Int = 500
    const val KIND_TEXT: String = "text"
    const val KIND_REMOTE_REQUEST: String = "remote_request"
    const val PLAYBACK_RATE_MIN: Double = 0.25
    const val PLAYBACK_RATE_MAX: Double = 4.0
    const val PLAYBACK_RATE_DEFAULT: Double = 1.0
    val PLAYBACK_RATES: List<Double> = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)

    private fun recordEnvelope(actor: Identity, contentType: Int, timestamp: Long, payload: ByteArray): Envelope {
        val header = EnvelopeHeader(1, contentType, 1, timestamp, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /**
     * TV-state envelope. Actor fields are filled from [actor]; an empty
     * remote pair defaults to the actor (turn-on / self-hold), matching
     * the Rust builder. Header timestamp is the record's updated_at.
     */
    fun buildTvStateEnvelope(actor: Identity, state: TvState): Envelope {
        val filled = state.copy(
            remoteMemberPubkey = if (state.remoteMemberPubkey.isEmpty()) actor.memberPubkey else state.remoteMemberPubkey,
            remoteDevicePubkey = if (state.remoteDevicePubkey.isEmpty()) actor.devicePubkey else state.remoteDevicePubkey,
            actorMemberPubkey = actor.memberPubkey, actorDevicePubkey = actor.devicePubkey,
        )
        val effective = TvMath.playbackRateEffective(filled.playbackRate)
        require(effective in PLAYBACK_RATE_MIN..PLAYBACK_RATE_MAX) {
            "playback_rate must be between $PLAYBACK_RATE_MIN and $PLAYBACK_RATE_MAX"
        }
        val wireRecord = filled.copy(playbackRate = TvMath.wirePlaybackRate(effective))
        val sig = Crypto.ed25519Sign(Digests.tvStateDigest(wireRecord), actor.deviceSecret)
        val record = wireRecord.copy(signature = sig)
        return recordEnvelope(actor, ContentTypes.TV_STATE, record.updatedAt, record.serialize())
    }

    fun verifyTvState(record: TvState): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.tvStateDigest(record), record.actorDevicePubkey)
    }

    /** Seat envelope; header timestamp is the seat's updated_at. A member seats only themselves. */
    fun buildCouchSeatEnvelope(actor: Identity, sessionId: ByteArray, seated: Boolean, updatedAt: Long): Envelope {
        val unsigned = CouchSeat(sessionId, seated, updatedAt, actor.memberPubkey, actor.devicePubkey)
        val sig = Crypto.ed25519Sign(Digests.couchSeatDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        return recordEnvelope(actor, ContentTypes.COUCH_SEAT, record.updatedAt, record.serialize())
    }

    fun verifyCouchSeat(record: CouchSeat): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.couchSeatDigest(record), record.actorDevicePubkey)
    }

    /** Chat envelope; header timestamp is the line's created_at. Text is capped at 500 chars (server enforces; clients trim-check first). */
    fun buildCouchChatEnvelope(actor: Identity, sessionId: ByteArray, messageId: ByteArray, kind: String, text: String, createdAt: Long): Envelope {
        require(text.length <= MAX_CHAT_CHARS) { "Couch chat lines are at most $MAX_CHAT_CHARS characters." }
        val unsigned = CouchChat(sessionId, messageId, kind, text, createdAt, actor.memberPubkey, actor.devicePubkey)
        val sig = Crypto.ed25519Sign(Digests.couchChatDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        return recordEnvelope(actor, ContentTypes.COUCH_CHAT, record.createdAt, record.serialize())
    }

    fun verifyCouchChat(record: CouchChat): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.couchChatDigest(record), record.actorDevicePubkey)
    }
}

/** Live-position, authority and drift math (pure, JVM-testable). */
object TvMath {
    /** Resync when local playback drifts more than this from the live TV position. */
    const val DRIFT_THRESHOLD_SECONDS: Long = 2L

    fun playbackRateEffective(rate: Double): Double =
        if (rate == 0.0) Tv.PLAYBACK_RATE_DEFAULT else rate

    fun isValidPlaybackRate(rate: Double): Boolean {
        val effective = playbackRateEffective(rate)
        return effective >= Tv.PLAYBACK_RATE_MIN && effective <= Tv.PLAYBACK_RATE_MAX
    }

    /** On-wire value: default 1.0× is omitted (0.0). */
    fun wirePlaybackRate(effective: Double): Double =
        if (effective == Tv.PLAYBACK_RATE_DEFAULT) 0.0 else effective

    /** Live position: playing advances from stamped_at × playback rate; paused/off stay at position_seconds. */
    fun livePositionSeconds(state: TvStateRow, nowSeconds: Long): Long =
        livePositionSeconds(state.status, state.positionSeconds, state.stampedAt, state.playbackRate, nowSeconds)

    fun livePositionSeconds(state: TvState, nowSeconds: Long): Long =
        livePositionSeconds(state.status, state.positionSeconds, state.stampedAt, state.playbackRate, nowSeconds)

    fun livePositionSeconds(
        status: String, positionSeconds: Long, stampedAt: Long, playbackRate: Double, nowSeconds: Long,
    ): Long {
        if (status != "playing") return positionSeconds
        if (nowSeconds <= stampedAt) return positionSeconds
        val elapsed = (nowSeconds - stampedAt).toDouble() * playbackRateEffective(playbackRate)
        return positionSeconds + elapsed.toLong()
    }

    /** Exact member+device match against the held remote pair. */
    fun isRemoteHolder(state: TvStateRow, memberHex: String, deviceHex: String): Boolean =
        state.isOn && state.remoteMemberHex.equals(memberHex, ignoreCase = true) &&
            state.remoteDeviceHex.equals(deviceHex, ignoreCase = true)

    /**
     * Client-side control enablement mirroring the server authority:
     * TV off -> any enrolled member may turn it on; TV on -> only the
     * holder (exact member+device) or a household parent. The client
     * cannot know parenthood locally, so a non-holder parent attempt
     * goes through the publish path and a server 403 is surfaced.
     */
    fun canControl(state: TvStateRow, memberHex: String, deviceHex: String, isParent: Boolean = false): Boolean =
        if (!state.isOn) true else isRemoteHolder(state, memberHex, deviceHex) || isParent

    /** A publish naming a different member than the actor as remote holder is a pass. */
    fun isPass(state: TvStateRow, actorMemberHex: String): Boolean =
        state.isOn && !state.remoteMemberHex.equals(actorMemberHex, ignoreCase = true)

    /** Drift correction: seek only past the threshold, never constant micro-seeks. */
    fun shouldResync(localPositionSeconds: Long, livePositionSeconds: Long): Boolean =
        kotlin.math.abs(localPositionSeconds - livePositionSeconds) > DRIFT_THRESHOLD_SECONDS

    /**
     * Skip/seek clamp (mirrors iOS PlayerSeekMath): current + delta
     * clamped to [0, runtime]; an unknown runtime (<= 0) clamps only at 0.
     */
    fun clampedSkipSeconds(currentSeconds: Long, deltaSeconds: Long, runtimeSeconds: Long): Long {
        val target = currentSeconds + deltaSeconds
        if (target <= 0L) return 0L
        return if (runtimeSeconds > 0L) minOf(target, runtimeSeconds) else target
    }

    /** Same clamp in fractional seconds for the local player seek. */
    fun clampedSkip(currentSeconds: Double, deltaSeconds: Double, runtimeSeconds: Double): Double {
        if (!currentSeconds.isFinite()) return 0.0
        val target = currentSeconds + deltaSeconds
        if (!runtimeSeconds.isFinite() || runtimeSeconds <= 0.0) return maxOf(target, 0.0)
        return target.coerceIn(0.0, runtimeSeconds)
    }

    /** Seconds after the end is reached before the holder turns the TV off. */
    const val STANDBY_AUTO_OFF_SECONDS: Long = 60L

    /**
     * Standing by: a playing TV whose live position has reached the
     * item's runtime. Derived locally by holder and followers alike
     * from the TV state + the library item's runtime; no server state.
     * An unknown runtime (<= 0) or a non-playing status never stands by,
     * so a seek back under the runtime cancels it.
     */
    fun isStandingBy(state: TvStateRow, runtimeSeconds: Long, nowSeconds: Long): Boolean =
        runtimeSeconds > 0 && state.status == "playing" &&
            livePositionSeconds(state, nowSeconds) >= runtimeSeconds

    fun isStandingBy(state: TvState, runtimeSeconds: Long, nowSeconds: Long): Boolean =
        runtimeSeconds > 0 && state.status == "playing" &&
            livePositionSeconds(state, nowSeconds) >= runtimeSeconds

    /** Display position: the live position clamped at the runtime, so the timer stops at the end. */
    fun displayPositionSeconds(state: TvStateRow, runtimeSeconds: Long, nowSeconds: Long): Long {
        val live = livePositionSeconds(state, nowSeconds)
        return if (runtimeSeconds > 0) minOf(live, runtimeSeconds) else live
    }

    fun displayPositionSeconds(state: TvState, runtimeSeconds: Long, nowSeconds: Long): Long {
        val live = livePositionSeconds(state, nowSeconds)
        return if (runtimeSeconds > 0) minOf(live, runtimeSeconds) else live
    }

    /** When playback reaches the end: stamped_at + (runtime - position_seconds). Null when not playing or runtime unknown. */
    fun endTimeSeconds(state: TvStateRow, runtimeSeconds: Long): Long? {
        if (runtimeSeconds <= 0 || state.status != "playing") return null
        if (state.positionSeconds >= runtimeSeconds) return state.stampedAt
        val rate = playbackRateEffective(state.playbackRate)
        val remaining = (runtimeSeconds - state.positionSeconds).toDouble() / rate
        return state.stampedAt + remaining.toLong()
    }

    fun endTimeSeconds(state: TvState, runtimeSeconds: Long): Long? {
        if (runtimeSeconds <= 0 || state.status != "playing") return null
        if (state.positionSeconds >= runtimeSeconds) return state.stampedAt
        val rate = playbackRateEffective(state.playbackRate)
        val remaining = (runtimeSeconds - state.positionSeconds).toDouble() / rate
        return state.stampedAt + remaining.toLong()
    }

    /** Auto-off deadline: [STANDBY_AUTO_OFF_SECONDS] after the end. May already be past when first observed. */
    fun autoOffDeadlineSeconds(state: TvStateRow, runtimeSeconds: Long): Long? =
        endTimeSeconds(state, runtimeSeconds)?.plus(STANDBY_AUTO_OFF_SECONDS)

    fun autoOffDeadlineSeconds(state: TvState, runtimeSeconds: Long): Long? =
        endTimeSeconds(state, runtimeSeconds)?.plus(STANDBY_AUTO_OFF_SECONDS)
}
