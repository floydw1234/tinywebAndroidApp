package win.tinyweb.wire

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Backup keys, mirroring iOS `BackupKeys.swift` + `BackupFile.swift`:
 * every member can register one fresh Ed25519 backup keypair with the
 * family box; the backup private key lives only in one encrypted backup
 * file the member saves; on a new phone the backup key blesses that
 * phone's fresh device key so the box trusts it.
 *
 * Server contract (BK1, field-checked against the Rust box):
 * - `POST /members/backup-key` (TWREQUEST): register/replace.
 * - `GET /members/backup-key?member=<hex>`: registered state.
 * - `DELETE /members/backup-key`: remove (member themself, no body).
 * - `POST /enroll/backup-approve` (unsigned): the backup blessing.
 */

/** Typed backup-key failures, mirroring iOS `BackupKeyError`. */
sealed class BackupKeyError(message: String) : Exception(message) {
    object BackupKeyEqualsMemberKey : BackupKeyError("backup key equals member key")
    object InvalidBackupPubkeyLength : BackupKeyError("invalid backup pubkey length")
    object InvalidMemberPubkeyLength : BackupKeyError("invalid member pubkey length")
    object InvalidDevicePubkeyLength : BackupKeyError("invalid device pubkey length")
}

/** Typed backup-file failures, mirroring iOS `BackupFileError`. */
sealed class BackupFileError(message: String) : Exception(message) {
    object EmptyPassphrase : BackupFileError("empty passphrase")
    data class MalformedFile(val detail: String) : BackupFileError("malformed backup file: $detail")
    data class UnsupportedKind(val kind: String) : BackupFileError("unsupported backup file kind: $kind")
    data class UnsupportedVersion(val version: Int) : BackupFileError("unsupported backup file version: $version")
    data class UnsupportedKDF(val algorithm: String) : BackupFileError("unsupported backup file kdf: $algorithm")
    data class UnsupportedCipher(val algorithm: String) : BackupFileError("unsupported backup file cipher: $algorithm")
    object DecryptionFailed : BackupFileError("backup file decryption failed")
    object KeyMismatch : BackupFileError("backup file keys do not match")
    data class InvalidSeed(val field: String) : BackupFileError("invalid seed in backup file: $field")
}

/** Body of `POST /members/backup-key`: backup pubkey + MEMBER signature over the TWBACKUPREG digest. */
data class BackupKeyRegistration(
    val backup_pubkey: String,
    val timestamp: Long,
    val signature: String,
) {
    companion object {
        fun make(member: Identity, backupPubkey: ByteArray, timestamp: Long): BackupKeyRegistration {
            if (backupPubkey.size != 32) throw BackupKeyError.InvalidBackupPubkeyLength
            if (member.memberPubkey.size != 32) throw BackupKeyError.InvalidMemberPubkeyLength
            if (backupPubkey.contentEquals(member.memberPubkey)) throw BackupKeyError.BackupKeyEqualsMemberKey
            val digest = Digests.backupRegistrationDigest(member.memberPubkey, backupPubkey, timestamp)
            val signature = Crypto.ed25519Sign(digest, member.memberSecret)
            return BackupKeyRegistration(Hex.encode(backupPubkey), timestamp, Hex.encode(signature))
        }
    }
}

/** Registered backup-key state from `GET /members/backup-key`; missing/null backup pubkey means none. */
data class BackupKeyStatus(
    val backupPubkey: String? = null,
    val updatedAt: Long? = null,
    val can: Capabilities = Capabilities.NONE,
) {
    val isRegistered: Boolean get() = !backupPubkey.isNullOrEmpty()

    companion object {
        /** Tolerant decoder: missing/null fields read as none. */
        fun decode(json: String): BackupKeyStatus = BackupKeyStatus(
            backupPubkey = NodeClient.extractJsonString(json, "backup_pubkey")?.takeIf { it.isNotEmpty() },
            updatedAt = NodeClient.extractJsonLong(json, "updated_at"),
            can = Capabilities.parse(json),
        )
    }
}

/** Body of `POST /enroll/backup-approve`: new device key blessed by the BACKUP key over TWBACKUPBLESS. */
data class BackupBlessing(
    val member_pubkey: String,
    val device_pubkey: String,
    val device_label: String,
    val timestamp: Long,
    val signature: String,
) {
    companion object {
        fun make(
            memberPubkey: ByteArray,
            devicePubkey: ByteArray,
            deviceLabel: String,
            timestamp: Long,
            backupSeed: ByteArray,
        ): BackupBlessing {
            if (memberPubkey.size != 32) throw BackupKeyError.InvalidMemberPubkeyLength
            if (devicePubkey.size != 32) throw BackupKeyError.InvalidDevicePubkeyLength
            val digest = Digests.backupBlessingDigest(memberPubkey, devicePubkey, deviceLabel, timestamp)
            val signature = Crypto.ed25519Sign(digest, backupSeed)
            return BackupBlessing(
                Hex.encode(memberPubkey), Hex.encode(devicePubkey), deviceLabel, timestamp, Hex.encode(signature),
            )
        }
    }
}

/** Success reply from `POST /enroll/backup-approve`, decoded tolerantly (only the status matters). */
data class BackupApproveResult(
    val status: String? = null,
    val memberPubkey: String? = null,
    val devicePubkey: String? = null,
) {
    companion object {
        fun decode(json: String): BackupApproveResult = BackupApproveResult(
            status = NodeClient.extractJsonString(json, "status"),
            memberPubkey = NodeClient.extractJsonString(json, "member_pubkey"),
            devicePubkey = NodeClient.extractJsonString(json, "device_pubkey"),
        )
    }
}

/** Request bodies + decoders for the backup-key calls, in the Chores/Monitoring house style. */
object BackupKeys {
    private fun esc(s: String): String = NodeClient.jsonEscapeValue(s)

    fun registrationBody(registration: BackupKeyRegistration): String =
        "{\"backup_pubkey\":\"${esc(registration.backup_pubkey)}\",\"signature\":\"${esc(registration.signature)}\",\"timestamp\":${registration.timestamp}}"

    fun blessingBody(blessing: BackupBlessing): String =
        "{\"device_label\":\"${esc(blessing.device_label)}\",\"device_pubkey\":\"${esc(blessing.device_pubkey)}\",\"member_pubkey\":\"${esc(blessing.member_pubkey)}\",\"signature\":\"${esc(blessing.signature)}\",\"timestamp\":${blessing.timestamp}}"

    fun decodeStatus(json: String): BackupKeyStatus = BackupKeyStatus.decode(json)

    fun decodeApproveResult(json: String): BackupApproveResult = BackupApproveResult.decode(json)
}

/** The two seeds recovered from a backup file, with their derived pubkeys. */
data class BackupDecryptedKeys(
    val memberSeed: ByteArray,
    val backupSeed: ByteArray,
) {
    val memberPubkey: ByteArray get() = Crypto.ed25519PublicFromSeed(memberSeed)
    val backupPubkey: ByteArray get() = Crypto.ed25519PublicFromSeed(backupSeed)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackupDecryptedKeys) return false
        return memberSeed.contentEquals(other.memberSeed) && backupSeed.contentEquals(other.backupSeed)
    }

    override fun hashCode(): Int = 31 * memberSeed.contentHashCode() + backupSeed.contentHashCode()
}

/**
 * The ONE encrypted backup file a member saves. Byte-compatible with iOS:
 * PBKDF2-HMAC-SHA256 (210000 iterations for new files, 16-byte salt) +
 * IETF ChaCha20-Poly1305 (12-byte nonce, no AAD, ciphertext || 16-byte tag).
 * Plaintext is JSON `{"member_seed":"<hex>","backup_seed":"<hex>"}`.
 */
data class TinyWebBackupFile(
    val kind: String,
    val version: Int,
    val member_pubkey: String,
    val backup_pubkey: String,
    val created_at: Long,
    val kdf: KDF,
    val cipher: Cipher,
) {
    data class KDF(val algorithm: String, val iterations: Int, val salt: String)
    data class Cipher(val algorithm: String, val nonce: String, val ciphertext: String)

    /** The file as JSON: pretty-printed with sorted keys, like iOS `encoded()`. */
    fun encoded(): String = buildString {
        append("{\n")
        append("  \"backup_pubkey\": \"${esc(backup_pubkey)}\",\n")
        append("  \"cipher\": {\n")
        append("    \"algorithm\": \"${esc(cipher.algorithm)}\",\n")
        append("    \"ciphertext\": \"${esc(cipher.ciphertext)}\",\n")
        append("    \"nonce\": \"${esc(cipher.nonce)}\"\n")
        append("  },\n")
        append("  \"created_at\": $created_at,\n")
        append("  \"kdf\": {\n")
        append("    \"algorithm\": \"${esc(kdf.algorithm)}\",\n")
        append("    \"iterations\": ${kdf.iterations},\n")
        append("    \"salt\": \"${esc(kdf.salt)}\"\n")
        append("  },\n")
        append("  \"kind\": \"${esc(kind)}\",\n")
        append("  \"member_pubkey\": \"${esc(member_pubkey)}\",\n")
        append("  \"version\": $version\n")
        append("}")
    }

    fun encodedBytes(): ByteArray = encoded().toByteArray(Charsets.UTF_8)

    private fun esc(s: String): String = NodeClient.jsonEscapeValue(s)

    /**
     * Decrypts with [passphrase], validating exactly as iOS does: kind,
     * version, algorithm strings, iteration bounds, field lengths, AEAD,
     * then the seeds' derived pubkeys must equal the stated pubkeys.
     */
    fun decrypt(passphrase: String): BackupDecryptedKeys {
        if (passphrase.isEmpty()) throw BackupFileError.EmptyPassphrase
        if (kind != KIND_VALUE) throw BackupFileError.UnsupportedKind(kind)
        if (version != CURRENT_VERSION) throw BackupFileError.UnsupportedVersion(version)
        if (kdf.algorithm != KDF_ALGORITHM) throw BackupFileError.UnsupportedKDF(kdf.algorithm)
        if (cipher.algorithm != CIPHER_ALGORITHM) throw BackupFileError.UnsupportedCipher(cipher.algorithm)
        if (kdf.iterations !in 1..10_000_000) throw BackupFileError.MalformedFile("kdf.iterations")
        val salt: ByteArray
        val nonce: ByteArray
        val combined: ByteArray
        val memberPubkey: ByteArray
        val backupPubkey: ByteArray
        try {
            salt = Hex.decode(kdf.salt)
            nonce = Hex.decode(cipher.nonce)
            combined = Hex.decode(cipher.ciphertext)
            memberPubkey = Hex.decode(member_pubkey)
            backupPubkey = Hex.decode(backup_pubkey)
        } catch (e: Exception) {
            throw BackupFileError.MalformedFile("hex field")
        }
        if (salt.size != SALT_BYTE_COUNT || nonce.size != 12 || combined.size <= 16 ||
            memberPubkey.size != 32 || backupPubkey.size != 32
        ) throw BackupFileError.MalformedFile("field length")
        val key = deriveKey(passphrase, salt, kdf.iterations)
        val plaintextData: ByteArray = try {
            Crypto.chacha20Poly1305Decrypt(key, nonce, combined)
        } catch (e: Exception) {
            throw BackupFileError.DecryptionFailed
        }
        val plaintext = String(plaintextData, Charsets.UTF_8)
        val memberSeedHex = NodeClient.extractJsonString(plaintext, "member_seed")
        val backupSeedHex = NodeClient.extractJsonString(plaintext, "backup_seed")
        if (memberSeedHex == null || backupSeedHex == null) throw BackupFileError.DecryptionFailed
        val memberSeed: ByteArray
        val backupSeed: ByteArray
        try {
            memberSeed = Hex.decode(memberSeedHex)
            backupSeed = Hex.decode(backupSeedHex)
        } catch (e: Exception) {
            throw BackupFileError.DecryptionFailed
        }
        if (memberSeed.size != 32) throw BackupFileError.InvalidSeed("member_seed")
        if (backupSeed.size != 32) throw BackupFileError.InvalidSeed("backup_seed")
        val keys = BackupDecryptedKeys(memberSeed, backupSeed)
        if (!keys.memberPubkey.contentEquals(memberPubkey) || !keys.backupPubkey.contentEquals(backupPubkey)) {
            throw BackupFileError.KeyMismatch
        }
        return keys
    }

    companion object {
        const val KIND_VALUE: String = "tinyweb-backup"
        const val CURRENT_VERSION: Int = 1
        const val KDF_ALGORITHM: String = "PBKDF2-HMAC-SHA256"
        const val CIPHER_ALGORITHM: String = "ChaCha20-Poly1305"
        const val DEFAULT_ITERATIONS: Int = 210_000
        const val SALT_BYTE_COUNT: Int = 16

        /** Encrypts the member + backup seeds under [passphrase]. Salt/nonce are random unless injected (tests). */
        fun make(
            memberSeed: ByteArray,
            memberPubkey: ByteArray,
            backupSeed: ByteArray,
            backupPubkey: ByteArray,
            passphrase: String,
            createdAt: Long,
            iterations: Int = DEFAULT_ITERATIONS,
            salt: ByteArray? = null,
            nonce: ByteArray? = null,
        ): TinyWebBackupFile {
            if (passphrase.isEmpty()) throw BackupFileError.EmptyPassphrase
            if (iterations <= 0) throw BackupFileError.MalformedFile("iterations")
            val saltBytes = salt ?: Crypto.randomBytes(SALT_BYTE_COUNT)
            if (saltBytes.size != SALT_BYTE_COUNT) throw BackupFileError.MalformedFile("salt")
            val nonceBytes = nonce ?: Crypto.randomBytes(12)
            if (nonceBytes.size != 12) throw BackupFileError.MalformedFile("nonce")
            val plaintext = "{\"member_seed\":\"${Hex.encode(memberSeed)}\",\"backup_seed\":\"${Hex.encode(backupSeed)}\"}"
                .toByteArray(Charsets.UTF_8)
            val key = deriveKey(passphrase, saltBytes, iterations)
            val combined = Crypto.chacha20Poly1305Encrypt(key, nonceBytes, plaintext)
            return TinyWebBackupFile(
                kind = KIND_VALUE,
                version = CURRENT_VERSION,
                member_pubkey = Hex.encode(memberPubkey),
                backup_pubkey = Hex.encode(backupPubkey),
                created_at = createdAt,
                kdf = KDF(KDF_ALGORITHM, iterations, Hex.encode(saltBytes)),
                cipher = Cipher(CIPHER_ALGORITHM, Hex.encode(nonceBytes), Hex.encode(combined)),
            )
        }

        /** Convenience for the app: the member identity plus a fresh backup keypair `(pubkey, seed)`. */
        fun make(
            member: Identity,
            backupPubkey: ByteArray,
            backupSeed: ByteArray,
            passphrase: String,
            createdAt: Long,
            iterations: Int = DEFAULT_ITERATIONS,
            salt: ByteArray? = null,
            nonce: ByteArray? = null,
        ): TinyWebBackupFile = make(
            member.memberSecret, member.memberPubkey, backupSeed, backupPubkey,
            passphrase, createdAt, iterations, salt, nonce,
        )

        /** Parses backup-file JSON in any valid JSON form. Throws `MalformedFile` for anything else. */
        fun decoded(bytes: ByteArray): TinyWebBackupFile = decoded(String(bytes, Charsets.UTF_8))

        fun decoded(text: String): TinyWebBackupFile {
            val trimmed = text.trim()
            if (!trimmed.startsWith("{")) throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val kind = NodeClient.extractJsonString(trimmed, "kind")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val version = NodeClient.extractJsonLong(trimmed, "version")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val memberPubkey = NodeClient.extractJsonString(trimmed, "member_pubkey")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val backupPubkey = NodeClient.extractJsonString(trimmed, "backup_pubkey")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val createdAt = NodeClient.extractJsonLong(trimmed, "created_at")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val kdfText = extractNestedObject(trimmed, "kdf")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val cipherText = extractNestedObject(trimmed, "cipher")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val kdfAlgorithm = NodeClient.extractJsonString(kdfText, "algorithm")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val iterations = NodeClient.extractJsonLong(kdfText, "iterations")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val salt = NodeClient.extractJsonString(kdfText, "salt")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val cipherAlgorithm = NodeClient.extractJsonString(cipherText, "algorithm")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val nonce = NodeClient.extractJsonString(cipherText, "nonce")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            val ciphertext = NodeClient.extractJsonString(cipherText, "ciphertext")
                ?: throw BackupFileError.MalformedFile("not a tinyweb backup file")
            return TinyWebBackupFile(
                kind = kind,
                version = version.toInt(),
                member_pubkey = memberPubkey,
                backup_pubkey = backupPubkey,
                created_at = createdAt,
                kdf = KDF(kdfAlgorithm, iterations.toInt(), salt),
                cipher = Cipher(cipherAlgorithm, nonce, ciphertext),
            )
        }

        private fun extractNestedObject(json: String, key: String): String? {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return null
            val start = json.indexOf('{', idx)
            if (start < 0) return null
            var depth = 0; var inStr = false; var esc = false
            var i = start
            while (i < json.length) {
                val c = json[i]
                if (inStr) {
                    if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> depth++
                        '}' -> { depth--; if (depth == 0) return json.substring(start, i + 1) }
                    }
                }
                i++
            }
            return null
        }

        /** PBKDF2-HMAC-SHA256 deriving a 32-byte key from the passphrase. */
        fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray =
            pbkdf2SHA256(passphrase.toByteArray(Charsets.UTF_8), salt, iterations, 32)

        /** PBKDF2 (RFC 2898) with HMAC-SHA256. */
        fun pbkdf2SHA256(password: ByteArray, salt: ByteArray, iterations: Int, keyLength: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(password, "HmacSHA256"))
            val derived = mutableListOf<Byte>()
            var blockIndex = 1
            while (derived.size < keyLength) {
                val first = salt + byteArrayOf(
                    (blockIndex ushr 24).toByte(), (blockIndex ushr 16).toByte(),
                    (blockIndex ushr 8).toByte(), blockIndex.toByte(),
                )
                var u = mac.doFinal(first)
                val block = u.copyOf()
                if (iterations > 1) {
                    for (i in 1 until iterations) {
                        u = mac.doFinal(u)
                        for (j in block.indices) block[j] = (block[j].toInt() xor u[j].toInt()).toByte()
                    }
                }
                for (b in block) derived.add(b)
                blockIndex++
            }
            return ByteArray(keyLength) { derived[it] }
        }
    }
}
