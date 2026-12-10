package win.tinyweb.wire

/**
 * Game-room voice lobby (content types 177/178), mirroring
 * `lobby.rs` (box parser/digests) and iOS `Lobby.swift` /
 * `Digests.lobbyPresenceDigest` / `LobbySession`.
 *
 * Presence (177) folds to latest action per member per room;
 * signals (178) are ephemeral WebRTC mesh relay traffic. Both
 * ride signed JSON in the clear through `/content/submit`;
 * the payload signature is Ed25519 by the DEVICE key over
 * the lobby digest, and the envelope is also device-signed.
 */
object Lobby {
    const val ROOM_NAME: String = "game-room"
    const val MAX_OCCUPANTS: Int = 6
    const val HEARTBEAT_INTERVAL_SECONDS: Long = 20L
    const val POLL_INTERVAL_SECONDS: Long = 3L
    const val PRESENCE_TTL_SECONDS: Long = 60L

    const val ACTION_JOIN: String = "join"
    const val ACTION_LEAVE: String = "leave"
    const val ACTION_HEARTBEAT: String = "heartbeat"
    val PRESENCE_ACTIONS: Set<String> = setOf(ACTION_JOIN, ACTION_LEAVE, ACTION_HEARTBEAT)

    const val KIND_OFFER: String = "offer"
    const val KIND_ANSWER: String = "answer"
    const val KIND_ICE: String = "ice"
    val SIGNAL_KINDS: Set<String> = setOf(KIND_OFFER, KIND_ANSWER, KIND_ICE)
}

/** JSON payload for lobby presence (177). Hex fields are lowercase, as the box parser requires. */
data class LobbyPresencePayload(
    val room: String,
    val action: String,
    val ts: Long,
    val actorMemberPubkey: String,
    val actorDevicePubkey: String,
    val signature: String,
) {
    fun toJson(): String = LobbyRecords.encodePresencePayload(this)
}

/** JSON payload for lobby signals (178). */
data class LobbySignalPayload(
    val room: String,
    val to: String,
    val kind: String,
    val data: String,
    val ts: Long,
    val fromMemberPubkey: String,
    val fromDevicePubkey: String,
    val toMemberPubkey: String,
    val signature: String,
) {
    fun toJson(): String = LobbyRecords.encodeSignalPayload(this)
}

/** One occupant as `GET /lobby/presence` returns it (`members` rows: member_pubkey, device_pubkey, action, ts). */
data class NodeLobbyOccupant(
    val memberPubkey: String,
    val devicePubkey: String,
    val action: String = "",
    val ts: Long = 0L,
) {
    /** Stable occupant identity: one device per listing row. */
    val id: String get() = devicePubkey.lowercase()
}

/** One pending lobby signal as `GET /lobby/signals` returns it. */
data class NodeLobbySignal(
    val room: String = "",
    val fromDevicePubkey: String,
    val fromMemberPubkey: String = "",
    val toDevicePubkey: String = "",
    val kind: String,
    val data: String,
    val ts: Long = 0L,
) {
    /** Stable dedupe key (the box sends no signal_id on this route). */
    val dedupeKey: String
        get() = "${fromDevicePubkey.lowercase()}|$kind|$ts|${data.take(48)}"
}

/** Who makes the WebRTC offer in a lobby pair (iOS `LobbyPairing`). */
object LobbyPairing {
    fun isOfferer(myDeviceHex: String, peerDeviceHex: String): Boolean =
        myDeviceHex.lowercase() < peerDeviceHex.lowercase()
}

object LobbyRecords {
    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    /** Sorted-keys JSON, mirroring iOS `LobbyRecords.encodePayload` (sortedKeys, no slash escaping beyond JSON rules). */
    fun encodePresencePayload(p: LobbyPresencePayload): String =
        "{\"action\":\"${esc(p.action)}\",\"actor_device_pubkey\":\"${esc(p.actorDevicePubkey.lowercase())}\",\"actor_member_pubkey\":\"${esc(p.actorMemberPubkey.lowercase())}\",\"room\":\"${esc(p.room)}\",\"signature\":\"${esc(p.signature.lowercase())}\",\"ts\":${p.ts}}"

    fun encodeSignalPayload(p: LobbySignalPayload): String =
        "{\"data\":\"${esc(p.data)}\",\"from_device_pubkey\":\"${esc(p.fromDevicePubkey.lowercase())}\",\"from_member_pubkey\":\"${esc(p.fromMemberPubkey.lowercase())}\",\"kind\":\"${esc(p.kind)}\",\"room\":\"${esc(p.room)}\",\"signature\":\"${esc(p.signature.lowercase())}\",\"to\":\"${esc(p.to.lowercase())}\",\"to_member_pubkey\":\"${esc(p.toMemberPubkey.lowercase())}\",\"ts\":${p.ts}}"

    fun buildPresenceEnvelope(
        actor: Identity, action: String,
        room: String = Lobby.ROOM_NAME, now: Long = System.currentTimeMillis() / 1000,
    ): Envelope {
        require(action in Lobby.PRESENCE_ACTIONS) { "unknown presence action $action" }
        val digest = Digests.lobbyPresenceDigest(room, action, now, actor.memberPubkey, actor.devicePubkey)
        val signature = Crypto.ed25519Sign(digest, actor.deviceSecret)
        val payload = LobbyPresencePayload(
            room, action, now,
            Hex.encode(actor.memberPubkey), Hex.encode(actor.devicePubkey), Hex.encode(signature),
        )
        return buildEnvelope(payload.toJson().toByteArray(Charsets.UTF_8), ContentTypes.LOBBY_PRESENCE, now, actor)
    }

    fun buildSignalEnvelope(
        actor: Identity, toDeviceHex: String, toMemberHex: String, kind: String, data: String,
        room: String = Lobby.ROOM_NAME, now: Long = System.currentTimeMillis() / 1000,
    ): Envelope {
        require(kind in Lobby.SIGNAL_KINDS) { "unknown lobby signal kind $kind" }
        val toDevice = Hex.decode(toDeviceHex.trim())
        val toMember = Hex.decode(toMemberHex.trim())
        require(toDevice.size == 32 && toMember.size == 32) { "lobby signal recipient keys must be 32 bytes" }
        val digest = Digests.lobbySignalDigest(room, toDevice, toMember, kind, data, now, actor.memberPubkey, actor.devicePubkey)
        val signature = Crypto.ed25519Sign(digest, actor.deviceSecret)
        val payload = LobbySignalPayload(
            room, Hex.encode(toDevice), kind, data, now,
            Hex.encode(actor.memberPubkey), Hex.encode(actor.devicePubkey),
            Hex.encode(toMember), Hex.encode(signature),
        )
        return buildEnvelope(payload.toJson().toByteArray(Charsets.UTF_8), ContentTypes.LOBBY_SIGNAL, now, actor)
    }

    private fun buildEnvelope(payload: ByteArray, contentType: Int, ts: Long, actor: Identity): Envelope {
        val header = EnvelopeHeader(1, contentType, 1, ts, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun presencePayload(bytes: ByteArray): LobbyPresencePayload = parsePresencePayload(bytes)

    fun parsePresencePayload(bytes: ByteArray): LobbyPresencePayload {
        val json = String(bytes, Charsets.UTF_8)
        val room = NodeClient.extractJsonString(json, "room")?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("presence missing room field")
        val action = NodeClient.extractJsonString(json, "action")
            ?: throw IllegalArgumentException("presence missing action field")
        if (action !in Lobby.PRESENCE_ACTIONS) throw IllegalArgumentException("unknown presence action $action")
        val ts = NodeClient.extractJsonLong(json, "ts")
            ?: throw IllegalArgumentException("presence missing ts field")
        val member = NodeClient.extractJsonString(json, "actor_member_pubkey")
            ?: throw IllegalArgumentException("presence missing actor_member_pubkey field")
        val device = NodeClient.extractJsonString(json, "actor_device_pubkey")
            ?: throw IllegalArgumentException("presence missing actor_device_pubkey field")
        val sig = NodeClient.extractJsonString(json, "signature")
            ?: throw IllegalArgumentException("presence missing signature field")
        requireHex32(member, "actor_member_pubkey"); requireHex32(device, "actor_device_pubkey"); requireHex64(sig)
        return LobbyPresencePayload(room, action, ts, member.lowercase(), device.lowercase(), sig.lowercase())
    }

    fun signalPayload(bytes: ByteArray): LobbySignalPayload = parseSignalPayload(bytes)

    fun parseSignalPayload(bytes: ByteArray): LobbySignalPayload {
        val json = String(bytes, Charsets.UTF_8)
        val room = NodeClient.extractJsonString(json, "room")?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("lobby signal missing room field")
        val to = NodeClient.extractJsonString(json, "to")
            ?: throw IllegalArgumentException("lobby signal missing to field")
        val kind = NodeClient.extractJsonString(json, "kind")
            ?: throw IllegalArgumentException("lobby signal missing kind field")
        if (kind !in Lobby.SIGNAL_KINDS) throw IllegalArgumentException("unknown lobby signal kind $kind")
        val data = NodeClient.extractJsonString(json, "data") ?: ""
        val ts = NodeClient.extractJsonLong(json, "ts")
            ?: throw IllegalArgumentException("lobby signal missing ts field")
        val fromMember = NodeClient.extractJsonString(json, "from_member_pubkey")
            ?: throw IllegalArgumentException("lobby signal missing from_member_pubkey field")
        val fromDevice = NodeClient.extractJsonString(json, "from_device_pubkey")
            ?: throw IllegalArgumentException("lobby signal missing from_device_pubkey field")
        val toMember = NodeClient.extractJsonString(json, "to_member_pubkey")
            ?: throw IllegalArgumentException("lobby signal missing to_member_pubkey field")
        val sig = NodeClient.extractJsonString(json, "signature")
            ?: throw IllegalArgumentException("lobby signal missing signature field")
        requireHex32(to, "to"); requireHex32(fromMember, "from_member_pubkey")
        requireHex32(fromDevice, "from_device_pubkey"); requireHex32(toMember, "to_member_pubkey"); requireHex64(sig)
        return LobbySignalPayload(room, to.lowercase(), kind, data, ts, fromMember.lowercase(), fromDevice.lowercase(), toMember.lowercase(), sig.lowercase())
    }

    fun presencePayloadInEnvelope(envelope: Envelope): LobbyPresencePayload = parsePresencePayload(envelope.payloadCiphertext)
    fun signalPayloadInEnvelope(envelope: Envelope): LobbySignalPayload = parseSignalPayload(envelope.payloadCiphertext)

    fun verifyPresence(payload: LobbyPresencePayload): Boolean {
        return try {
            val member = Hex.decode(payload.actorMemberPubkey); val device = Hex.decode(payload.actorDevicePubkey)
            val sig = Hex.decode(payload.signature)
            if (member.size != 32 || device.size != 32 || sig.size != 64) return false
            if (payload.action !in Lobby.PRESENCE_ACTIONS || payload.room.isEmpty()) return false
            Crypto.ed25519Verify(sig, Digests.lobbyPresenceDigest(payload.room, payload.action, payload.ts, member, device), device)
        } catch (e: Exception) { false }
    }

    fun verifySignal(payload: LobbySignalPayload): Boolean {
        return try {
            val toDev = Hex.decode(payload.to); val toMem = Hex.decode(payload.toMemberPubkey)
            val fromMem = Hex.decode(payload.fromMemberPubkey); val fromDev = Hex.decode(payload.fromDevicePubkey)
            val sig = Hex.decode(payload.signature)
            if (toDev.size != 32 || toMem.size != 32 || fromMem.size != 32 || fromDev.size != 32 || sig.size != 64) return false
            if (payload.kind !in Lobby.SIGNAL_KINDS || payload.room.isEmpty()) return false
            Crypto.ed25519Verify(sig, Digests.lobbySignalDigest(payload.room, toDev, toMem, payload.kind, payload.data, payload.ts, fromMem, fromDev), fromDev)
        } catch (e: Exception) { false }
    }

    /** True when a member is present under the box rule (`lobby_member_present`): latest action join/heartbeat and `now.saturating_sub(ts) < TTL`. */
    fun isPresent(action: String, ts: Long, now: Long): Boolean {
        if (action != Lobby.ACTION_JOIN && action != Lobby.ACTION_HEARTBEAT) return false
        val age = if (now >= ts) now - ts else 0L
        return age < Lobby.PRESENCE_TTL_SECONDS
    }

    private fun requireHex32(hex: String, name: String) {
        require(hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "$name is not 32 bytes of hex" }
    }

    private fun requireHex64(hex: String) {
        require(hex.length == 128 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "signature is not 64 bytes of hex" }
    }
}
