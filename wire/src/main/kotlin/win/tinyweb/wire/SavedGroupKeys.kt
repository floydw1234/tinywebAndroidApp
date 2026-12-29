package win.tinyweb.wire

/**
 * A group key as a person saves it on the box for their next phone
 * (content.proto SavedGroupKey). The key itself is the envelope's one key
 * wrap, sealed to the person's own key, so the box can't open it.
 */
class SavedGroupKey(
    val groupId: ByteArray,
    val sessionId: ByteArray,
    val senderMember: ByteArray,
    val senderDevice: ByteArray,
    /** The wrapped key opens this message and every later one. */
    val startIndex: Long,
    /** The keys of the messages before it, sealed. Empty when there are none. */
    val earlier: ByteArray,
    val wrappedKeyHash: ByteArray,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, groupId),
        ProtoWriter.bytesField(2, sessionId),
        ProtoWriter.bytesField(3, senderMember),
        ProtoWriter.bytesField(4, senderDevice),
        ProtoWriter.varintField(5, startIndex),
        ProtoWriter.bytesField(6, earlier),
        ProtoWriter.bytesField(7, wrappedKeyHash),
    )

    companion object {
        /** What the box takes at most. */
        private const val MOST_EARLIER = 30_000L

        fun parse(bytes: ByteArray): SavedGroupKey {
            val fields = Array(8) { ByteArray(0) }
            var start = 0L
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1, 2, 3, 4, 6, 7 -> fields[f] = r.readBytes()
                    5 -> start = r.readVarintValue()
                    else -> r.skip(wt)
                }
            }
            return SavedGroupKey(fields[1], fields[2], fields[3], fields[4], start, fields[6], fields[7])
        }

        /** The signed record that saves [session] for [me]; null when the box would not take it. */
        fun envelope(session: ReceiverSession, me: Identity, now: Long): Envelope? {
            if (session.firstIndex > MOST_EARLIER || session.senderDevice.size != 32) return null
            val key = session.firstKey
            val (ephemeral, wrap) = PayloadCrypto.wrapKeyForRecipient(key, me.memberPubkey)
            val payload = SavedGroupKey(
                session.groupId, session.sessionId, session.senderMember, session.senderDevice, session.firstIndex,
                sealEarlier((0 until session.firstIndex).map { session.earlier[it] ?: ByteArray(32) }, key),
                Crypto.sha256(wrap.wrappedKey),
            ).serialize()
            val header = EnvelopeHeader(1, ContentTypes.SAVED_GROUP_KEY, 1, now, me.memberPubkey, listOf(me.memberPubkey), session.groupId)
            return Envelope(
                header, ByteArray(24), ephemeral, payload, listOf(wrap),
                Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), me.memberSecret),
            )
        }

        /**
         * Opens a key [me] saved, one of the [wanted] sessions. Only their
         * own signature counts, so the box can't hand over one of its making.
         */
        fun open(envelope: Envelope, me: Identity, wanted: Set<String>): ReceiverSession? = try {
            val saved = parse(envelope.payloadCiphertext)
            val header = envelope.header
            val wrap = envelope.keywraps.singleOrNull()
            val genuine = wrap != null && header.contentType == ContentTypes.SAVED_GROUP_KEY &&
                header.senderPubkey.contentEquals(me.memberPubkey) && header.recipientsPubkey.singleOrNull()?.contentEquals(me.memberPubkey) == true &&
                header.groupId.contentEquals(saved.groupId) && Hex.encode(saved.sessionId) in wanted &&
                Crypto.sha256(wrap.wrappedKey).contentEquals(saved.wrappedKeyHash) &&
                Crypto.ed25519Verify(envelope.signature, Digests.envelopeDigest(header, envelope.payloadCiphertext), me.memberPubkey)
            if (!genuine) null else {
                val key = PayloadCrypto.unwrapKey(envelope.ephemeralPubkey, wrap!!, me.memberSecret)
                ReceiverSession(
                    saved.groupId, saved.sessionId, saved.senderMember, key, saved.startIndex,
                    openEarlier(saved.earlier, key), saved.senderDevice,
                )
            }
        } catch (e: Exception) { null }

        internal fun sealEarlier(keys: List<ByteArray>, chainKey: ByteArray): ByteArray {
            if (keys.isEmpty()) return ByteArray(0)
            val nonce = Crypto.randomBytes(24)
            val all = ByteArray(keys.size * 32).also { keys.forEachIndexed { i, key -> key.copyInto(it, i * 32) } }
            return nonce + Crypto.secretboxEasy(all, nonce, secret(chainKey))
        }

        /** The keys by message. One that was missing when they were sealed is all zeros, and left out. */
        internal fun openEarlier(sealed: ByteArray, chainKey: ByteArray): Map<Long, ByteArray> {
            if (sealed.isEmpty()) return emptyMap()
            val all = Crypto.secretboxOpenEasy(sealed.copyOfRange(24, sealed.size), sealed.copyOfRange(0, 24), secret(chainKey))
            return (0 until all.size / 32).associate { it.toLong() to all.copyOfRange(it * 32, it * 32 + 32) }.filterValues { key -> key.any { it != 0.toByte() } }
        }

        private fun secret(chainKey: ByteArray) = Crypto.sha256("TWSAVEDKEYS\u0000".toByteArray() + chainKey)
    }
}
