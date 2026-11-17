package win.tinyweb.wire

/**
 * Legacy per-recipient payload encryption (encryption.rs):
 * random 32-byte symmetric key -> secretbox payload; the key is wrapped
 * per recipient with crypto_box under one ephemeral X25519 keypair.
 * All keys on the wire are Ed25519 keys; conversion happens here.
 */
object PayloadCrypto {
    const val MAX_PLAINTEXT_SIZE = 2048

    data class EncryptedPayload(
        val payloadNonce: ByteArray,
        val ephemeralPubkey: ByteArray,
        val ciphertext: ByteArray,
        val keywraps: List<RecipientKeyWrap>,
    )

    /** Encrypt [plaintext] to Ed25519 recipient pubkeys (each becomes a wrap). */
    fun encryptPayload(plaintext: ByteArray, recipientEdPubkeys: List<ByteArray>): EncryptedPayload {
        require(plaintext.isNotEmpty()) { "plaintext cannot be empty" }
        require(plaintext.size <= MAX_PLAINTEXT_SIZE) { "plaintext too large" }
        require(recipientEdPubkeys.isNotEmpty()) { "at least one recipient required" }
        val symmetricKey = Crypto.randomBytes(32)
        val payloadNonce = Crypto.randomBytes(24)
        val ciphertext = Crypto.secretboxEasy(plaintext, payloadNonce, symmetricKey)
        val (ephPub, ephSecret) = Crypto.generateX25519Keypair()
        val wraps = recipientEdPubkeys.map { edPub ->
            val curvePub = Crypto.ed25519PkToCurve25519(edPub)
            val keyNonce = Crypto.randomBytes(24)
            val wrapped = Crypto.boxEasy(symmetricKey, keyNonce, curvePub, ephSecret)
            RecipientKeyWrap(recipientPubkey = edPub, keyNonce = keyNonce, wrappedKey = wrapped)
        }
        return EncryptedPayload(payloadNonce, ephPub, ciphertext, wraps)
    }

    /**
     * Decrypt a payload addressed to [myEdPubkey].
     * [myDeviceSeed] is the 32-byte Ed25519 secret seed of the key named in the wrap.
     */
    fun decryptPayload(
        payloadNonce: ByteArray,
        ephemeralPubkey: ByteArray,
        ciphertext: ByteArray,
        keywraps: List<RecipientKeyWrap>,
        myEdPubkey: ByteArray,
        myEdSecretSeed: ByteArray,
    ): ByteArray {
        val wrap = keywraps.firstOrNull { it.recipientPubkey.contentEquals(myEdPubkey) }
            ?: throw IllegalStateException("not a recipient of this payload")
        val myXSecret = Crypto.ed25519SkToCurve25519(myEdSecretSeed)
        val symmetricKey = Crypto.boxOpenEasy(wrap.wrappedKey, wrap.keyNonce, ephemeralPubkey, myXSecret)
        return Crypto.secretboxOpenEasy(ciphertext, payloadNonce, symmetricKey)
    }

    /** Wrap one 32-byte key for one recipient device (group shares / blob wraps). */
    fun wrapKeyForRecipient(rootKey: ByteArray, recipientEdPubkey: ByteArray): Pair<ByteArray, RecipientKeyWrap> {
        val curvePub = Crypto.ed25519PkToCurve25519(recipientEdPubkey)
        val (ephPub, ephSecret) = Crypto.generateX25519Keypair()
        val keyNonce = Crypto.randomBytes(24)
        val wrapped = Crypto.boxEasy(rootKey, keyNonce, curvePub, ephSecret)
        return ephPub to RecipientKeyWrap(recipientEdPubkey, keyNonce, wrapped)
    }

    fun unwrapKey(
        ephemeralPubkey: ByteArray,
        wrap: RecipientKeyWrap,
        myEdSecretSeed: ByteArray,
    ): ByteArray {
        val myXSecret = Crypto.ed25519SkToCurve25519(myEdSecretSeed)
        return Crypto.boxOpenEasy(wrap.wrappedKey, wrap.keyNonce, ephemeralPubkey, myXSecret)
    }
}
