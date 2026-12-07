package win.tinyweb.wire

import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Backup keys (BK2): digest known answers, registration/blessing
 * shapes, status decoding, and the byte-compatible backup file.
 * Digest vectors are the iOS/Rust known answers — if one ever
 * disagrees, STOP and report, never adjust the vector.
 */
class BackupKeysTest {

    private fun byteRange(start: Int, end: Int): ByteArray = ByteArray(end - start) { (start + it).toByte() }

    private fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest()
    }

    private fun u64le(v: Long): ByteArray = ByteArray(8) { ((v ushr (8 * it)) and 0xFF).toByte() }

    private inline fun <reified T : Throwable> expectThrows(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            fail("expected ${T::class.simpleName}, got $e")
        }
        fail("expected ${T::class.simpleName}, nothing was thrown")
        throw AssertionError("unreachable")
    }

    // MARK: Digest known answers (computed from raw parts, plus iOS vectors)

    @Test fun registrationDigestMatchesRawPartsAndKnownAnswer() {
        val member = byteRange(0, 32)
        val backup = byteRange(32, 64)
        val expected = sha256("TWBACKUPREG\u0000".toByteArray(Charsets.UTF_8), member, backup, u64le(1_700_000_000L))
        val digest = Digests.backupRegistrationDigest(member, backup, 1_700_000_000L)
        assertArrayEquals(expected, digest)
        assertEquals("7ab493af6bedef5ac5e04494fae7111b8d92eb366ca6db1abd0529292ff7f4d0", Hex.encode(digest))
    }

    @Test fun blessingDigestMatchesRawPartsAndKnownAnswer() {
        val member = byteRange(0, 32)
        val device = byteRange(64, 96)
        val expected = sha256(
            "TWBACKUPBLESS\u0000".toByteArray(Charsets.UTF_8), member, device,
            sha256("Test Phone".toByteArray(Charsets.UTF_8)), u64le(1_700_000_000L),
        )
        val digest = Digests.backupBlessingDigest(member, device, "Test Phone", 1_700_000_000L)
        assertArrayEquals(expected, digest)
        assertEquals("5a00c774ba9c0636849ce2e349183cc546bc25462d7f47b1889a621d646cde7c", Hex.encode(digest))
    }

    // MARK: Registration / blessing

    @Test fun registrationSignsVerifiablyWithMemberKey() {
        val member = Identity.generate("Alice")
        val (backupPub, _) = Crypto.generateEd25519Keypair()
        val registration = BackupKeyRegistration.make(member, backupPub, 1_700_000_000L)
        assertEquals(Hex.encode(backupPub), registration.backup_pubkey)
        assertEquals(1_700_000_000L, registration.timestamp)
        val digest = Digests.backupRegistrationDigest(member.memberPubkey, backupPub, 1_700_000_000L)
        assertTrue(Crypto.ed25519Verify(Hex.decode(registration.signature), digest, member.memberPubkey))
        assertFalse(Crypto.ed25519Verify(Hex.decode(registration.signature), digest, backupPub))
        // Body carries exactly the documented keys, and no member_pubkey.
        val body = BackupKeys.registrationBody(registration)
        assertTrue(body.contains("\"backup_pubkey\":\"${Hex.encode(backupPub)}\""))
        assertTrue(body.contains("\"timestamp\":1700000000"))
        assertTrue(body.contains("\"signature\":\"${registration.signature}\""))
        assertFalse(body.contains("member_pubkey"))
    }

    @Test fun registrationRejectsBackupEqualsMemberAndBadLengths() {
        val member = Identity.generate("Alice")
        expectThrows<BackupKeyError.BackupKeyEqualsMemberKey> {
            BackupKeyRegistration.make(member, member.memberPubkey, 1L)
        }
        expectThrows<BackupKeyError.InvalidBackupPubkeyLength> {
            BackupKeyRegistration.make(member, ByteArray(31), 1L)
        }
        val badMember = member.copy(memberPubkey = ByteArray(16))
        expectThrows<BackupKeyError.InvalidMemberPubkeyLength> {
            BackupKeyRegistration.make(badMember, Crypto.generateEd25519Keypair().first, 1L)
        }
    }

    @Test fun blessingVerifiesUnderBackupPubkeyOnly() {
        val memberSeed = byteRange(0, 32)
        val backupSeed = byteRange(32, 64)
        val memberPub = Crypto.ed25519PublicFromSeed(memberSeed)
        val backupPub = Crypto.ed25519PublicFromSeed(backupSeed)
        val devicePub = Crypto.ed25519PublicFromSeed(byteRange(64, 96))
        val blessing = BackupBlessing.make(memberPub, devicePub, "Test Phone", 1_700_000_000L, backupSeed)
        assertEquals(Hex.encode(memberPub), blessing.member_pubkey)
        assertEquals(Hex.encode(devicePub), blessing.device_pubkey)
        assertEquals("Test Phone", blessing.device_label)
        val digest = Digests.backupBlessingDigest(memberPub, devicePub, "Test Phone", 1_700_000_000L)
        assertTrue(Crypto.ed25519Verify(Hex.decode(blessing.signature), digest, backupPub))
        assertFalse(Crypto.ed25519Verify(Hex.decode(blessing.signature), digest, memberPub))
        val body = BackupKeys.blessingBody(blessing)
        assertTrue(body.contains("\"device_label\":\"Test Phone\""))
        assertTrue(body.contains("\"timestamp\":1700000000"))
        expectThrows<BackupKeyError.InvalidMemberPubkeyLength> {
            BackupBlessing.make(ByteArray(3), devicePub, "x", 1L, backupSeed)
        }
        expectThrows<BackupKeyError.InvalidDevicePubkeyLength> {
            BackupBlessing.make(memberPub, ByteArray(3), "x", 1L, backupSeed)
        }
    }

    // MARK: Status / approve-result decoding

    @Test fun statusDecodeFullNullAndMissing() {
        val full = BackupKeyStatus.decode("""{"member_pubkey":"${"aa".repeat(32)}","backup_pubkey":"${"bb".repeat(32)}","set_by":"${"aa".repeat(32)}","updated_at":1700000001}""")
        assertTrue(full.isRegistered)
        assertEquals("bb".repeat(32), full.backupPubkey)
        assertEquals(1700000001L, full.updatedAt)

        val none = BackupKeyStatus.decode("""{"member_pubkey":"${"aa".repeat(32)}","backup_pubkey":null,"set_by":null,"updated_at":null}""")
        assertFalse(none.isRegistered)
        assertNull(none.backupPubkey)
        assertNull(none.updatedAt)

        val missing = BackupKeyStatus.decode("""{}""")
        assertFalse(missing.isRegistered)
        assertNull(missing.backupPubkey)
        assertNull(missing.updatedAt)

        // Undecodable 200 body yields empty status (register path tolerance).
        val garbage = BackupKeys.decodeStatus("not json at all")
        assertFalse(garbage.isRegistered)
    }

    @Test fun approveResultDecodeTolerant() {
        val ok = BackupApproveResult.decode("""{"status":"approved","member_pubkey":"${"aa".repeat(32)}","device_pubkey":"${"cc".repeat(32)}","approver":"backup"}""")
        assertEquals("approved", ok.status)
        assertEquals("aa".repeat(32), ok.memberPubkey)
        assertEquals("cc".repeat(32), ok.devicePubkey)
        val empty = BackupKeys.decodeApproveResult("""{}""")
        assertNull(empty.status)
    }

    // MARK: PBKDF2 vectors (brief)

    @Test fun pbkdf2MatchesBriefVectors() {
        val salt = Hex.decode("00112233445566778899aabbccddeeff")
        val passphrase = "correct horse battery staple"
        assertEquals(
            "482822af9008db02d89c1e832851adfe0c8c2d20c7200565d7eecad875cf43c3",
            Hex.encode(TinyWebBackupFile.deriveKey(passphrase, salt, 210_000)),
        )
        assertEquals(
            "6f2acc6b0076843cde402bb78342374249b2fec22c70d1be502bd0e56113d107",
            Hex.encode(TinyWebBackupFile.deriveKey(passphrase, salt, 1)),
        )
        assertEquals(
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            Hex.encode(TinyWebBackupFile.pbkdf2SHA256("password".toByteArray(Charsets.UTF_8), "salt".toByteArray(Charsets.UTF_8), 1, 32)),
        )
        assertEquals(210_000, TinyWebBackupFile.DEFAULT_ITERATIONS)
    }

    // MARK: Backup file

    private fun fixtureFile(
        passphrase: String = "correct horse battery staple",
        iterations: Int = 1_000,
    ): TinyWebBackupFile {
        val memberSeed = byteRange(0, 32)
        val backupSeed = byteRange(32, 64)
        return TinyWebBackupFile.make(
            memberSeed = memberSeed,
            memberPubkey = Crypto.ed25519PublicFromSeed(memberSeed),
            backupSeed = backupSeed,
            backupPubkey = Crypto.ed25519PublicFromSeed(backupSeed),
            passphrase = passphrase,
            createdAt = 1_700_000_000L,
            iterations = iterations,
            salt = ByteArray(16) { 0xA1.toByte() },
            nonce = ByteArray(12) { 0xB2.toByte() },
        )
    }

    @Test fun backupFileRoundTripFixedSaltNonce() {
        val file = fixtureFile()
        val text = file.encoded()
        // Seeds never appear in the clear; pubkeys do.
        assertFalse(text.contains(Hex.encode(byteRange(0, 32))))
        assertFalse(text.contains(Hex.encode(byteRange(32, 64))))
        assertTrue(text.contains(file.member_pubkey))
        assertTrue(text.contains(file.backup_pubkey))
        val parsed = TinyWebBackupFile.decoded(text.toByteArray(Charsets.UTF_8))
        assertEquals(file, parsed)
        assertEquals("PBKDF2-HMAC-SHA256", parsed.kdf.algorithm)
        assertEquals("ChaCha20-Poly1305", parsed.cipher.algorithm)
        val opened = parsed.decrypt("correct horse battery staple")
        assertArrayEquals(byteRange(0, 32), opened.memberSeed)
        assertArrayEquals(byteRange(32, 64), opened.backupSeed)
        assertEquals(file.member_pubkey, Hex.encode(opened.memberPubkey))
        assertEquals(file.backup_pubkey, Hex.encode(opened.backupPubkey))
        // Compact (non-pretty) JSON parses too.
        val compact = """{"kind":"tinyweb-backup","version":1,"member_pubkey":"${file.member_pubkey}","backup_pubkey":"${file.backup_pubkey}","created_at":1700000000,"kdf":{"algorithm":"PBKDF2-HMAC-SHA256","iterations":1000,"salt":"${file.kdf.salt}"},"cipher":{"algorithm":"ChaCha20-Poly1305","nonce":"${file.cipher.nonce}","ciphertext":"${file.cipher.ciphertext}"}}"""
        assertArrayEquals(byteRange(0, 32), TinyWebBackupFile.decoded(compact).decrypt("correct horse battery staple").memberSeed)
    }

    @Test fun backupFileEncodedCarriesExactlyDocumentedFields() {
        val text = fixtureFile().encoded()
        for (field in listOf(
            "\"kind\"", "\"version\"", "\"member_pubkey\"", "\"backup_pubkey\"", "\"created_at\"",
            "\"kdf\"", "\"algorithm\"", "\"iterations\"", "\"salt\"",
            "\"cipher\"", "\"nonce\"", "\"ciphertext\"",
        )) assertTrue("missing $field in $text", text.contains(field))
        assertTrue(text.contains("\"kind\": \"tinyweb-backup\""))
        assertTrue(text.contains("\"version\": 1"))
        assertTrue(text.contains("\"created_at\": 1700000000"))
        assertTrue(text.contains("\"iterations\": 1000"))
    }

    @Test fun backupFileWrongPassphraseAndTamperedCiphertext() {
        val file = fixtureFile()
        expectThrows<BackupFileError.DecryptionFailed> { file.decrypt("wrong passphrase") }
        val ct = Hex.decode(file.cipher.ciphertext)
        ct[0] = (ct[0].toInt() xor 0xFF).toByte()
        val tampered = file.copy(cipher = file.cipher.copy(ciphertext = Hex.encode(ct)))
        expectThrows<BackupFileError.DecryptionFailed> { tampered.decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.EmptyPassphrase> { file.decrypt("") }
        expectThrows<BackupFileError.EmptyPassphrase> {
            TinyWebBackupFile.make(byteRange(0, 32), Crypto.ed25519PublicFromSeed(byteRange(0, 32)), byteRange(32, 64), Crypto.ed25519PublicFromSeed(byteRange(32, 64)), "", 1L)
        }
    }

    @Test fun backupFileWrongKindVersionKdfCipherAreMalformedFamily() {
        val file = fixtureFile()
        expectThrows<BackupFileError.UnsupportedKind> { file.copy(kind = "other").decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.UnsupportedVersion> { file.copy(version = 2).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.UnsupportedKDF> { file.copy(kdf = file.kdf.copy(algorithm = "argon2")).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.UnsupportedCipher> { file.copy(cipher = file.cipher.copy(algorithm = "AES-GCM")).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.MalformedFile> { file.copy(kdf = file.kdf.copy(iterations = 0)).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.MalformedFile> { file.copy(kdf = file.kdf.copy(iterations = 10_000_001)).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.MalformedFile> { file.copy(kdf = file.kdf.copy(salt = "aabb")).decrypt("correct horse battery staple") }
        expectThrows<BackupFileError.MalformedFile> { TinyWebBackupFile.decoded("not json".toByteArray(Charsets.UTF_8)) }
        expectThrows<BackupFileError.MalformedFile> { TinyWebBackupFile.decoded("""{"kind":"other"}""") }
    }

    @Test fun backupFilePubkeySeedMismatchIsKeyMismatch() {
        val file = fixtureFile()
        val otherPub = Hex.encode(Crypto.ed25519PublicFromSeed(byteRange(64, 96)))
        expectThrows<BackupFileError.KeyMismatch> {
            file.copy(member_pubkey = otherPub).decrypt("correct horse battery staple")
        }
        expectThrows<BackupFileError.KeyMismatch> {
            file.copy(backup_pubkey = otherPub).decrypt("correct horse battery staple")
        }
    }

    // MARK: Required fixture (fixed seeds/salt/nonce, for independent decryption)

    @Test fun fixtureFileMatchesFullJsonAndDecrypts() {
        val memberSeed = byteRange(0x00, 0x20) // 000102...1f
        val backupSeed = byteRange(0xa0, 0xc0) // a0a1...bf
        val file = TinyWebBackupFile.make(
            memberSeed = memberSeed,
            memberPubkey = Crypto.ed25519PublicFromSeed(memberSeed),
            backupSeed = backupSeed,
            backupPubkey = Crypto.ed25519PublicFromSeed(backupSeed),
            passphrase = "correct horse battery staple",
            createdAt = 1_764_800_000L,
            salt = Hex.decode("00112233445566778899aabbccddeeff"),
            nonce = Hex.decode("0c0d0e0f1011121314151617"),
        )
        assertEquals(FIXTURE_JSON, file.encoded())
        // The committed fixture resource is the same JSON, byte for byte.
        val resource = javaClass.getResource("/backup-fixture.json")?.readText()?.trimEnd('\n', '\r')
        assertEquals(FIXTURE_JSON, resource)
        val opened = TinyWebBackupFile.decoded(FIXTURE_JSON).decrypt("correct horse battery staple")
        assertArrayEquals(memberSeed, opened.memberSeed)
        assertArrayEquals(backupSeed, opened.backupSeed)
        assertEquals(file.member_pubkey, Hex.encode(Crypto.ed25519PublicFromSeed(memberSeed)))
        assertEquals(file.backup_pubkey, Hex.encode(Crypto.ed25519PublicFromSeed(backupSeed)))
    }

    companion object {
        // Fixed fixture: member seed 000102...1f, backup seed a0a1...bf,
        // passphrase "correct horse battery staple", salt 00112233445566778899aabbccddeeff,
        // nonce 0c0d0e0f1011121314151617, created_at 1764800000, 210000 iterations.
        // Also committed as wire/src/test/resources/backup-fixture.json.
        const val FIXTURE_JSON: String = """{
  "backup_pubkey": "4fd099ccd47d7893dfe9ec24414ecb0d9b5420232aad30d91c465be33cbe65c4",
  "cipher": {
    "algorithm": "ChaCha20-Poly1305",
    "ciphertext": "c14037e9b35d5233dade1359fc54fd56237537263156a297594ef581e8e3175dc7c420d6f4c4208142f90965a40847364f0e096404baf8a691609ccce23a641d86eb0e5253285a2ae9a7e90eeb6b9a50c33b32ace1fee3592027dcf1e1c6f97cbb53fdc620b6ac9a160f098fb253489415dc1824ce3c13a95b56fc3ab1a685b069bbc568c849fc87fc53580f6b3f87a5f5a850b6d5fc96dc1837d10ef18107686fffb29db38d69f48274ec6a2a2c4d18b768a2",
    "nonce": "0c0d0e0f1011121314151617"
  },
  "created_at": 1764800000,
  "kdf": {
    "algorithm": "PBKDF2-HMAC-SHA256",
    "iterations": 210000,
    "salt": "00112233445566778899aabbccddeeff"
  },
  "kind": "tinyweb-backup",
  "member_pubkey": "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8",
  "version": 1
}"""
    }
}
