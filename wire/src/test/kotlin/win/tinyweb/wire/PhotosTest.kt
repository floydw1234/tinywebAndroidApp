package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Photo wall (types 184 + 165 + 176): digest known-answer
 * vectors built independently in the test, post_id derivation,
 * seven-field payload JSON, tolerant reply decoding, random
 * comment ids, and envelope round-trips. Mirrors the Rust
 * photoposts.rs / photocomments.rs contract (Rust wins).
 */
class PhotosTest {

    private val aliceHex = "aa".repeat(32)
    private val bobHex = "bb".repeat(32)
    private val blobHex = "11".repeat(32)
    private val createdAt = 1_700_000_100L

    private fun u64le(v: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

    private fun lp(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array() + b
    }

    private fun fieldNames(json: String): Set<String> =
        Regex("\"([a-z_0-9]+)\"\\s*:").findAll(json).map { it.groupValues[1] }.toSet()

    // ---- Digests: known-answer vectors constructed independently ----

    @Test fun photoPostDigestMatchesIndependentConstruction() {
        val alice = Identity.generate("Alice")
        val blobId = Hex.decode(blobHex)
        val postId = Digests.derivedPhotoPostId(blobId)
        val expected = Crypto.sha256(
            "TWPOST\u0000".toByteArray(Charsets.UTF_8),
            blobId, postId, alice.memberPubkey, alice.devicePubkey,
            u64le(createdAt), lp("hello wall"),
        )
        val actual = Digests.photoPostDigest(blobId, postId, alice.memberPubkey, alice.devicePubkey, createdAt, "hello wall")
        assertArrayEquals(expected, actual)
        // Caption is length-prefixed: a different caption must change the digest.
        assertFalse(actual.contentEquals(Digests.photoPostDigest(blobId, postId, alice.memberPubkey, alice.devicePubkey, createdAt, "hello wal")))
    }

    @Test fun photoCommentDigestMatchesIndependentConstruction() {
        val alice = Identity.generate("Alice")
        val photo = Hex.decode(blobHex)
        val commentId = Hex.decode("22".repeat(16))
        val expected = Crypto.sha256(
            "TWPHOTO\u0000".toByteArray(Charsets.UTF_8),
            photo, commentId, alice.memberPubkey, alice.devicePubkey,
            u64le(createdAt), lp("nice photo!"),
        )
        val actual = Digests.photoCommentDigest(photo, commentId, alice.memberPubkey, alice.devicePubkey, createdAt, "nice photo!")
        assertArrayEquals(expected, actual)
    }

    @Test fun postIdDerivationMatchesIndependentConstruction() {
        val blobId = Hex.decode(blobHex)
        val expected = Crypto.sha256("TWPOSTID\u0000".toByteArray(Charsets.UTF_8), blobId).copyOfRange(0, 16)
        val actual = Digests.derivedPhotoPostId(blobId)
        assertEquals(16, actual.size)
        assertArrayEquals(expected, actual)
        assertEquals(Hex.encode(expected), Hex.encode(actual))
        // A different blob derives a different post id.
        assertFalse(actual.contentEquals(Digests.derivedPhotoPostId(Hex.decode("33".repeat(32)))))
    }

    // ---- Type 184 payload ----

    @Test fun photoPostPayloadHasExactlySevenFieldsWithCorrectNamesAndTypes() {
        val alice = Identity.generate("Alice")
        val bytes = Photos.encodePhotoPostPayload(blobHex.uppercase(), "hello wall", alice, createdAt)
        val json = String(bytes, Charsets.UTF_8)
        assertEquals(
            setOf("post_id", "blob_id", "caption", "poster_member_pubkey", "poster_device_pubkey", "created_at", "signature"),
            fieldNames(json),
        )
        val payload = Photos.decodePhotoPostPayload(bytes)
        assertEquals(32, payload.postId.length)
        assertEquals(blobHex, payload.blobId)
        assertEquals("hello wall", payload.caption)
        assertEquals(alice.memberHex(), payload.posterMemberPubkey)
        assertEquals(alice.deviceHex(), payload.posterDevicePubkey)
        assertEquals(createdAt, payload.createdAt)
        assertEquals(128, payload.signature.length)
        // created_at is a JSON number, not a string.
        assertTrue(json.contains("\"created_at\":$createdAt"))
        // post_id is the derived id and the TWPOST signature verifies.
        assertEquals(Hex.encode(Digests.derivedPhotoPostId(Hex.decode(blobHex))), payload.postId)
        assertTrue(Photos.verifyPhotoPostPayload(payload))
    }

    @Test fun photoPostEnvelopeRoundTripsThroughEnvelopeEncodeParse() {
        val alice = Identity.generate("Alice")
        val env = Photos.buildPhotoPostEnvelope(alice, blobHex, "hello wall", createdAt)
        assertEquals(ContentTypes.PHOTO_POST, env.header.contentType)
        assertEquals(184, ContentTypes.PHOTO_POST)
        assertEquals(createdAt, env.header.timestamp)
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(Photos.verifyPhotoPostEnvelope(env))
        val reparsed = Envelope.parse(env.serialize())
        assertEquals(184, reparsed.header.contentType)
        val payload = Photos.photoPostPayloadInEnvelope(reparsed)
        assertEquals(blobHex, payload.blobId)
        assertEquals("hello wall", payload.caption)
        assertTrue(Photos.verifyPhotoPostPayload(payload))
    }

    // ---- Type 176 payload ----

    @Test fun photoCommentPayloadHasExactlySevenFieldsWithCorrectNamesAndTypes() {
        val alice = Identity.generate("Alice")
        val commentId = Hex.decode("22".repeat(16))
        val bytes = Photos.encodePhotoCommentPayload(blobHex.uppercase(), "nice photo!", commentId, alice, createdAt)
        val json = String(bytes, Charsets.UTF_8)
        assertEquals(
            setOf("photo", "text", "comment_id", "actor_member_pubkey", "actor_device_pubkey", "created_at", "signature"),
            fieldNames(json),
        )
        val payload = Photos.decodePhotoCommentPayload(bytes)
        assertEquals(blobHex, payload.photo)
        assertEquals("nice photo!", payload.text)
        assertEquals("22".repeat(16), payload.commentId)
        assertEquals(32, payload.commentId.length)
        assertEquals(alice.memberHex(), payload.actorMemberPubkey)
        assertEquals(alice.deviceHex(), payload.actorDevicePubkey)
        assertEquals(createdAt, payload.createdAt)
        assertEquals(128, payload.signature.length)
        assertTrue(json.contains("\"created_at\":$createdAt"))
        assertTrue(Photos.verifyPhotoCommentPayload(payload))
    }

    @Test fun commentIdIsRandom16BytesSoTwoBuildsDiffer() {
        val alice = Identity.generate("Alice")
        val first = Photos.photoCommentPayloadInEnvelope(Photos.buildPhotoCommentEnvelope(alice, blobHex, "hi", createdAt))
        val second = Photos.photoCommentPayloadInEnvelope(Photos.buildPhotoCommentEnvelope(alice, blobHex, "hi", createdAt))
        assertEquals(16, Hex.decode(first.commentId).size)
        assertEquals(16, Hex.decode(second.commentId).size)
        assertNotEquals(first.commentId, second.commentId)
    }

    @Test fun photoCommentEnvelopeRoundTripsThroughEnvelopeEncodeParse() {
        val alice = Identity.generate("Alice")
        val env = Photos.buildPhotoCommentEnvelope(alice, blobHex, "nice photo!", createdAt)
        assertEquals(ContentTypes.PHOTO_COMMENT, env.header.contentType)
        assertEquals(176, ContentTypes.PHOTO_COMMENT)
        assertEquals(createdAt, env.header.timestamp)
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        assertTrue(env.header.recipientsPubkey.isEmpty())
        assertTrue(env.header.groupId.isEmpty())
        assertTrue(Photos.verifyPhotoCommentEnvelope(env))
        val reparsed = Envelope.parse(env.serialize())
        assertEquals(176, reparsed.header.contentType)
        val payload = Photos.photoCommentPayloadInEnvelope(reparsed)
        assertEquals(blobHex, payload.photo)
        assertEquals("nice photo!", payload.text)
        assertTrue(Photos.verifyPhotoCommentPayload(payload))
    }

    // ---- GET reply decoding ----

    @Test fun photoPostsReplyDecodesIncludingLegacyNullPostIdAndMissingAuxFields() {
        val postId = "ab".repeat(16)
        val json = """{"posts":[{"post_id":"$postId","blob_id":"$blobHex","caption":"hello","poster_member_pubkey":"$aliceHex","poster_device_pubkey":"$bobHex","created_at":1700000200,"blob_created_at":1700000100,"size":1234,"kind":"photo","filename":"cat.jpg","comment_count":3},{"post_id":null,"blob_id":"${"22".repeat(32)}","created_at":1700000100}],"count":2}"""
        val posts = Photos.parsePhotoPosts(json)
        assertEquals(2, posts.size)
        assertEquals(postId, posts[0].postId)
        assertEquals(blobHex, posts[0].blobId)
        assertEquals(blobHex, posts[0].id)
        assertEquals("hello", posts[0].caption)
        assertEquals(aliceHex, posts[0].posterMemberPubkey)
        assertEquals(bobHex, posts[0].posterDevicePubkey)
        assertEquals(1_700_000_200L, posts[0].createdAt)
        assertEquals(1_700_000_100L, posts[0].blobCreatedAt)
        assertEquals(1234L, posts[0].size)
        assertEquals("photo", posts[0].kind)
        assertEquals("cat.jpg", posts[0].filename)
        assertEquals(3, posts[0].commentCount)
        // Legacy row: null post_id, every aux field defaults.
        assertNull(posts[1].postId)
        assertEquals("", posts[1].caption)
        assertEquals("", posts[1].posterMemberPubkey)
        assertEquals("", posts[1].posterDevicePubkey)
        assertEquals(0L, posts[1].blobCreatedAt)
        assertEquals(0L, posts[1].size)
        assertEquals("photo", posts[1].kind)
        assertEquals("", posts[1].filename)
        assertEquals(0, posts[1].commentCount)
    }

    @Test fun photoPostsReplySkipsRowsMissingBlobIdOrCreatedAt() {
        val json = """{"posts":[{"caption":"no blob","created_at":5},{"blob_id":"$blobHex"},{"blob_id":"$blobHex","created_at":7}],"count":3}"""
        val posts = Photos.parsePhotoPosts(json)
        assertEquals(1, posts.size)
        assertEquals(7L, posts[0].createdAt)
    }

    @Test fun photoCommentsReplyDecodesMemberPubkeyNamingAndAuthorAlias() {
        val commentId = "cd".repeat(16)
        val json = """{"comments":[{"photo":"$blobHex","text":"first","comment_id":"$commentId","member_pubkey":"$aliceHex","device_pubkey":"$bobHex","created_at":1700000100},{"photo":"$blobHex","text":"second","comment_id":"${"ef".repeat(16)}","author_member_pubkey":"$bobHex","created_at":1700000200}],"count":2}"""
        val comments = Photos.parsePhotoComments(json)
        assertEquals(2, comments.size)
        assertEquals(commentId, comments[0].commentId)
        assertEquals(commentId, comments[0].id)
        assertEquals(aliceHex, comments[0].memberPubkey)
        assertEquals("first", comments[0].text)
        assertEquals(1_700_000_100L, comments[0].createdAt)
        // The author_member_pubkey alias decodes to the same member field.
        assertEquals(bobHex, comments[1].memberPubkey)
        assertEquals("second", comments[1].text)
    }

    // ---- Type 165 wall strip + announcement ----

    private fun announcement(
        blobHex: String, kind: String = "photo", deleted: Boolean = false,
        createdAt: Long = 100L, updatedAt: Long = 100L, senderHex: String = aliceHex,
    ): BlobAnnouncement = BlobAnnouncement(
        blobId = Hex.decode(blobHex), size = 42L, kind = kind, filename = "cat.jpg",
        senderMemberPubkey = Hex.decode(senderHex), senderDevicePubkey = Hex.decode(bobHex),
        createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
    )

    @Test fun wallStripFiltersDeletedAndNonPhotoAndKeepsNewestPerBlob() {
        val older = announcement(blobHex, createdAt = 100L, updatedAt = 100L)
        val newer = announcement(blobHex, createdAt = 90L, updatedAt = 200L)
        val deleted = announcement("22".repeat(32), deleted = true)
        val video = announcement("33".repeat(32), kind = "video")
        val wall = Photos.wallPhotos(listOf(older, deleted, video, newer))
        assertEquals(1, wall.size)
        assertEquals(blobHex, wall[0].blobId)
        assertEquals(blobHex, wall[0].id)
        // Newest version per blob wins: its created_at is the one kept.
        assertEquals(90L, wall[0].createdAt)
        assertEquals(aliceHex, wall[0].memberPubkey)
        assertEquals(42L, wall[0].size)
        assertNull(Photos.wallPhoto(deleted))
        assertNull(Photos.wallPhoto(video))
    }

    @Test fun wallStripSortsNewestFirst() {
        val wall = Photos.wallPhotos(
            listOf(
                announcement("22".repeat(32), createdAt = 100L, updatedAt = 100L),
                announcement(blobHex, createdAt = 300L, updatedAt = 300L),
                announcement("33".repeat(32), createdAt = 200L, updatedAt = 200L),
            )
        )
        assertEquals(listOf(blobHex, "33".repeat(32), "22".repeat(32)), wall.map { it.blobId })
    }

    @Test fun blobAnnouncementEnvelopeAnnouncesExactBytesWithOwnDeviceWrap() {
        val alice = Identity.generate("Alice")
        val data = "fake-jpeg-bytes".toByteArray(Charsets.UTF_8)
        val env = Photos.buildBlobAnnouncementEnvelope(alice, data, kind = "photo", filename = "cat.jpg", now = createdAt)
        assertEquals(ContentTypes.BLOB_ANNOUNCEMENT, env.header.contentType)
        assertEquals(165, ContentTypes.BLOB_ANNOUNCEMENT)
        assertEquals(createdAt, env.header.timestamp)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        val record = Photos.blobAnnouncementInEnvelope(Envelope.parse(env.serialize()))
        assertArrayEquals(Crypto.sha256(data), record.blobId)
        assertEquals(data.size.toLong(), record.size)
        assertEquals("photo", record.kind)
        assertEquals("cat.jpg", record.filename)
        assertArrayEquals(alice.memberPubkey, record.senderMemberPubkey)
        assertArrayEquals(alice.devicePubkey, record.senderDevicePubkey)
        assertFalse(record.deleted)
        assertFalse(record.library)
        assertEquals(1, record.keyWraps.size)
        val wrap = record.keyWraps[0]
        assertArrayEquals(alice.memberPubkey, wrap.recipientMemberPubkey)
        assertArrayEquals(alice.devicePubkey, wrap.recipientDevicePubkey)
        assertEquals(32, wrap.ephemeralPubkey.size)
        assertEquals(24, wrap.keyNonce.size)
        assertTrue(wrap.wrappedKey.isNotEmpty())
        // The fresh blob key unwraps with our device key, and both signatures verify.
        val blobKey = PayloadCrypto.unwrapKey(wrap.ephemeralPubkey, RecipientKeyWrap(wrap.recipientDevicePubkey, wrap.keyNonce, wrap.wrappedKey), alice.deviceSecret)
        assertEquals(32, blobKey.size)
        assertTrue(Watch.verifyBlobAnnouncement(record))
        assertTrue(
            Crypto.ed25519Verify(
                env.signature,
                Digests.envelopeDigest(env.header, env.payloadCiphertext),
                alice.devicePubkey,
            )
        )
        // And it becomes a wall entry.
        assertEquals(Hex.encode(Crypto.sha256(data)), Photos.wallPhoto(record)?.blobId)
    }

    // ---- Seen-marker semantics ----

    @Test fun unseenCountExcludesOwnPostsAndUsesMarkerOrdering() {
        val posts = listOf(
            NodePhotoPost(blobId = "cc".repeat(32), posterMemberPubkey = bobHex, createdAt = 300L),
            NodePhotoPost(blobId = blobHex, posterMemberPubkey = aliceHex, createdAt = 200L),
            NodePhotoPost(blobId = "22".repeat(32), posterMemberPubkey = bobHex, createdAt = 100L),
        )
        // No marker: every post by someone else is unseen; my own never counts.
        assertEquals(2, PhotoWallSeen.unseenCount(posts, aliceHex, null))
        // Marker at my own post: only the strictly newer other-member post counts.
        val marker = PhotoWallSeen.markerString(posts[1])
        assertEquals("200:${blobHex}", marker)
        assertEquals(1, PhotoWallSeen.unseenCount(posts, aliceHex.uppercase(), marker))
        // Same created_at: blob_id breaks the tie (strictly greater counts).
        val tied = listOf(NodePhotoPost(blobId = "dd".repeat(32), posterMemberPubkey = bobHex, createdAt = 200L))
        assertEquals(1, PhotoWallSeen.unseenCount(tied, aliceHex, marker))
        assertEquals(0, PhotoWallSeen.unseenCount(tied, aliceHex, PhotoWallSeen.markerString(tied[0])))
        assertEquals(200L to blobHex, PhotoWallSeen.parseMarker(marker))
        assertNull(PhotoWallSeen.parseMarker(null))
        assertNull(PhotoWallSeen.parseMarker("no-colon"))
    }
}
