package win.tinyweb.wire

/** Megolm-style sender session ratchet (sessions.rs), XChaCha20-Poly1305. */
object GroupCrypto {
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

/**
 * The keys of one group session, worked out from the chain key of one of its
 * messages: that message's own and every later one's, in any order and as
 * often as they are asked for.
 */
class GroupKeyChain(chainKey: ByteArray, /** The first message this can open. */ val first: Long) {
    init { require(chainKey.size == 32 && first >= 0) }

    /** Every so many chain keys one is kept, so an old message costs a few steps and not all of them from the first. */
    private val marks = mutableListOf(chainKey)

    /** Null for a message before [first], and for a made-up number that would keep a phone busy. */
    fun chainKey(index: Long): ByteArray? {
        val steps = index - first
        if (index < first || steps > LONGEST) return null
        while (marks.size <= steps / STRIDE) marks.add(walk(marks.last(), STRIDE))
        return walk(marks[(steps / STRIDE).toInt()], steps % STRIDE)
    }

    fun messageKey(index: Long): ByteArray? = chainKey(index)?.let { Digests.deriveMessageKey(it) }

    private fun walk(from: ByteArray, steps: Long): ByteArray {
        var key = from
        repeat(steps.toInt()) { key = Digests.advanceChainKey(key) }
        return key
    }

    companion object {
        const val LONGEST = 200_000L
        private const val STRIDE = 64L
    }
}

/**
 * What opens the messages of one session: its chain key at [firstIndex], and
 * in [earlier] the keys of messages before that, where only those are left.
 * A message opens as often as it is read, an old one after a new one too.
 */
class ReceiverSession(
    val groupId: ByteArray,
    val sessionId: ByteArray,
    val senderMember: ByteArray,
    chainKey: ByteArray,
    val firstIndex: Long = 0L,
    val earlier: Map<Long, ByteArray> = emptyMap(),
    val senderDevice: ByteArray = ByteArray(0),
) {
    private val chain = GroupKeyChain(chainKey, firstIndex)

    fun messageKey(index: Long): ByteArray? = if (index >= firstIndex) chain.messageKey(index) else earlier[index]

    /** Whether this has no key for a message that others may have one for. */
    fun lacks(index: Long): Boolean = index < firstIndex && index !in earlier

    fun open(index: Long, ciphertext: ByteArray): ByteArray {
        val key = requireNotNull(messageKey(index)) { "no key for message $index, only from $firstIndex on" }
        return GroupCrypto.open(key, groupId, sessionId, index, senderMember, ciphertext)
    }

    /** The first key this has, for saving. */
    internal val firstKey: ByteArray get() = checkNotNull(chain.chainKey(firstIndex))

    /** Whether [other] is this session from an earlier message on: this one's first key must follow from it. */
    internal fun goesBackFurther(other: ReceiverSession): Boolean =
        other.firstIndex < firstIndex && other.senderMember.contentEquals(senderMember) &&
            other.chain.chainKey(firstIndex)?.contentEquals(firstKey) == true
}
