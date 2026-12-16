package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Chat media (direct threads), mirroring the bench chatMedia.test.js
 * and iOS ChatMediaTests.swift suites: payload/media_ref coding, blob
 * crypto, key wraps, announcement envelope, caps, and the four
 * media states.
 */
class ChatMediaTest {

    private inline fun <reified T : Exception> assertThrowsChat(block: () -> Unit): T {
        try {
            block()
        } catch (e: Exception) {
            if (e is T) return e
            fail("expected ${T::class.simpleName}, got $e")
        }
        fail("expected ${T::class.simpleName}, nothing thrown")
        throw IllegalStateException("unreachable")
    }

    @Test fun fileValidationAllowsPhotoVideoAndRefusesOthersVisibly() {
        assertEquals("photo", ChatMedia.validate("image/png", 10))
        assertEquals("video", ChatMedia.validate("video/webm", 10))
        val unsupported = assertThrowsChat<ChatMediaError.UnsupportedType> {
            ChatMedia.validate("application/pdf", 10)
        }
        assertEquals("application/pdf", unsupported.mimeType)
        assertTrue(unsupported.plainMessage.contains("Unsupported media type"))
        val tooBigPhoto = assertThrowsChat<ChatMediaError.TooLarge> {
            ChatMedia.validate("image/jpeg", ChatMedia.MAX_CHAT_PHOTO_BYTES + 1)
        }
        assertEquals("photo", tooBigPhoto.kind)
        assertEquals(ChatMedia.MAX_CHAT_PHOTO_BYTES, tooBigPhoto.cap)
        val tooBigVideo = assertThrowsChat<ChatMediaError.TooLarge> {
            ChatMedia.validate("video/mp4", ChatMedia.MAX_CHAT_VIDEO_BYTES + 1)
        }
        assertEquals("video", tooBigVideo.kind)
    }

    @Test fun ciphertextCapCheckRefusesOversizePreparedMedia() {
        ChatMedia.assertCiphertextWithinCap("photo", ChatMedia.MAX_CHAT_PHOTO_BYTES)
        assertThrowsChat<ChatMediaError.PreparedTooLarge> {
            ChatMedia.assertCiphertextWithinCap("photo", ChatMedia.MAX_CHAT_PHOTO_BYTES + 1)
        }
        assertThrowsChat<ChatMediaError.PreparedTooLarge> {
            ChatMedia.assertCiphertextWithinCap("video", ChatMedia.MAX_CHAT_VIDEO_BYTES + 1)
        }
    }

    @Test fun blobEncryptDecryptRoundTripsAndIdIsSha256() {
        val plaintext = "fake jpeg bytes".toByteArray(Charsets.UTF_8)
        val encrypted = ChatMedia.encryptBlob(plaintext)
        assertArrayEquals(Crypto.sha256(encrypted.blobBytes), encrypted.blobId)
        assertEquals(plaintext.size + 24 + 16, encrypted.blobBytes.size)
        assertArrayEquals(plaintext, ChatMedia.decryptBlob(encrypted.blobBytes, encrypted.blobKey))
        assertThrowsChat<ChatMediaError.DecryptFailed> {
            ChatMedia.decryptBlob(encrypted.blobBytes, Crypto.randomBytes(32))
        }
        assertThrowsChat<ChatMediaError.BlobTooShort> {
            ChatMedia.decryptBlob(ByteArray(10), encrypted.blobKey)
        }
    }

    @Test fun blobKeyWrapsOpenOnlyForTheNamedRecipient() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val eve = Identity.generate("Eve")
        val blobKey = Crypto.randomBytes(32)
        val wraps = ChatMedia.wrapBlobKey(blobKey, listOf(alice.memberPubkey, bob.memberPubkey))
        assertEquals(2, wraps.size)
        assertArrayEquals(alice.memberPubkey, wraps[0].recipientMemberPubkey)
        assertArrayEquals(alice.memberPubkey, wraps[0].recipientDevicePubkey)
        assertArrayEquals(blobKey, ChatMedia.unwrapBlobKey(wraps, bob.memberPubkey, bob.memberSecret))
        assertThrowsChat<ChatMediaError.NoKeyWrap> {
            ChatMedia.unwrapBlobKey(wraps, eve.memberPubkey, eve.memberSecret)
        }
    }

    @Test fun announcementEnvelopeRoundTripsAndDigestIsTamperEvident() {
        val alice = Identity.generate("Alice")
        val blobId = Crypto.sha256(byteArrayOf(1, 2, 3))
        val blobKey = Crypto.randomBytes(32)
        val wraps = ChatMedia.wrapBlobKey(blobKey, listOf(alice.memberPubkey))
        val envelope = ChatMedia.buildAnnouncementEnvelope(
            blobId, 42, "photo", "cat.jpg", wraps, alice, 1_700_000_000L,
        )
        assertEquals(ContentTypes.BLOB_ANNOUNCEMENT, envelope.header.contentType)
        val record = ChatMedia.announcementInEnvelope(envelope)
        assertEquals("photo", record.kind)
        assertEquals(42L, record.size)
        assertFalse(record.deleted)
        assertArrayEquals(blobId, record.blobId)
        assertEquals(1, record.keyWraps.size)
        assertTrue(record.groupId.isEmpty())
        assertTrue(record.sessionId.isEmpty())
        assertFalse(record.library)
        assertTrue(Watch.verifyBlobAnnouncement(record))
        val tampered = record.copy(size = 43L)
        assertFalse(Watch.verifyBlobAnnouncement(tampered))
        assertNotEquals(
            Hex.encode(Digests.blobDigest(tampered)),
            Hex.encode(Digests.blobDigest(record)),
        )
    }

    @Test fun chatPayloadMediaProtobufRoundTripsLegacyTextStaysText() {
        val blobId = Crypto.sha256(byteArrayOf(9, 9, 9))
        val payload = DirectMessage("a caption", blobId, 0L).serialize()
        val decoded = ChatMedia.decodeChatPayload(payload)
        assertTrue(decoded.isMedia)
        assertEquals("a caption", decoded.text)
        assertArrayEquals(blobId, decoded.mediaRef)

        val legacy = ChatMedia.decodeChatPayload("hello there".toByteArray(Charsets.UTF_8))
        assertFalse(legacy.isMedia)
        assertEquals("hello there", legacy.text)
        assertNull(legacy.mediaRef)

        val emptyCaption = ChatMedia.decodeChatPayload(DirectMessage("", blobId, 0L).serialize())
        assertTrue(emptyCaption.isMedia)
        assertEquals("", emptyCaption.text)

        // DirectMessage wire shape is content.proto fields 1-3.
        assertEquals(0x0A.toByte(), DirectMessage("a caption", blobId, 0L).serialize()[0])
    }

    @Test fun decodeChatPayloadAcceptsBenchExplicitZeroReplyTimestamp() {
        val blobId = Crypto.sha256(byteArrayOf(0xab.toByte(), 0xcd.toByte()))
        val androidWire = DirectMessage("crossproof bench photo caption", blobId, 0L).serialize()
        val benchWire = androidWire + byteArrayOf(0x18, 0x00) // field 3, varint 0 (protobufjs default)
        assertFalse(benchWire.contentEquals(androidWire))
        val androidDecoded = ChatMedia.decodeChatPayload(androidWire)
        assertTrue(androidDecoded.isMedia)
        assertEquals("crossproof bench photo caption", androidDecoded.text)
        assertArrayEquals(blobId, androidDecoded.mediaRef)
        val benchDecoded = ChatMedia.decodeChatPayload(benchWire)
        assertTrue(benchDecoded.isMedia)
        assertEquals(androidDecoded.text, benchDecoded.text)
        assertArrayEquals(blobId, benchDecoded.mediaRef)
    }

    @Test fun directMediaMessageEndToEndDecryptsForRecipient() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val blobId = Crypto.sha256(byteArrayOf(7, 7, 7))
        val message = Chat.buildDirectMessageWithMedia(alice, bob.memberPubkey, "look", blobId, 1_700_000_200L)
        val decoded = Chat.decodeDirect(message, bob)
        assertEquals("look", decoded.text)
        assertArrayEquals(blobId, decoded.mediaRef)
        assertTrue(decoded.isMedia)
        assertArrayEquals(alice.memberPubkey, message.header.senderPubkey)

        // Legacy text messages still decode as text with no media.
        val plain = Chat.buildDirectMessage(alice, bob.memberPubkey, "hello", 1_700_000_201L)
        val plainDecoded = Chat.decodeDirect(plain, bob)
        assertEquals("hello", plainDecoded.text)
        assertNull(plainDecoded.mediaRef)
        assertFalse(plainDecoded.isMedia)
    }

    @Test fun fourMediaStatesResolveFromFacts() {
        val deleted = BlobAnnouncement(deleted = true)
        assertEquals(
            ChatMediaState.REMOVED,
            ChatMedia.resolveMediaState(deleted, 200, false),
        )
        assertEquals(
            ChatMediaState.PENDING,
            ChatMedia.resolveMediaState(BlobAnnouncement(), 404, false),
        )
        assertEquals(
            ChatMediaState.READY,
            ChatMedia.resolveMediaState(BlobAnnouncement(), 200, false),
        )
        assertEquals(
            ChatMediaState.DECRYPT_FAILED,
            ChatMedia.resolveMediaState(BlobAnnouncement(), 200, true),
        )
        assertEquals(
            ChatMediaState.PENDING,
            ChatMedia.resolveMediaState(null, 404, false),
        )
        assertEquals("Media removed", ChatMedia.stateLabel(ChatMediaState.REMOVED))
        assertEquals("Media could not be decrypted.", ChatMedia.stateLabel(ChatMediaState.DECRYPT_FAILED))
        assertEquals("Media not yet available on this box — tap Retry.", ChatMedia.stateLabel(ChatMediaState.PENDING))
    }
}
