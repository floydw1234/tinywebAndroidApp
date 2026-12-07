package win.tinyweb.wire

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.engines.XSalsa20Engine
import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.modes.ChaCha20Poly1305

/**
 * Crypto primitives matching libsodium / the Rust node byte-for-byte.
 *
 * Library choice: Bouncy Castle (pure Java). The wire module must run in
 * plain JVM unit tests with no native libraries, which rules out libsodium
 * JNI bindings; BC provides Ed25519 and the ChaCha/Salsa building blocks,
 * and the NaCl constructions (secretbox/box, XChaCha) are assembled here.
 */
object Crypto {
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest()
    }

    // ---- Ed25519 -------------------------------------------------------

    /** Returns (publicKey 32, secretSeed 32). */
    fun generateEd25519Keypair(): Pair<ByteArray, ByteArray> {
        val gen = Ed25519KeyPairGenerator()
        gen.init(Ed25519KeyGenerationParameters(random))
        val kp: AsymmetricCipherKeyPair = gen.generateKeyPair()
        val priv = kp.private as Ed25519PrivateKeyParameters
        val pub = kp.public as Ed25519PublicKeyParameters
        return pub.encoded to priv.encoded
    }

    fun ed25519PublicFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        return Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }

    /** Detached Ed25519 signature (64 bytes) over [message]. */
    fun ed25519Sign(message: ByteArray, secretSeed: ByteArray): ByteArray {
        require(secretSeed.size == 32)
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(secretSeed, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun ed25519Verify(signature: ByteArray, message: ByteArray, publicKey: ByteArray): Boolean {
        if (signature.size != 64 || publicKey.size != 32) return false
        return try {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        } catch (e: Exception) {
            false
        }
    }

    // ---- Ed25519 -> Curve25519 conversion (libsodium-compatible) -------

    fun ed25519PkToCurve25519(edPub: ByteArray): ByteArray {
        require(edPub.size == 32)
        // Decode y (little-endian, top bit is the x sign and is cleared).
        val yBytes = edPub.copyOf()
        yBytes[31] = (yBytes[31].toInt() and 0x7F).toByte()
        val y = BigInteger(1, yBytes.reversedArray())
        val p = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
        // u = (1 - y) / (1 + y) mod p
        val numerator = BigInteger.ONE.subtract(y).mod(p)
        val denominator = BigInteger.ONE.add(y).mod(p)
        val u = numerator.multiply(denominator.modInverse(p)).mod(p)
        val uBytes = u.toByteArray()
        val out = ByteArray(32)
        // BigInteger is big-endian two's complement; convert to little-endian.
        var src = uBytes
        if (src.size > 32) src = src.copyOfRange(src.size - 32, src.size)
        for (i in src.indices) out[i] = src[src.size - 1 - i]
        return out
    }

    fun ed25519SkToCurve25519(secretSeed: ByteArray): ByteArray {
        require(secretSeed.size == 32)
        val h = MessageDigest.getInstance("SHA-512").digest(secretSeed)
        val out = h.copyOfRange(0, 32)
        out[0] = (out[0].toInt() and 248).toByte()
        out[31] = ((out[31].toInt() and 63) or 64).toByte()
        return out
    }

    // ---- X25519 --------------------------------------------------------

    /** Returns (publicKey 32, secret 32). */
    fun generateX25519Keypair(): Pair<ByteArray, ByteArray> {
        val gen = X25519KeyPairGenerator()
        gen.init(X25519KeyGenerationParameters(random))
        val kp = gen.generateKeyPair()
        val priv = kp.private as X25519PrivateKeyParameters
        val pub = kp.public as X25519PublicKeyParameters
        return pub.encoded to priv.encoded
    }

    fun x25519PublicFromSecret(secret: ByteArray): ByteArray {
        require(secret.size == 32)
        return X25519PrivateKeyParameters(secret, 0).generatePublicKey().encoded
    }

    fun x25519SharedSecret(secret: ByteArray, publicKey: ByteArray): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(secret, 0))
        val out = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(publicKey, 0), out, 0)
        return out
    }

    // ---- HSalsa20 (NaCl core, needed for crypto_box key derivation) ----

    private fun rotl32(v: Int, n: Int): Int = (v shl n) or (v ushr (32 - n))

    private fun quarterRound(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[b] = x[b] xor rotl32(x[a] + x[d], 7)
        x[c] = x[c] xor rotl32(x[b] + x[a], 9)
        x[d] = x[d] xor rotl32(x[c] + x[b], 13)
        x[a] = x[a] xor rotl32(x[d] + x[c], 18)
    }

    private fun load32LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun store32LE(v: Int, out: ByteArray, off: Int) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v shr 8) and 0xFF).toByte()
        out[off + 2] = ((v shr 16) and 0xFF).toByte()
        out[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun salsaRounds(x: IntArray) {
        repeat(10) {
            // column rounds
            quarterRound(x, 0, 4, 8, 12)
            quarterRound(x, 5, 9, 13, 1)
            quarterRound(x, 10, 14, 2, 6)
            quarterRound(x, 15, 3, 7, 11)
            // row rounds
            quarterRound(x, 0, 1, 2, 3)
            quarterRound(x, 5, 6, 7, 4)
            quarterRound(x, 10, 11, 8, 9)
            quarterRound(x, 15, 12, 13, 14)
        }
    }

    /** HSalsa20: 32-byte key, 16-byte input -> 32-byte output (NaCl crypto_core_hsalsa20). */
    fun hsalsa20(key: ByteArray, input: ByteArray): ByteArray {
        require(key.size == 32 && input.size == 16)
        val consts = "expand 32-byte k".toByteArray(Charsets.US_ASCII)
        val x = IntArray(16)
        x[0] = load32LE(consts, 0)
        x[5] = load32LE(consts, 4)
        x[10] = load32LE(consts, 8)
        x[15] = load32LE(consts, 12)
        for (i in 0 until 4) {
            x[1 + i] = load32LE(key, i * 4)
            x[11 + i] = load32LE(key, 16 + i * 4)
            x[6 + i] = load32LE(input, i * 4)
        }
        salsaRounds(x)
        val outIndices = intArrayOf(0, 5, 10, 15, 6, 7, 8, 9)
        val out = ByteArray(32)
        // HSalsa20 output words: state[0,5,10,15,6,7,8,9] interleaved per NaCl spec.
        val order = intArrayOf(
            x[0], x[5], x[10], x[15], x[6], x[7], x[8], x[9],
        )
        for (i in 0 until 8) store32LE(order[i], out, i * 4)
        return out
    }

    // ---- NaCl secretbox (XSalsa20-Poly1305, libsodium-compatible) ------

    /** crypto_secretbox_easy: returns MAC(16) || ciphertext. */
    fun secretboxEasy(message: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
        require(nonce.size == 24 && key.size == 32)
        val padded = ByteArray(32) + message
        val engine = XSalsa20Engine()
        engine.init(true, ParametersWithIV(KeyParameter(key), nonce))
        val xored = ByteArray(padded.size)
        engine.processBytes(padded, 0, padded.size, xored, 0)
        val polyKey = xored.copyOfRange(0, 32)
        val mac = Poly1305()
        mac.init(KeyParameter(polyKey))
        mac.update(xored, 32, xored.size - 32)
        val tag = ByteArray(16)
        mac.doFinal(tag, 0)
        return tag + xored.copyOfRange(32, xored.size)
    }

    /** crypto_secretbox_open_easy; throws on MAC mismatch. */
    fun secretboxOpenEasy(ciphertext: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
        require(ciphertext.size >= 16 && nonce.size == 24 && key.size == 32)
        val macBytes = ciphertext.copyOfRange(0, 16)
        val ct = ciphertext.copyOfRange(16, ciphertext.size)
        // Derive the Poly1305 key from the first 32 keystream bytes.
        val probe = XSalsa20Engine()
        probe.init(true, ParametersWithIV(KeyParameter(key), nonce))
        val zeros = ByteArray(32)
        val keystream = ByteArray(32)
        probe.processBytes(zeros, 0, 32, keystream, 0)
        val mac = Poly1305()
        mac.init(KeyParameter(keystream))
        mac.update(ct, 0, ct.size)
        val expected = ByteArray(16)
        mac.doFinal(expected, 0)
        require(expected.contentEquals(macBytes)) { "secretbox MAC verification failed" }
        // Decrypt: stream position 32 onward.
        val engine = XSalsa20Engine()
        engine.init(false, ParametersWithIV(KeyParameter(key), nonce))
        val padded = ByteArray(32) + ct
        val plain = ByteArray(padded.size)
        engine.processBytes(padded, 0, padded.size, plain, 0)
        return plain.copyOfRange(32, plain.size)
    }

    // ---- NaCl box (crypto_box_easy / open_easy) -------------------------

    private fun boxPrecompute(recipientX25519Pub: ByteArray, secret: ByteArray): ByteArray {
        val shared = x25519SharedSecret(secret, recipientX25519Pub)
        return hsalsa20(shared, ByteArray(16))
    }

    /** crypto_box_easy: returns sealed box = secretbox(shared-derived key). */
    fun boxEasy(message: ByteArray, nonce: ByteArray, recipientX25519Pub: ByteArray, senderSecret: ByteArray): ByteArray {
        val key = boxPrecompute(recipientX25519Pub, senderSecret)
        return secretboxEasy(message, nonce, key)
    }

    fun boxOpenEasy(ciphertext: ByteArray, nonce: ByteArray, senderX25519Pub: ByteArray, recipientSecret: ByteArray): ByteArray {
        val key = boxPrecompute(senderX25519Pub, recipientSecret)
        return secretboxOpenEasy(ciphertext, nonce, key)
    }

    // ---- XChaCha20-Poly1305 (IETF) --------------------------------------

    private fun chachaQuarterRound(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]; x[d] = rotl32(x[d] xor x[a], 16)
        x[c] += x[d]; x[b] = rotl32(x[b] xor x[c], 12)
        x[a] += x[b]; x[d] = rotl32(x[d] xor x[a], 8)
        x[c] += x[d]; x[b] = rotl32(x[b] xor x[c], 7)
    }

    /** HChaCha20: 32-byte key + 16-byte nonce -> 32-byte subkey. */
    fun hchacha20(key: ByteArray, nonce: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 16)
        val consts = "expand 32-byte k".toByteArray(Charsets.US_ASCII)
        val x = IntArray(16)
        x[0] = load32LE(consts, 0); x[1] = load32LE(consts, 4)
        x[2] = load32LE(consts, 8); x[3] = load32LE(consts, 12)
        for (i in 0 until 8) x[4 + i] = load32LE(key, i * 4)
        for (i in 0 until 4) x[12 + i] = load32LE(nonce, i * 4)
        repeat(10) {
            chachaQuarterRound(x, 0, 4, 8, 12)
            chachaQuarterRound(x, 1, 5, 9, 13)
            chachaQuarterRound(x, 2, 6, 10, 14)
            chachaQuarterRound(x, 3, 7, 11, 15)
            chachaQuarterRound(x, 0, 5, 10, 15)
            chachaQuarterRound(x, 1, 6, 11, 12)
            chachaQuarterRound(x, 2, 7, 8, 13)
            chachaQuarterRound(x, 3, 4, 9, 14)
        }
        val out = ByteArray(32)
        val order = intArrayOf(x[0], x[1], x[2], x[3], x[12], x[13], x[14], x[15])
        for (i in 0 until 8) store32LE(order[i], out, i * 4)
        return out
    }

    /** XChaCha20-Poly1305 encrypt; output is ciphertext || 16-byte tag (libsodium detached-tag appended form). */
    fun xchachaEncrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 24)
        val subkey = hchacha20(key, nonce.copyOfRange(0, 16))
        val ietfNonce = ByteArray(4) + nonce.copyOfRange(16, 24)
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(subkey), 128, ietfNonce, aad))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }

    /** IETF ChaCha20-Poly1305 encrypt (12-byte nonce, no AAD); output is ciphertext || 16-byte tag. */
    fun chacha20Poly1305Encrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 12)
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), 128, nonce, ByteArray(0)))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }

    /** IETF ChaCha20-Poly1305 decrypt (12-byte nonce, no AAD); input is ciphertext || 16-byte tag. Throws on tag mismatch. */
    fun chacha20Poly1305Decrypt(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 12)
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), 128, nonce, ByteArray(0)))
        val out = ByteArray(cipher.getOutputSize(ciphertext.size))
        var len = cipher.processBytes(ciphertext, 0, ciphertext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }

    fun xchachaDecrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 24)
        val subkey = hchacha20(key, nonce.copyOfRange(0, 16))
        val ietfNonce = ByteArray(4) + nonce.copyOfRange(16, 24)
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(subkey), 128, ietfNonce, aad))
        val out = ByteArray(cipher.getOutputSize(ciphertext.size))
        var len = cipher.processBytes(ciphertext, 0, ciphertext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }
}
