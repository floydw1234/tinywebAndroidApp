package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {

    @Test
    fun hexRoundtrip() {
        val data = byteArrayOf(0x00, 0xFF.toByte(), 0x1A, 0x7F, 0x80.toByte())
        assertEquals("00ff1a7f80", Hex.encode(data))
        assertArrayEquals(data, Hex.decode("00FF1A7F80"))
    }

    @Test
    fun deviceCertificateDigestMatchesRustFormula() {
        // Hand-computed with the Rust formula:
        // SHA256("TWDEVCERT\0" || member || device || issued LE || expires LE || SHA256(label))
        val member = ByteArray(32) { 0x01 }
        val device = ByteArray(32) { 0x02 }
        val digest = Digests.deviceCertDigest(member, device, "phone", 1700000000L, 0L)
        val expected = Crypto.sha256(
            "TWDEVCERT\u0000".toByteArray(),
            member, device,
            Digests.u64leBytes(1700000000L), Digests.u64leBytes(0L),
            Crypto.sha256("phone".toByteArray()),
        )
        assertArrayEquals(expected, digest)
    }

    @Test
    fun deviceCertificateSignAndVerify() {
        val identity = Identity.generate("Alice")
        val cert = identity.deviceCertificate(1700000000L)
        assertTrue(Identity.verifyDeviceCertificate(cert))
        val bytes = cert.serialize()
        val parsed = DeviceCertificate.parse(bytes)
        assertArrayEquals(identity.memberPubkey, parsed.memberPubkey)
        assertArrayEquals(identity.devicePubkey, parsed.devicePubkey)
        assertEquals(identity.deviceLabel, parsed.label)
        assertTrue(Identity.verifyDeviceCertificate(parsed))
    }

    @Test
    fun requestDigestVerify() {
        val identity = Identity.generate("Bob")
        val headers = identity.signedHeaders("GET", "/users", "", 1700000000L)
        val nonce = Hex.decode(headers.getValue("X-Nonce"))
        val digest = Digests.requestDigest("GET", "/users", "", "1700000000", identity.memberPubkey, nonce = nonce)
        val sig = Hex.decode(headers.getValue("X-Signature"))
        assertTrue(Crypto.ed25519Verify(sig, digest, identity.memberPubkey))
        assertEquals(identity.memberHex(), headers["X-User-Pubkey"])
        // The nonce must be covered by the signature: the legacy (nonce-less) digest must not verify.
        val legacyDigest = Digests.requestDigest("GET", "/users", "", "1700000000", identity.memberPubkey)
        assertFalse(Crypto.ed25519Verify(sig, legacyDigest, identity.memberPubkey))
    }

    @Test
    fun signedHeadersNonceMakesSameRequestSignaturesDiffer() {
        val identity = Identity.generate("Bob")
        val body = "payload".toByteArray(Charsets.UTF_8)
        val first = identity.signedHeaders("POST", "/messages", "user=ab", 1700000000L, body)
        val second = identity.signedHeaders("POST", "/messages", "user=ab", 1700000000L, body)
        // Every signed request carries a fresh 16-byte nonce as 32 lowercase hex chars.
        for (headers in listOf(first, second)) {
            val nonceHex = headers.getValue("X-Nonce")
            assertEquals(32, nonceHex.length)
            assertTrue(nonceHex.all { it in '0'..'9' || it in 'a'..'f' })
            assertEquals(16, Hex.decode(nonceHex).size)
        }
        assertNotEquals(first.getValue("X-Nonce"), second.getValue("X-Nonce"))
        assertNotEquals(first.getValue("X-Signature"), second.getValue("X-Signature"))
        // Each signature verifies only against the digest that includes its own raw nonce bytes.
        for (headers in listOf(first, second)) {
            val nonce = Hex.decode(headers.getValue("X-Nonce"))
            val digest = Digests.requestDigest(
                "POST", "/messages", "user=ab", "1700000000", identity.memberPubkey, body, nonce,
            )
            val sig = Hex.decode(headers.getValue("X-Signature"))
            assertTrue(Crypto.ed25519Verify(sig, digest, identity.memberPubkey))
        }
    }

    @Test
    fun requestDigestWithNonceKnownAnswer() {
        val pubkey = ByteArray(32) { 3 }
        val nonce = ByteArray(16) { it.toByte() }
        val body = "payload".toByteArray(Charsets.UTF_8)
        val digest = Digests.requestDigest("GET", "/messages/recent", "user=ab", "1700000000", pubkey, body, nonce)
        val expected = Crypto.sha256(
            "TWREQUEST\u0000".toByteArray(Charsets.UTF_8),
            "GET".toByteArray(Charsets.UTF_8),
            "/messages/recent".toByteArray(Charsets.UTF_8),
            "user=ab".toByteArray(Charsets.UTF_8),
            "1700000000".toByteArray(Charsets.UTF_8),
            pubkey,
            nonce,
            Crypto.sha256(body),
        )
        assertArrayEquals(expected, digest)
        // Omitting the nonce keeps the legacy digest, and a different nonce changes it.
        val legacy = Digests.requestDigest("GET", "/messages/recent", "user=ab", "1700000000", pubkey, body)
        assertFalse(digest.contentEquals(legacy))
        val otherNonce = Digests.requestDigest(
            "GET", "/messages/recent", "user=ab", "1700000000", pubkey, body, ByteArray(16) { 9 },
        )
        assertFalse(digest.contentEquals(otherNonce))
    }

    /** Pinned to rust `request_digest_matches_manual_sha256` in api.rs. */
    @Test
    fun requestDigestBodyBoundKnownAnswer() {
        val pubkey = ByteArray(32) { 3 }
        val body = "payload".toByteArray(Charsets.UTF_8)
        val digest = Digests.requestDigest("GET", "/messages/recent", "user=ab", "1700000000", pubkey, body)
        val bodyHash = Crypto.sha256(body)
        val expected = Crypto.sha256(
            "TWREQUEST\u0000".toByteArray(Charsets.UTF_8),
            "GET".toByteArray(Charsets.UTF_8),
            "/messages/recent".toByteArray(Charsets.UTF_8),
            "user=ab".toByteArray(Charsets.UTF_8),
            "1700000000".toByteArray(Charsets.UTF_8),
            pubkey,
            bodyHash,
        )
        assertArrayEquals(expected, digest)
    }

    @Test
    fun requestDigestBodyBinding() {
        val pubkey = ByteArray(32) { 7 }
        val empty = Digests.requestDigest("POST", "/messages", "", "1700000001", pubkey)
        val withBody = Digests.requestDigest("POST", "/messages", "", "1700000001", pubkey, byteArrayOf(1, 2, 3))
        assertTrue(!empty.contentEquals(withBody))
        val other = Digests.requestDigest("POST", "/messages", "", "1700000001", pubkey, byteArrayOf(4))
        assertTrue(!withBody.contentEquals(other))
        val emptyHash = Crypto.sha256(ByteArray(0))
        val manualEmpty = Crypto.sha256(
            "TWREQUEST\u0000".toByteArray(Charsets.UTF_8),
            "POST".toByteArray(Charsets.UTF_8),
            "/messages".toByteArray(Charsets.UTF_8),
            "1700000001".toByteArray(Charsets.UTF_8),
            pubkey,
            emptyHash,
        )
        assertArrayEquals(manualEmpty, empty)
    }

    @Test
    fun ratchetKnownAnswerVector() {
        // Pinned in rust/src/sessions.rs::ratchet_known_answer_vector.
        val root = ByteArray(32) { 0x11 }
        val mk0 = Digests.deriveMessageKey(root)
        assertEquals(
            "d00408aa711fd302fe2e80959c56642654223ca7058c36901a867afe92381787",
            Hex.encode(mk0),
        )
        val chain1 = Digests.advanceChainKey(root)
        assertEquals(
            "3878f4eac1458397a520067d0087ba0967bd15e06d3b86b7312ef5d222fe2b31",
            Hex.encode(chain1),
        )
        val mk1 = Digests.deriveMessageKey(chain1)
        assertEquals(
            "5f0db29d692d81264311840d4d68e37e2ebf6eee053ad432270396d996207a2a",
            Hex.encode(mk1),
        )
        val nonce0 = Digests.messageNonce(mk0)
        assertEquals("3c72c3cd2c2374b4aaf2d53c4c6f654c052753766220d39f", Hex.encode(nonce0))
        val group = ByteArray(16) { 0x22 }
        val session = ByteArray(16) { 0x33 }
        val sender = ByteArray(32) { 0x44 }
        val ct = GroupCrypto.seal(mk0, group, session, 0L, sender, "tinyweb group kat".toByteArray())
        assertEquals(
            "79689d035c8fdd061ea5f28fe42da76ff9606b049e1f7bd0c8bc2f47bab56e845e",
            Hex.encode(ct),
        )
        val wrappedHash = Crypto.sha256("kat wrapped key".toByteArray())
        val shareDigest = Digests.groupShareDigest(
            group, session, sender,
            ByteArray(32) { 0x55 }, ByteArray(32) { 0x66 }, ByteArray(32) { 0x77 },
            1700000000L, wrappedHash,
        )
        assertEquals(
            "ebca0a43923dd18692564345fcc5f2fc8c6439e3842b7f0dca484ab36fe72340",
            Hex.encode(shareDigest),
        )
    }

    @Test
    fun groupSessionSenderReceiverRoundtrip() {
        val groupId = ByteArray(16) { 0x22 }
        val senderMember = ByteArray(32) { 0x44 }
        val (sender, rootKey) = SenderSession.create(groupId, senderMember)
        val receiver = ReceiverSession(groupId, sender.sessionId, senderMember, rootKey)
        val (i0, c0) = sender.sealNext("hello".toByteArray())
        val (i1, c1) = sender.sealNext("world".toByteArray())
        assertEquals("hello", String(receiver.open(i0, c0)))
        assertEquals("world", String(receiver.open(i1, c1)))
    }

    @Test
    fun legacyPayloadRoundtripBetweenIdentities() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val plaintext = "hi bob — payload v1".toByteArray()
        val encrypted = PayloadCrypto.encryptPayload(plaintext, listOf(bob.memberPubkey, alice.memberPubkey))
        val decrypted = PayloadCrypto.decryptPayload(
            encrypted.payloadNonce, encrypted.ephemeralPubkey, encrypted.ciphertext,
            encrypted.keywraps, bob.memberPubkey, bob.memberSecret,
        )
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun envelopeAndMessageSerialization() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val header = EnvelopeHeader(
            version = 1, contentType = 25, schemaVersion = 1,
            timestamp = 1700000000L, senderPubkey = alice.devicePubkey,
            recipientsPubkey = listOf(bob.devicePubkey), groupId = ByteArray(16) { 0x09 },
        )
        val digest = Digests.envelopeDigest(header, byteArrayOf(1, 2, 3))
        val sig = Crypto.ed25519Sign(digest, alice.deviceSecret)
        val env = Envelope(header, ByteArray(24), ByteArray(32) { 0x07 }, byteArrayOf(1, 2, 3), emptyList(), sig)
        val parsed = Envelope.parse(env.serialize())
        assertEquals(25, parsed.header.contentType)
        assertArrayEquals(alice.devicePubkey, parsed.header.senderPubkey)
        assertArrayEquals(sig, parsed.signature)

        val msgHeader = MessageHeader(1, 1700000000L, alice.memberPubkey, listOf(bob.memberPubkey), ByteArray(0))
        val msgDigest = Digests.messageDigest(msgHeader, byteArrayOf(9, 9))
        assertEquals(32, msgDigest.size)
        val msg = TinyMessage(msgHeader, ByteArray(24), ByteArray(32), byteArrayOf(9, 9), emptyList(), ByteArray(64))
        val parsedMsg = TinyMessage.parse(msg.serialize())
        assertArrayEquals(alice.memberPubkey, parsedMsg.header.senderPubkey)
    }

    @Test
    fun enrollDigestsShape() {
        val member = ByteArray(32) { 0x0A }
        val device = ByteArray(32) { 0x0B }
        val certHash = Crypto.sha256(byteArrayOf(1, 2, 3))
        val approve = Digests.enrollApproveDigest(member, device, certHash, 1700000000L)
        assertEquals(32, approve.size)
        val codeHash = Digests.pairingCodeHash("  ABCDEF0123456789ABCDEF0123456789  ")
        assertArrayEquals(Crypto.sha256("abcdef0123456789abcdef0123456789".toByteArray()), codeHash)
        val nonce = ByteArray(32) { 0x0C }
        val presence = Digests.presenceDigest(nonce, codeHash, device)
        assertEquals(32, presence.size)
    }

    @Test
    fun messageSubmitParseRoundtrip() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val header = MessageHeader(
            version = 1, timestamp = 1700000000L, senderPubkey = alice.memberPubkey,
            recipientsPubkey = listOf(bob.memberPubkey, alice.memberPubkey), groupId = ByteArray(0),
        )
        val enc = PayloadCrypto.encryptPayload("hello".toByteArray(), listOf(bob.memberPubkey, alice.memberPubkey))
        val msgDigest = Digests.messageDigest(header, enc.ciphertext)
        val sig = Crypto.ed25519Sign(msgDigest, alice.memberSecret)
        val msg = TinyMessage(
            header = header,
            payloadNonce = enc.payloadNonce,
            ephemeralPubkey = enc.ephemeralPubkey,
            payloadCiphertext = enc.ciphertext,
            keywraps = enc.keywraps.map { MessageRecipientKeyWrap(it.recipientPubkey, it.keyNonce, it.wrappedKey) },
            signature = sig,
        )
        val parsed = TinyMessage.parse(msg.serialize())
        val plain = PayloadCrypto.decryptPayload(
            parsed.payloadNonce, parsed.ephemeralPubkey, parsed.payloadCiphertext,
            parsed.keywraps.map { RecipientKeyWrap(it.recipientPubkey, it.keyNonce, it.wrappedKey) },
            bob.memberPubkey, bob.memberSecret,
        )
        assertEquals("hello", String(plain))
        assertTrue(Crypto.ed25519Verify(parsed.signature, Digests.messageDigest(parsed.header, parsed.payloadCiphertext), alice.memberPubkey))
    }
}
