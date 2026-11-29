package win.tinyweb.wire

/**
 * Event RSVPs (content type 180), mirroring the iPhone's
 * `EventRsvps.swift`: the JSON record is carried in the clear
 * and the envelope is signed by the DEVICE key — the same
 * shape as iOS photo comments, NOT Android reactions (whose
 * payload is a protobuf record with its own signature).
 */

/** JSON payload inside an event-RSVP envelope: exactly `event` + `status`. */
data class EventRsvpPayload(val eventHex: String, val status: String)

/**
 * One RSVP as `GET /events/rsvps` returns it: the latest answer
 * per member for one event. Members with no RSVP are omitted
 * by the box, so absence here means no response, never "no".
 */
data class NodeEventRsvp(
    val eventHex: String,
    val status: String,
    val memberHex: String,
    val deviceHex: String,
    val updatedAt: Long,
) {
    val id: String get() = "$eventHex-$memberHex"
}

object EventRsvps {
    const val GOING_STATUS: String = "yes"
    const val NOT_GOING_STATUS: String = "no"

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r")

    /** Canonical JSON bytes for an RSVP payload (sorted keys: event, status). */
    fun encodePayload(eventIdHex: String, status: String): ByteArray {
        val normalizedEvent = eventIdHex.trim().lowercase()
        return "{\"event\":\"${esc(normalizedEvent)}\",\"status\":\"${esc(status)}\"}"
            .toByteArray(Charsets.UTF_8)
    }

    fun decodePayload(bytes: ByteArray): EventRsvpPayload {
        val text = String(bytes, Charsets.UTF_8)
        val event = NodeClient.extractJsonString(text, "event")
            ?: throw IllegalArgumentException("RSVP payload is missing its event.")
        val status = NodeClient.extractJsonString(text, "status")
            ?: throw IllegalArgumentException("RSVP payload is missing its answer.")
        return EventRsvpPayload(event, status)
    }

    /**
     * Clear-JSON envelope signed by the device key: no recipients,
     * no group, no keywraps, zero nonce, and no inner record
     * signature (the box rejects one for type 180).
     */
    fun buildEnvelope(actor: Identity, eventIdHex: String, status: String, now: Long): Envelope {
        val payload = encodePayload(eventIdHex, status)
        val header = EnvelopeHeader(1, ContentTypes.EVENT_RSVP, 1, now, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    /** The JSON payload inside an RSVP envelope built locally. */
    fun payloadInEnvelope(envelope: Envelope): EventRsvpPayload =
        decodePayload(envelope.payloadCiphertext)

    /**
     * Latest answer per member: the row with the greatest
     * `updated_at` for each member wins, whatever order the
     * rows arrive in. Sorted by member for a stable result.
     */
    fun resolve(rsvps: List<NodeEventRsvp>): List<NodeEventRsvp> {
        val newest = mutableMapOf<String, NodeEventRsvp>()
        for (rsvp in rsvps) {
            val key = rsvp.memberHex.lowercase()
            val existing = newest[key]
            if (existing != null && existing.updatedAt > rsvp.updatedAt) continue
            newest[key] = rsvp
        }
        return newest.values.sortedBy { it.memberHex.lowercase() }
    }

    /** Members whose latest answer is "yes", from resolved rows. */
    fun going(rsvps: List<NodeEventRsvp>): List<NodeEventRsvp> =
        rsvps.filter { it.status == GOING_STATUS }

    /** Members whose latest answer is "no", from resolved rows. */
    fun notGoing(rsvps: List<NodeEventRsvp>): List<NodeEventRsvp> =
        rsvps.filter { it.status == NOT_GOING_STATUS }

    /** [myMemberHex]'s current answer, if they have answered at all. */
    fun myStatus(rsvps: List<NodeEventRsvp>, myMemberHex: String?): String? {
        if (myMemberHex.isNullOrBlank()) return null
        val key = myMemberHex.trim().lowercase()
        return rsvps.firstOrNull { it.memberHex.lowercase() == key }?.status
    }
}
