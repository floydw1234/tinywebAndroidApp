package win.tinyweb.wire

/**
 * Missed-call voice notes (K34): when a call does not connect,
 * the caller may leave a voice note in the callee's room. The
 * carrier is a signed [MissedCallRecord] (content type 172,
 * TWMISS — the server's type; the node projects these into
 * GET /missed-notes for the callee). The voice itself is an
 * ordinary blob (the .m4a recording); a record with no voice
 * fields is a plain missed-call note. Signed, not encrypted —
 * the events/reactions precedent. Every note is a distinct
 * record (one per missed call); there is no version rule.
 */

/** MissedCallNote (content.proto fields 1-9), signed-not-encrypted record. */
data class MissedCallRecord(
    val callId: ByteArray = ByteArray(0),
    val callerMemberPubkey: ByteArray = ByteArray(0),
    val callerDevicePubkey: ByteArray = ByteArray(0),
    val calleeMemberPubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val voiceBlobId: ByteArray = ByteArray(0),
    val voiceDurationSeconds: Long = 0L,
    val voiceFormat: String = "",
    val signature: ByteArray = ByteArray(0),
) {
    val hasVoice: Boolean get() = voiceBlobId.isNotEmpty()

    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, callId),
        ProtoWriter.bytesField(2, callerMemberPubkey),
        ProtoWriter.bytesField(3, callerDevicePubkey),
        ProtoWriter.bytesField(4, calleeMemberPubkey),
        ProtoWriter.varintField(5, createdAt),
        ProtoWriter.bytesField(6, voiceBlobId),
        ProtoWriter.varintField(7, voiceDurationSeconds),
        ProtoWriter.stringField(8, voiceFormat),
        ProtoWriter.bytesField(9, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): MissedCallRecord {
            var call = ByteArray(0); var cm = ByteArray(0); var cd = ByteArray(0); var to = ByteArray(0)
            var created = 0L; var blob = ByteArray(0); var dur = 0L; var fmt = ""; var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> call = r.readBytes()
                    2 -> cm = r.readBytes()
                    3 -> cd = r.readBytes()
                    4 -> to = r.readBytes()
                    5 -> created = r.readVarintValue()
                    6 -> blob = r.readBytes()
                    7 -> dur = r.readVarintValue()
                    8 -> fmt = String(r.readBytes(), Charsets.UTF_8)
                    9 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return MissedCallRecord(call, cm, cd, to, created, blob, dur, fmt, sig)
        }
    }
}

object MissedNotes {
    /** Build one signed missed-call note envelope; caller fields come from [actor]. */
    fun buildEnvelope(actor: Identity, record: MissedCallRecord): Envelope {
        require(record.callId.size == 16) { "call_id must be 16 bytes" }
        require(record.calleeMemberPubkey.size == 32) { "callee member key must be 32 bytes" }
        val filled = record.copy(
            callerMemberPubkey = actor.memberPubkey,
            callerDevicePubkey = actor.devicePubkey,
            voiceDurationSeconds = if (record.voiceBlobId.isEmpty()) 0L else record.voiceDurationSeconds,
            voiceFormat = if (record.voiceBlobId.isEmpty()) "" else record.voiceFormat,
        )
        val sig = Crypto.ed25519Sign(Digests.missedNoteDigest(filled), actor.deviceSecret)
        val signed = filled.copy(signature = sig)
        val payload = signed.serialize()
        val header = EnvelopeHeader(1, ContentTypes.MISSED_CALL_NOTE, 1, signed.createdAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verify(record: MissedCallRecord): Boolean {
        if (record.callId.size != 16) return false
        if (record.callerMemberPubkey.size != 32 || record.callerDevicePubkey.size != 32) return false
        if (record.calleeMemberPubkey.size != 32) return false
        if (record.signature.size != 64) return false
        return Crypto.ed25519Verify(record.signature, Digests.missedNoteDigest(record), record.callerDevicePubkey)
    }
}
