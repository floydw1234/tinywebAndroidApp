package win.tinyweb.wire

/**
 * Voice/video call signaling (content type 168, TWCALL): transient
 * WebRTC setup notes relayed by the family box. Media is WebRTC,
 * direct phone-to-phone; the box never sees media and stores
 * nothing beyond the 3600 s relay horizon. Signed-not-encrypted
 * records in the clear envelope house style (events/reactions).
 *
 * Fingerprint binding, exactly as specified: the sender extracts
 * its own DTLS fingerprint from its local SDP and signs it into
 * invite/accept as [CallSignal.mediaFingerprint]. The receiver
 * compares that signed value against the `a=fingerprint:` line
 * inside the accompanying SDP text. That is the whole check — it
 * compares the signed value against SDP text, it does not inspect
 * the live DTLS handshake (no client here can, before media runs).
 */

/** CallSignal (content.proto fields 1-10). call_id is 16 bytes, stable per call. */
data class CallSignal(
    val callId: ByteArray = ByteArray(0),
    val kind: String = "",
    val fromMemberPubkey: ByteArray = ByteArray(0),
    val fromDevicePubkey: ByteArray = ByteArray(0),
    val toMemberPubkey: ByteArray = ByteArray(0),
    val toDevicePubkey: ByteArray = ByteArray(0),
    val mediaFingerprint: String = "",
    val payload: String = "",
    val createdAt: Long = 0L,
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, callId),
        ProtoWriter.stringField(2, kind),
        ProtoWriter.bytesField(3, fromMemberPubkey),
        ProtoWriter.bytesField(4, fromDevicePubkey),
        ProtoWriter.bytesField(5, toMemberPubkey),
        ProtoWriter.bytesField(6, toDevicePubkey),
        ProtoWriter.stringField(7, mediaFingerprint),
        ProtoWriter.stringField(8, payload),
        ProtoWriter.varintField(9, createdAt),
        ProtoWriter.bytesField(10, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): CallSignal {
            var id = ByteArray(0); var kind = ""
            var fm = ByteArray(0); var fd = ByteArray(0)
            var tm = ByteArray(0); var td = ByteArray(0)
            var fp = ""; var payload = ""; var created = 0L; var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> id = r.readBytes()
                    2 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    3 -> fm = r.readBytes()
                    4 -> fd = r.readBytes()
                    5 -> tm = r.readBytes()
                    6 -> td = r.readBytes()
                    7 -> fp = String(r.readBytes(), Charsets.UTF_8)
                    8 -> payload = String(r.readBytes(), Charsets.UTF_8)
                    9 -> created = r.readVarintValue()
                    10 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return CallSignal(id, kind, fm, fd, tm, td, fp, payload, created, sig)
        }
    }
}

/** One signal as returned by GET /calls/signals (no to_* fields: the node filters to the caller). */
data class CallSignalRow(
    val callIdHex: String,
    val kind: String,
    val fromMemberHex: String,
    val fromDeviceHex: String,
    val mediaFingerprint: String,
    val payload: String,
    val createdAt: Long,
    /** Hex of the [CallSignal] as the caller's phone signed it; null from an older box. */
    val recordHex: String? = null,
    /** What shows that phone is the caller's. */
    val fromVoucher: PhoneVoucher? = null,
)

object Calls {
    const val KIND_INVITE: String = "invite"
    const val KIND_ACCEPT: String = "accept"
    const val KIND_DECLINE: String = "decline"
    const val KIND_END: String = "end"
    const val KIND_CANDIDATE: String = "candidate"
    const val KIND_RESTART: String = "restart"
    val KINDS: Set<String> = setOf(KIND_INVITE, KIND_ACCEPT, KIND_DECLINE, KIND_END, KIND_CANDIDATE, KIND_RESTART)

    /** Signals are relay traffic only; the node prunes past this horizon. */
    const val RETENTION_SECONDS: Long = 3600L

    /**
     * Build one signed call-signal envelope. The from member/device
     * are filled from [actor]; the header timestamp is the record's
     * created_at, the ephemeral key is the device key, the payload
     * nonce is zero-filled, and there are no wraps/recipients/group.
     */
    fun buildCallSignalEnvelope(actor: Identity, signal: CallSignal): Envelope {
        require(signal.callId.size == 16) { "call_id must be 16 bytes" }
        require(signal.kind in KINDS) { "unknown call signal kind: ${signal.kind}" }
        if (signal.kind == KIND_INVITE || signal.kind == KIND_ACCEPT || signal.kind == KIND_CANDIDATE || signal.kind == KIND_RESTART) {
            require(signal.payload.isNotEmpty()) { "${signal.kind} signal must carry a non-empty payload" }
        }
        // One wire format from now on: hex only, no "SHA-256" prefix
        // (iPhone invites carried the prefix, Android hex only). The
        // signature covers this normalized field value itself.
        val filled = signal.copy(
            fromMemberPubkey = actor.memberPubkey,
            fromDevicePubkey = actor.devicePubkey,
            mediaFingerprint = CallFingerprint.hexOnly(signal.mediaFingerprint),
        )
        val sig = Crypto.ed25519Sign(Digests.callSignalDigest(filled), actor.deviceSecret)
        val record = filled.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.CALL_SIGNAL, 1, record.createdAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun newCallId(): ByteArray = Crypto.randomBytes(16)
}

/** DTLS fingerprint extraction/comparison against SDP text (see file header for the honest limit). */
object CallFingerprint {
    /**
     * The fingerprint value from the first `a=fingerprint:` line:
     * for `a=fingerprint:sha-256 AA:BB:…` this returns `AA:BB:…`.
     * Null when the SDP carries no fingerprint line.
     */
    fun extractFromSdp(sdp: String): String? {
        for (rawLine in sdp.split('\n')) {
            val line = rawLine.trim()
            if (!line.startsWith("a=fingerprint:", ignoreCase = true)) continue
            val value = line.substring("a=fingerprint:".length).trim()
            if (value.isEmpty()) return null
            // "<hash-alg> <fingerprint>"; a bare fingerprint is also accepted.
            val parts = value.split(Regex("\\s+"))
            return parts.last().trim()
        }
        return null
    }

    /**
     * The fingerprint VALUE only: the last whitespace-separated
     * token, dropping any "SHA-256"/"sha-256" algorithm prefix.
     * "SHA-256 AA:BB:..." and "AA:BB:..." both reduce to "AA:BB:...";
     * an empty or prefix-only input reduces to "".
     */
    fun hexOnly(fp: String): String {
        val trimmed = fp.trim()
        if (trimmed.isEmpty()) return ""
        val last = trimmed.split(Regex("\\s+")).last().trim()
        // A lone algorithm token with no value after it is empty.
        return if (last.equals("SHA-256", ignoreCase = true)) "" else last
    }

    private fun normalize(fp: String): String = hexOnly(fp).replace(" ", "").uppercase()

    /** First 8 hex chars (colons dropped) for log lines; never a full fingerprint. */
    fun logPrefix(fp: String): String =
        hexOnly(fp).replace(":", "").uppercase().take(8).ifEmpty { "none" }

    /**
     * True only when the signed fingerprint and the SDP's own
     * fingerprint line name the same value. An empty signed value
     * or a missing SDP line never matches.
     */
    fun matches(signedFingerprint: String, sdp: String): Boolean {
        if (signedFingerprint.isBlank()) return false
        if (hexOnly(signedFingerprint).isEmpty()) return false
        val inSdp = extractFromSdp(sdp) ?: return false
        return normalize(signedFingerprint) == normalize(inSdp)
    }

    /** A call is a video call when its SDP offers a video media section. */
    fun sdpHasVideo(sdp: String): Boolean =
        sdp.split('\n').any { it.trim().startsWith("m=video") }

    /** True when the SDP offers an audio media section at all. */
    fun sdpHasAudio(sdp: String): Boolean =
        sdp.split('\n').any { it.trim().startsWith("m=audio") }

    /**
     * The direction attribute of the audio media section only
     * ("sendrecv"/"sendonly"/"recvonly"/"inactive"), or "" when the
     * audio section names none (WebRTC then negotiates its default).
     * Session-level and other sections' directions never leak in.
     */
    fun sdpAudioDirection(sdp: String): String {
        var inAudio = false
        for (rawLine in sdp.split('\n')) {
            val line = rawLine.trim()
            if (line.startsWith("m=")) {
                if (inAudio) return ""
                inAudio = line.startsWith("m=audio")
                continue
            }
            if (inAudio && line.startsWith("a=")) {
                val dir = line.substring(2)
                if (dir == "sendrecv" || dir == "sendonly" || dir == "recvonly" || dir == "inactive") return dir
            }
        }
        return ""
    }
}

/** One ICE candidate as carried in a `candidate` signal payload (JSON). */
object CallIce {
    data class Candidate(val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String)

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    fun toJson(sdpMid: String?, sdpMLineIndex: Int, candidate: String): String = buildString {
        append("{\"sdpMid\":")
        if (sdpMid == null) append("null") else append("\"${esc(sdpMid)}\"")
        append(",\"sdpMLineIndex\":$sdpMLineIndex")
        append(",\"candidate\":\"${esc(candidate)}\"}")
    }

    fun parse(json: String): Candidate? {
        val candidate = extractString(json, "candidate") ?: return null
        if (candidate.isEmpty()) return null
        val index = Regex("\"sdpMLineIndex\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return Candidate(extractString(json, "sdpMid"), index, candidate)
    }

    private fun extractString(json: String, key: String): String? {
        val needle = "\"$key\""
        var idx = json.indexOf(needle)
        while (idx >= 0) {
            val after = json.substring(idx + needle.length).trimStart()
            if (after.startsWith(":")) break
            idx = json.indexOf(needle, idx + needle.length)
        }
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + needle.length)
        if (colon < 0) return null
        val rest = json.substring(colon + 1).trimStart()
        if (rest.startsWith("null")) return null
        if (!rest.startsWith("\"")) return null
        val sb = StringBuilder(); var i = 1
        while (i < rest.length) {
            val c = rest[i]
            if (c == '\\' && i + 1 < rest.length) {
                when (rest[i + 1]) {
                    'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                    else -> sb.append(rest[i + 1])
                }
                i += 2; continue
            }
            if (c == '"') break
            sb.append(c); i++
        }
        return sb.toString()
    }
}

enum class CallPhase { IDLE, OUTGOING, INCOMING, CONNECTING, IN_CALL }

/** Immutable view of the call state machine for the UI. */
data class CallSnapshot(
    val phase: CallPhase = CallPhase.IDLE,
    val callIdHex: String = "",
    val peerMemberHex: String = "",
    val peerDeviceHex: String = "",
    val isVideo: Boolean = false,
    val remoteSdp: String = "",
    val phaseSince: Long = 0L,
    val reconnecting: Boolean = false,
    val restartAttempts: Int = 0,
)

/**
 * Pure call state machine (no media, no network): unit-tested with
 * a fake [Listener] as the signaling transport. The app wires the
 * listener's `sendSignal` to signed envelopes over the node, and
 * feeds polled signals back through [onSignal]/[onSignalRow].
 *
 * Rules: busy invites are declined; stale (past the ring window)
 * invites count as missed and never ring; wrongly-addressed and
 * self-sent signals are ignored; a fingerprint mismatch
 * auto-declines an invite and ends the call on an accept.
 */
/** Log tag for call state machine lines (the app routes [CallStateMachine] log lines here). */
const val CALL_LOG_TAG: String = "TinyWebCalls"

class CallStateMachine(
    private val myMemberPubkey: ByteArray,
    private val myDevicePubkey: ByteArray,
    private val listener: Listener,
    private val logger: (String) -> Unit = { msg -> println("$CALL_LOG_TAG: $msg") },
) {
    interface Listener {
        fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String)
        fun onIncomingCall(snapshot: CallSnapshot)
        fun onRemoteAnswer(sdp: String)
        fun onRemoteCandidate(payloadJson: String)
        fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean)
        fun onCallEnded(reason: String)
        fun onSnapshot(snapshot: CallSnapshot)
        /** The original caller should create a fresh iceRestart offer and hand it to [sendRestartOffer]. */
        fun onRequestRestart() {}
        /** A peer restart offer for the active call; apply it and answer via [sendRestartAnswer]. */
        fun onRemoteRestart(sdp: String) {}
    }

    var snapshot: CallSnapshot = CallSnapshot()
        private set

    private var callId: ByteArray = ByteArray(0)
    private var peerMember: ByteArray = ByteArray(0)
    private var peerDevice: ByteArray = ByteArray(0)
    private var deadline: Long = 0L
    private val queuedCandidates = mutableListOf<String>()
    private var isCaller: Boolean = false
    private var disconnectSince: Long = 0L
    private var restartInFlight: Boolean = false

    /** True when this side placed the original call (only that side initiates ICE restarts). */
    val isOriginalCaller: Boolean get() = isCaller

    private fun publish() = listener.onSnapshot(snapshot)

    private fun goIdle(reason: String? = null) {
        val wasActive = snapshot.phase != CallPhase.IDLE
        callId = ByteArray(0); peerMember = ByteArray(0); peerDevice = ByteArray(0)
        deadline = 0L; queuedCandidates.clear()
        isCaller = false; disconnectSince = 0L; restartInFlight = false
        snapshot = CallSnapshot()
        publish()
        if (wasActive && reason != null) listener.onCallEnded(reason)
    }

    /**
     * For everything but an invite: it belongs to this call and comes from
     * the person in it. Knowing the call's id is not enough, or someone else
     * could answer in their place.
     */
    private fun isFromPeer(callIdIn: ByteArray, fromMember: ByteArray): Boolean =
        matchesActive(callIdIn) && peerMember.contentEquals(fromMember)

    private fun matchesActive(callIdIn: ByteArray): Boolean =
        callId.size == 16 && callIdIn.contentEquals(callId)

    /** Start an outgoing call; [sdp]/[fingerprint] come from the local media engine. False when busy. */
    fun startOutgoing(
        newCallId: ByteArray, toMember: ByteArray, toDevice: ByteArray,
        isVideo: Boolean, sdp: String, fingerprint: String, nowSeconds: Long,
    ): Boolean {
        if (snapshot.phase != CallPhase.IDLE) return false
        require(newCallId.size == 16 && toMember.size == 32 && toDevice.size == 32)
        if (sdp.isEmpty()) return false
        callId = newCallId.copyOf(); peerMember = toMember.copyOf(); peerDevice = toDevice.copyOf()
        isCaller = true; disconnectSince = 0L; restartInFlight = false
        deadline = nowSeconds + RING_TIMEOUT_SECONDS
        snapshot = CallSnapshot(CallPhase.OUTGOING, Hex.encode(callId), Hex.encode(peerMember), Hex.encode(peerDevice), isVideo, "", nowSeconds)
        publish()
        listener.sendSignal(Calls.KIND_INVITE, callId, peerMember, peerDevice, CallFingerprint.hexOnly(fingerprint), sdp)
        return true
    }

    /** Accept the ringing incoming call with the local answer SDP. False when not ringing. */
    fun acceptIncoming(sdp: String, fingerprint: String, nowSeconds: Long): Boolean {
        if (snapshot.phase != CallPhase.INCOMING || sdp.isEmpty()) return false
        snapshot = snapshot.copy(phase = CallPhase.CONNECTING, phaseSince = nowSeconds)
        deadline = 0L
        publish()
        listener.sendSignal(Calls.KIND_ACCEPT, callId, peerMember, peerDevice, CallFingerprint.hexOnly(fingerprint), sdp)
        val queued = queuedCandidates.toList(); queuedCandidates.clear()
        queued.forEach { listener.onRemoteCandidate(it) }
        return true
    }

    /** Decline the ringing incoming call. */
    fun declineIncoming() {
        if (snapshot.phase != CallPhase.INCOMING) return
        val id = callId; val pm = peerMember; val pd = peerDevice
        goIdle()
        logger("decline sent call=${Hex.encode(id).take(8)} reason=the user on this phone declined the ringing call")
        listener.sendSignal(Calls.KIND_DECLINE, id, pm, pd, "", "")
    }

    /** Hang up / cancel from any active phase (incoming counts as a decline). */
    fun endCall() {
        when (snapshot.phase) {
            CallPhase.IDLE -> return
            CallPhase.INCOMING -> declineIncoming()
            else -> {
                val id = callId; val pm = peerMember; val pd = peerDevice
                goIdle("ended")
                listener.sendSignal(Calls.KIND_END, id, pm, pd, "", "")
            }
        }
    }

    /** A locally gathered ICE candidate, forwarded to the peer when a call is active. */
    fun onLocalCandidate(payloadJson: String) {
        if (snapshot.phase == CallPhase.IDLE || payloadJson.isEmpty()) return
        listener.sendSignal(Calls.KIND_CANDIDATE, callId, peerMember, peerDevice, "", payloadJson)
    }

    /** Media reports it is connected: CONNECTING -> IN_CALL; recovery clears Reconnecting. */
    fun onMediaConnected(nowSeconds: Long) {
        when (snapshot.phase) {
            CallPhase.CONNECTING -> {
                snapshot = snapshot.copy(phase = CallPhase.IN_CALL, phaseSince = nowSeconds, reconnecting = false, restartAttempts = 0)
                disconnectSince = 0L; restartInFlight = false
                publish()
            }
            CallPhase.IN_CALL -> {
                if (!snapshot.reconnecting && !restartInFlight) return
                snapshot = snapshot.copy(reconnecting = false, restartAttempts = 0)
                disconnectSince = 0L; restartInFlight = false
                publish()
            }
            else -> {}
        }
    }

    /** Media dropped to DISCONNECTED: show Reconnecting, do not end the call. */
    fun onMediaDisconnected(nowSeconds: Long) {
        if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return
        if (snapshot.reconnecting) return
        disconnectSince = nowSeconds
        snapshot = snapshot.copy(reconnecting = true)
        publish()
    }

    /** Media reached FAILED: restart immediately (or end when attempts are exhausted). */
    fun onMediaFailed(nowSeconds: Long) {
        if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return
        if (!snapshot.reconnecting) {
            disconnectSince = nowSeconds
            snapshot = snapshot.copy(reconnecting = true)
            publish()
        }
        attemptRestart(nowSeconds)
    }

    private fun attemptRestart(nowSeconds: Long) {
        if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return
        if (restartInFlight) return
        if (snapshot.restartAttempts >= MAX_RESTART_ATTEMPTS) {
            val id = callId; val pm = peerMember; val pd = peerDevice
            goIdle("connection-lost")
            listener.sendSignal(Calls.KIND_END, id, pm, pd, "", "")
            return
        }
        val attempts = snapshot.restartAttempts + 1
        snapshot = snapshot.copy(reconnecting = true, restartAttempts = attempts)
        disconnectSince = nowSeconds
        publish()
        if (isCaller) {
            restartInFlight = true
            logger("restart attempt $attempts/$MAX_RESTART_ATTEMPTS call=${snapshot.callIdHex.take(8)}")
            listener.onRequestRestart()
        } else {
            logger("reconnecting (callee waiting for peer restart) attempt $attempts/$MAX_RESTART_ATTEMPTS call=${snapshot.callIdHex.take(8)}")
        }
    }

    /** Send a restart offer created by the engine (original caller only). */
    fun sendRestartOffer(sdp: String, fingerprint: String, nowSeconds: Long): Boolean {
        if (!isCaller || sdp.isEmpty()) return false
        if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return false
        listener.sendSignal(Calls.KIND_RESTART, callId, peerMember, peerDevice, CallFingerprint.hexOnly(fingerprint), sdp)
        return true
    }

    /** Send the answer to a restart offer (kind accept, as usual). */
    fun sendRestartAnswer(sdp: String, fingerprint: String, nowSeconds: Long): Boolean {
        if (sdp.isEmpty()) return false
        if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return false
        listener.sendSignal(Calls.KIND_ACCEPT, callId, peerMember, peerDevice, CallFingerprint.hexOnly(fingerprint), sdp)
        val queued = queuedCandidates.toList(); queuedCandidates.clear()
        queued.forEach { listener.onRemoteCandidate(it) }
        return true
    }

    /** Ring / no-answer timeouts and reconnect grace. Call periodically (the app polls signals anyway). */
    fun tick(nowSeconds: Long) {
        // Reconnect grace runs first so a dropped in-call connection is not
        // mistaken for a ring timeout.
        if (snapshot.reconnecting && (snapshot.phase == CallPhase.IN_CALL || snapshot.phase == CallPhase.CONNECTING)) {
            if (restartInFlight) {
                // An offer is already out; give it a fresh grace window
                // counted from the next disconnect/failure, but bound the
                // total wait so a lost restart still ends the call.
                if (disconnectSince > 0 && nowSeconds - disconnectSince >= RECONNECT_GRACE_SECONDS) {
                    restartInFlight = false
                    attemptRestart(nowSeconds)
                }
            } else if (disconnectSince > 0 && nowSeconds - disconnectSince >= RECONNECT_GRACE_SECONDS) {
                attemptRestart(nowSeconds)
            }
            return
        }
        when (snapshot.phase) {
            CallPhase.INCOMING -> if (deadline > 0 && nowSeconds > deadline) {
                val peer = snapshot.peerMemberHex; val id = snapshot.callIdHex; val video = snapshot.isVideo
                goIdle()
                listener.onMissedCall(peer, id, video)
            }
            CallPhase.OUTGOING -> if (deadline > 0 && nowSeconds > deadline) {
                val id = callId; val pm = peerMember; val pd = peerDevice
                goIdle("no-answer")
                listener.sendSignal(Calls.KIND_END, id, pm, pd, "", "")
            }
            else -> {}
        }
    }

    /** A full signal record (carries to_* fields, so address checks apply). */
    fun onSignal(signal: CallSignal, nowSeconds: Long) = handle(
        kind = signal.kind, callIdIn = signal.callId,
        fromMember = signal.fromMemberPubkey, fromDevice = signal.fromDevicePubkey,
        toMember = signal.toMemberPubkey, toDevice = signal.toDevicePubkey,
        fingerprint = signal.mediaFingerprint, payload = signal.payload,
        createdAt = signal.createdAt, nowSeconds = nowSeconds,
    )

    /** A polled GET /calls/signals row (the node already filtered it to this device). */
    fun onSignalRow(row: CallSignalRow, nowSeconds: Long) = handle(
        kind = row.kind,
        callIdIn = try { Hex.decode(row.callIdHex) } catch (e: Exception) { ByteArray(0) },
        fromMember = try { Hex.decode(row.fromMemberHex) } catch (e: Exception) { ByteArray(0) },
        fromDevice = try { Hex.decode(row.fromDeviceHex) } catch (e: Exception) { ByteArray(0) },
        toMember = null, toDevice = null,
        fingerprint = row.mediaFingerprint, payload = row.payload,
        createdAt = row.createdAt, nowSeconds = nowSeconds,
    )

    private fun handle(
        kind: String, callIdIn: ByteArray,
        fromMember: ByteArray, fromDevice: ByteArray,
        toMember: ByteArray?, toDevice: ByteArray?,
        fingerprint: String, payload: String,
        createdAt: Long, nowSeconds: Long,
    ) {
        if (kind !in Calls.KINDS) return
        if (callIdIn.size != 16 || fromMember.size != 32 || fromDevice.size != 32) return
        // Wrongly-addressed signals are ignored (full records only;
        // polled rows were already filtered by the node).
        if (toMember != null && !toMember.contentEquals(myMemberPubkey)) return
        if (toDevice != null && !toDevice.contentEquals(myDevicePubkey)) return
        // Never act on our own signals echoed back.
        if (fromMember.contentEquals(myMemberPubkey) && fromDevice.contentEquals(myDevicePubkey)) return
        // Past the server retention horizon: relay garbage, ignore.
        if (createdAt > 0 && nowSeconds - createdAt > Calls.RETENTION_SECONDS) return

        when (kind) {
            Calls.KIND_INVITE -> onInvite(callIdIn, fromMember, fromDevice, fingerprint, payload, createdAt, nowSeconds)
            Calls.KIND_ACCEPT -> {
                val isInitialAccept = snapshot.phase == CallPhase.OUTGOING
                val isRestartAnswer = (snapshot.phase == CallPhase.IN_CALL || snapshot.phase == CallPhase.CONNECTING) && snapshot.reconnecting
                if ((!isInitialAccept && !isRestartAnswer) || !isFromPeer(callIdIn, fromMember)) return
                if (payload.isEmpty() || !CallFingerprint.matches(fingerprint, payload)) {
                    // Signed fingerprint does not match the SDP text: end it.
                    logger(
                        "ending call call=${Hex.encode(callIdIn).take(8)} fingerprint mismatch: " +
                            "signed=${CallFingerprint.logPrefix(fingerprint)} sdp=${CallFingerprint.logPrefix(CallFingerprint.extractFromSdp(payload) ?: "")}",
                    )
                    val id = callId; val pm = peerMember; val pd = peerDevice
                    goIdle("fingerprint-mismatch")
                    listener.sendSignal(Calls.KIND_END, id, pm, pd, "", "")
                    return
                }
                if (isInitialAccept) {
                    snapshot = snapshot.copy(phase = CallPhase.CONNECTING, remoteSdp = payload, phaseSince = nowSeconds)
                    deadline = 0L
                } else {
                    // Restart answer: stay in the call, keep Reconnecting
                    // until media reports CONNECTED again. Give the new
                    // path a fresh grace window.
                    restartInFlight = false
                    disconnectSince = nowSeconds
                    snapshot = snapshot.copy(remoteSdp = payload)
                }
                publish()
                listener.onRemoteAnswer(payload)
                val queued = queuedCandidates.toList(); queuedCandidates.clear()
                queued.forEach { listener.onRemoteCandidate(it) }
            }
            Calls.KIND_RESTART -> {
                if (!isFromPeer(callIdIn, fromMember)) return
                if (snapshot.phase != CallPhase.IN_CALL && snapshot.phase != CallPhase.CONNECTING) return
                if (payload.isEmpty() || !CallFingerprint.matches(fingerprint, payload)) {
                    logger(
                        "ending call call=${Hex.encode(callIdIn).take(8)} restart fingerprint mismatch: " +
                            "signed=${CallFingerprint.logPrefix(fingerprint)} sdp=${CallFingerprint.logPrefix(CallFingerprint.extractFromSdp(payload) ?: "")}",
                    )
                    val id = callId; val pm = peerMember; val pd = peerDevice
                    goIdle("fingerprint-mismatch")
                    listener.sendSignal(Calls.KIND_END, id, pm, pd, "", "")
                    return
                }
                if (!snapshot.reconnecting) {
                    snapshot = snapshot.copy(reconnecting = true)
                    publish()
                }
                disconnectSince = nowSeconds
                listener.onRemoteRestart(payload)
            }
            Calls.KIND_DECLINE -> {
                if (!isFromPeer(callIdIn, fromMember)) return
                if (snapshot.phase == CallPhase.OUTGOING || snapshot.phase == CallPhase.CONNECTING) goIdle("declined")
            }
            Calls.KIND_END -> {
                if (!isFromPeer(callIdIn, fromMember)) return
                when (snapshot.phase) {
                    CallPhase.INCOMING -> {
                        val peer = snapshot.peerMemberHex; val id = snapshot.callIdHex; val video = snapshot.isVideo
                        goIdle()
                        listener.onMissedCall(peer, id, video)
                    }
                    CallPhase.IDLE -> {}
                    else -> goIdle("remote-ended")
                }
            }
            Calls.KIND_CANDIDATE -> {
                if (!isFromPeer(callIdIn, fromMember) || payload.isEmpty()) return
                when (snapshot.phase) {
                    CallPhase.CONNECTING, CallPhase.IN_CALL, CallPhase.OUTGOING -> listener.onRemoteCandidate(payload)
                    CallPhase.INCOMING -> queuedCandidates.add(payload)
                    CallPhase.IDLE -> {}
                }
            }
        }
    }

    private fun onInvite(
        callIdIn: ByteArray, fromMember: ByteArray, fromDevice: ByteArray,
        fingerprint: String, payload: String, createdAt: Long, nowSeconds: Long,
    ) {
        if (snapshot.phase != CallPhase.IDLE) {
            // Busy: decline the new invite, keep the current call.
            // A duplicate of the ringing/active call is not a new invite.
            if (!matchesActive(callIdIn)) {
                logger("decline sent call=${Hex.encode(callIdIn).take(8)} reason=this phone is busy with another call")
                listener.sendSignal(Calls.KIND_DECLINE, callIdIn.copyOf(), fromMember.copyOf(), fromDevice.copyOf(), "", "")
            }
            return
        }
        // Stale invite: the ring window has already passed; it counts
        // as missed and never rings.
        val age = (nowSeconds - createdAt).coerceAtLeast(0L)
        if (createdAt > 0 && age > RING_TIMEOUT_SECONDS) {
            listener.onMissedCall(Hex.encode(fromMember), Hex.encode(callIdIn), CallFingerprint.sdpHasVideo(payload))
            return
        }
        // Fingerprint binding: signed value must match the SDP text,
        // otherwise auto-decline without ringing.
        if (payload.isEmpty() || !CallFingerprint.matches(fingerprint, payload)) {
            logger(
                "decline sent: auto-declined invite call=${Hex.encode(callIdIn).take(8)} reason=fingerprint mismatch: " +
                    "signed=${CallFingerprint.logPrefix(fingerprint)} sdp=${CallFingerprint.logPrefix(CallFingerprint.extractFromSdp(payload) ?: "")}",
            )
            listener.sendSignal(Calls.KIND_DECLINE, callIdIn.copyOf(), fromMember.copyOf(), fromDevice.copyOf(), "", "")
            return
        }
        callId = callIdIn.copyOf(); peerMember = fromMember.copyOf(); peerDevice = fromDevice.copyOf()
        isCaller = false; disconnectSince = 0L; restartInFlight = false
        deadline = (if (createdAt > 0) createdAt else nowSeconds) + RING_TIMEOUT_SECONDS
        snapshot = CallSnapshot(
            CallPhase.INCOMING, Hex.encode(callId), Hex.encode(peerMember), Hex.encode(peerDevice),
            CallFingerprint.sdpHasVideo(payload), payload, nowSeconds,
        )
        publish()
        listener.onIncomingCall(snapshot)
    }

    companion object {
        /** In-app ringing window: about 30 seconds, then the call counts as missed. */
        const val RING_TIMEOUT_SECONDS: Long = 30L
        /** Grace after DISCONNECTED before an ICE restart is attempted. */
        const val RECONNECT_GRACE_SECONDS: Long = 3L
        const val MAX_RESTART_ATTEMPTS: Int = 3
    }
}
