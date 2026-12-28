package win.tinyweb.wire

/** Megolm-style sender session ratchet (sessions.rs), XChaCha20-Poly1305. */
object GroupCrypto {
    const val MAX_MESSAGE_GAP = 1000L

    fun seal(messageKey: ByteArray, groupId: ByteArray, sessionId: ByteArray, index: Long, senderMember: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = Digests.messageNonce(messageKey)
        val aad = Digests.messageAad(groupId, sessionId, index, senderMember)
        return Crypto.xchachaEncrypt(messageKey, nonce, aad, plaintext)
    }

    fun open(messageKey: ByteArray, groupId: ByteArray, sessionId: ByteArray, index: Long, senderMember: ByteArray, ciphertext: ByteArray): ByteArray {
        val nonce = Digests.messageNonce(messageKey)
        val aad = Digests.messageAad(groupId, sessionId, index, senderMember)
        return Crypto.xchachaDecrypt(messageKey, nonce, aad, ciphertext)
    }
}

/** Sender-side ratchet state for one session. Advances before sealing. */
class SenderSession(
    val groupId: ByteArray,
    val sessionId: ByteArray,
    val senderMember: ByteArray,
    private var chainKey: ByteArray,
    var nextIndex: Long = 0L,
) {
    /** Returns (messageIndex, ciphertext) and advances the chain. */
    fun sealNext(plaintext: ByteArray): Pair<Long, ByteArray> {
        val (index, ciphertext) = sealNextWithNonce(plaintext)
        return index to ciphertext
    }

    /** Returns (messageIndex, ciphertext, payloadNonce) and advances the chain. */
    fun sealNextWithNonce(plaintext: ByteArray): Triple<Long, ByteArray, ByteArray> {
        val index = nextIndex
        val messageKey = Digests.deriveMessageKey(chainKey)
        chainKey = Digests.advanceChainKey(chainKey)
        nextIndex += 1
        val ciphertext = GroupCrypto.seal(messageKey, groupId, sessionId, index, senderMember, plaintext)
        return Triple(index, ciphertext, Digests.messageNonce(messageKey))
    }

    companion object {
        fun create(groupId: ByteArray, senderMember: ByteArray): Pair<SenderSession, ByteArray> {
            val rootKey = Crypto.randomBytes(32)
            val sessionId = Crypto.randomBytes(16)
            return SenderSession(groupId, sessionId, senderMember, rootKey, 0L) to rootKey
        }
    }
}

/** Receiver-side ratchet state for one sender session, with a skipped-key cache. */
class ReceiverSession(
    val groupId: ByteArray,
    val sessionId: ByteArray,
    val senderMember: ByteArray,
    private var chainKey: ByteArray,
    var nextIndex: Long = 0L,
    private val skipped: MutableMap<Long, ByteArray> = mutableMapOf(),
) {
    fun open(index: Long, ciphertext: ByteArray): ByteArray {
        skipped[index]?.let { key ->
            return GroupCrypto.open(key, groupId, sessionId, index, senderMember, ciphertext).also { skipped.remove(index) }
        }
        require(index >= nextIndex) { "message index already consumed (replay): $index" }
        val gap = index - nextIndex
        require(gap <= GroupCrypto.MAX_MESSAGE_GAP) { "message too far ahead: gap $gap" }
        var chain = chainKey
        var keyForIndex: ByteArray? = null
        val passed = mutableMapOf<Long, ByteArray>()
        var i = nextIndex
        while (i <= index) {
            val mk = Digests.deriveMessageKey(chain)
            if (i == index) keyForIndex = mk else passed[i] = mk
            chain = Digests.advanceChainKey(chain)
            i++
        }
        // Open first, move on after: a message that is not genuine must not
        // use up the keys of the ones that are.
        val plain = GroupCrypto.open(keyForIndex!!, groupId, sessionId, index, senderMember, ciphertext)
        skipped += passed
        chainKey = chain
        nextIndex = index + 1
        return plain
    }
}
