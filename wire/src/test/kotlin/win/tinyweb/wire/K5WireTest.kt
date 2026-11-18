package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class K5WireTest {

    // ---- Independent hand constructions (raw MessageDigest + ByteBuffer, no Digests helpers) ----

    private fun lp(md: MessageDigest, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array())
        md.update(b)
    }

    private fun lpBytes(md: MessageDigest, b: ByteArray) {
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array())
        md.update(b)
    }

    private fun u32(md: MessageDigest, v: Int) =
        md.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())

    private fun u64(md: MessageDigest, v: Long) =
        md.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())

    private fun independentTwwatch(item: WatchLibraryItem): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWWATCH\u0000".toByteArray(Charsets.UTF_8))
        md.update(item.itemId)
        lp(md, item.title); lp(md, item.kind); lp(md, item.showTitle)
        u32(md, item.season); u32(md, item.episode); u64(md, item.runtimeSeconds)
        md.update(item.mediaBlobId); md.update(item.posterBlobId)
        lp(md, item.format)
        md.update(item.addedByMemberPubkey); md.update(item.addedByDevicePubkey)
        u64(md, item.createdAt); u64(md, item.updatedAt)
        md.update(byteArrayOf(if (item.deleted) 1 else 0))
        md.update(item.actorMemberPubkey); md.update(item.actorDevicePubkey)
        return md.digest()
    }

    private fun independentTwprog(p: WatchProgress): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWPROG\u0000".toByteArray(Charsets.UTF_8))
        md.update(p.itemId); u64(md, p.positionSeconds)
        md.update(byteArrayOf(if (p.watched) 1 else 0)); u64(md, p.updatedAt)
        md.update(p.actorMemberPubkey); md.update(p.actorDevicePubkey)
        return md.digest()
    }

    private fun independentTwblob(a: BlobAnnouncement): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("TWBLOB\u0000".toByteArray(Charsets.UTF_8))
        md.update(a.blobId); u64(md, a.size)
        lp(md, a.kind); lp(md, a.filename)
        md.update(a.senderMemberPubkey); md.update(a.senderDevicePubkey)
        u64(md, a.createdAt); u64(md, a.updatedAt)
        md.update(byteArrayOf(if (a.deleted) 1 else 0))
        lpBytes(md, a.groupId); lpBytes(md, a.sessionId)
        u32(md, a.keyWraps.size)
        for (w in a.keyWraps) {
            md.update(w.recipientMemberPubkey); md.update(w.recipientDevicePubkey)
            md.update(w.ephemeralPubkey); md.update(w.keyNonce); lpBytes(md, w.wrappedKey)
        }
        md.update(a.actorMemberPubkey); md.update(a.actorDevicePubkey)
        md.update(byteArrayOf(if (a.library) 1 else 0))
        return md.digest()
    }

    private fun sampleItem(): WatchLibraryItem = WatchLibraryItem(
        itemId = ByteArray(16) { 7 },
        title = "Test Movie", kind = "movie", showTitle = "",
        season = 0, episode = 0, runtimeSeconds = 3600,
        mediaBlobId = ByteArray(32) { 0x11 }, posterBlobId = ByteArray(32) { 0x22 },
        format = "mp4",
        addedByMemberPubkey = ByteArray(32) { 0x0A }, addedByDevicePubkey = ByteArray(32) { 0x0B },
        createdAt = 1700000000L, updatedAt = 1700000100L, deleted = false,
        actorMemberPubkey = ByteArray(32) { 0x0A }, actorDevicePubkey = ByteArray(32) { 0x0B },
    )

    @Test fun twwatchDigestKnownAnswer() {
        val item = sampleItem()
        assertArrayEquals(independentTwwatch(item), Digests.watchItemDigest(item))
        // Episode fields, empty poster, and the tombstone byte are all hashed.
        val ep = item.copy(
            kind = "episode", showTitle = "Space Show", season = 2, episode = 5,
            posterBlobId = ByteArray(0), deleted = true,
        )
        assertArrayEquals(independentTwwatch(ep), Digests.watchItemDigest(ep))
        assertFalse(Digests.watchItemDigest(item).contentEquals(Digests.watchItemDigest(item.copy(title = "Other"))))
        assertFalse(Digests.watchItemDigest(item).contentEquals(Digests.watchItemDigest(item.copy(updatedAt = 1700000101L))))
        assertFalse(Digests.watchItemDigest(item).contentEquals(Digests.watchItemDigest(item.copy(deleted = true))))
        assertFalse(Digests.watchItemDigest(item).contentEquals(Digests.watchItemDigest(item.copy(mediaBlobId = ByteArray(32) { 0x33 }))))
    }

    @Test fun twprogDigestKnownAnswer() {
        val member = ByteArray(32) { 0x0A }; val device = ByteArray(32) { 0x0B }
        val p = WatchProgress(ByteArray(16) { 7 }, 42, true, 1700000200L, member, device)
        assertArrayEquals(independentTwprog(p), Digests.watchProgressDigest(p))
        val zero = WatchProgress(ByteArray(16) { 7 }, 0, false, 1700000200L, member, device)
        assertArrayEquals(independentTwprog(zero), Digests.watchProgressDigest(zero))
        assertFalse(Digests.watchProgressDigest(p).contentEquals(Digests.watchProgressDigest(p.copy(watched = false))))
        assertFalse(Digests.watchProgressDigest(p).contentEquals(Digests.watchProgressDigest(p.copy(positionSeconds = 43))))
    }

    @Test fun twblobDigestKnownAnswerLibraryAndWrapped() {
        val alice = Identity.generate("Alice")
        // Library announcement: no wraps, library byte set.
        val lib = BlobAnnouncement(
            blobId = ByteArray(32) { 0x11 }, size = 12345, kind = "video", filename = "m.mp4",
            senderMemberPubkey = alice.memberPubkey, senderDevicePubkey = alice.devicePubkey,
            createdAt = 1700000000L, updatedAt = 1700000000L,
            actorMemberPubkey = alice.memberPubkey, actorDevicePubkey = alice.devicePubkey, library = true,
        )
        assertArrayEquals(independentTwblob(lib), Digests.blobDigest(lib))
        assertFalse(Digests.blobDigest(lib).contentEquals(Digests.blobDigest(lib.copy(library = false))))
        // Wrapped (chat-style) announcement hashes the wraps too.
        val wrap = BlobKeyWrap(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(24) { 4 }, ByteArray(48) { 5 })
        val wrapped = lib.copy(library = false, keyWraps = listOf(wrap), groupId = ByteArray(16) { 9 })
        assertArrayEquals(independentTwblob(wrapped), Digests.blobDigest(wrapped))
        assertFalse(Digests.blobDigest(wrapped).contentEquals(Digests.blobDigest(wrapped.copy(keyWraps = emptyList()))))
    }

    @Test fun watchItemEnvelopeRoundTripAndSignatureContract() {
        val alice = Identity.generate("Alice")
        assertEquals(166, ContentTypes.WATCH_LIBRARY_ITEM)
        val env = Watch.buildWatchItemEnvelope(alice, sampleItem().copy(
            addedByMemberPubkey = ByteArray(0), addedByDevicePubkey = ByteArray(0),
            actorMemberPubkey = ByteArray(0), actorDevicePubkey = ByteArray(0),
        ))
        assertEquals(ContentTypes.WATCH_LIBRARY_ITEM, env.header.contentType)
        assertEquals(1700000100L, env.header.timestamp)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertArrayEquals(alice.devicePubkey, env.ephemeralPubkey)
        assertTrue(env.keywraps.isEmpty())
        assertArrayEquals(alice.devicePubkey, env.header.senderPubkey)

        val rec = WatchLibraryItem.parse(env.payloadCiphertext)
        assertEquals("Test Movie", rec.title); assertEquals(3600L, rec.runtimeSeconds)
        assertArrayEquals(alice.memberPubkey, rec.addedByMemberPubkey)
        assertArrayEquals(alice.devicePubkey, rec.addedByDevicePubkey)
        assertTrue(Watch.verifyWatchItem(rec))
        assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
        val reparsed = Envelope.parse(env.serialize())
        assertArrayEquals(rec.serialize(), WatchLibraryItem.parse(reparsed.payloadCiphertext).serialize())
        // Tamper breaks the record signature.
        assertFalse(Watch.verifyWatchItem(rec.copy(title = "Forged")))
        assertFalse(Watch.verifyWatchItem(rec.copy(updatedAt = 1700000101L)))
        assertFalse(Watch.verifyWatchItem(rec.copy(signature = ByteArray(64) { 1 })))
    }

    @Test fun watchProgressEnvelopeRoundTripAndSignatureContract() {
        val alice = Identity.generate("Alice")
        assertEquals(167, ContentTypes.WATCH_PROGRESS)
        val env = Watch.buildWatchProgressEnvelope(alice, ByteArray(16) { 7 }, 42, true, 1700000200L)
        assertEquals(ContentTypes.WATCH_PROGRESS, env.header.contentType)
        assertEquals(1700000200L, env.header.timestamp)
        assertArrayEquals(ByteArray(24), env.payloadNonce)
        assertTrue(env.keywraps.isEmpty())
        val rec = WatchProgress.parse(env.payloadCiphertext)
        assertEquals(42L, rec.positionSeconds); assertTrue(rec.watched)
        assertArrayEquals(alice.memberPubkey, rec.actorMemberPubkey)
        assertTrue(Watch.verifyWatchProgress(rec))
        assertTrue(Crypto.ed25519Verify(env.signature, Digests.envelopeDigest(env.header, env.payloadCiphertext), alice.devicePubkey))
        assertFalse(Watch.verifyWatchProgress(rec.copy(positionSeconds = 43)))
        assertFalse(Watch.verifyWatchProgress(rec.copy(watched = false)))
    }

    @Test fun libraryBlobEnvelopeContract() {
        val alice = Identity.generate("Alice")
        assertEquals(165, ContentTypes.BLOB_ANNOUNCEMENT)
        val blobId = Crypto.sha256("fake mp4 bytes".toByteArray(Charsets.UTF_8))
        val env = Watch.buildLibraryBlobEnvelope(alice, blobId, 14, "video", "m.mp4", 1700000000L, 1700000000L)
        assertEquals(ContentTypes.BLOB_ANNOUNCEMENT, env.header.contentType)
        assertTrue(env.keywraps.isEmpty())
        val rec = BlobAnnouncement.parse(env.payloadCiphertext)
        assertTrue(rec.library)
        assertTrue(rec.keyWraps.isEmpty())
        assertTrue(rec.groupId.isEmpty() && rec.sessionId.isEmpty())
        assertArrayEquals(blobId, rec.blobId)
        assertArrayEquals(alice.memberPubkey, rec.senderMemberPubkey)
        assertTrue(Watch.verifyBlobAnnouncement(rec))
        assertFalse(Watch.verifyBlobAnnouncement(rec.copy(library = false)))
        assertFalse(Watch.verifyBlobAnnouncement(rec.copy(size = 15)))
    }

    @Test fun blobAnnouncementRoundTripWithWraps() {
        val wrap = BlobKeyWrap(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(24) { 4 }, ByteArray(48) { 5 })
        val a = BlobAnnouncement(
            blobId = ByteArray(32) { 9 }, size = 999, kind = "photo", filename = "p.jpg",
            senderMemberPubkey = ByteArray(32) { 6 }, senderDevicePubkey = ByteArray(32) { 7 },
            createdAt = 11, updatedAt = 12, groupId = ByteArray(16) { 8 }, keyWraps = listOf(wrap),
            signature = ByteArray(64) { 3 }, actorMemberPubkey = ByteArray(32) { 6 }, actorDevicePubkey = ByteArray(32) { 7 },
        )
        val back = BlobAnnouncement.parse(a.serialize())
        assertArrayEquals(a.serialize(), back.serialize())
        assertEquals(1, back.keyWraps.size)
        assertArrayEquals(ByteArray(48) { 5 }, back.keyWraps[0].wrappedKey)
    }

    // ---- Resume / watched math ----

    @Test fun watchedNinetyPercentRule() {
        // Runtime known: 90% of 3600 = 3240.
        assertFalse(WatchMath.isWatched(3239, 3600, 0))
        assertTrue(WatchMath.isWatched(3240, 3600, 0))
        assertTrue(WatchMath.isWatched(3600, 3600, 0))
        assertFalse(WatchMath.isWatched(0, 3600, 0))
        // Runtime 0: the player duration rules (90% of 1000 = 900).
        assertFalse(WatchMath.isWatched(899, 0, 1000))
        assertTrue(WatchMath.isWatched(900, 0, 1000))
        // Nothing known: never watched.
        assertFalse(WatchMath.isWatched(500, 0, 0))
        // Fraction follows the same effective runtime.
        assertEquals(0.5f, WatchMath.progressFraction(1800, 3600, 0), 0.0001f)
        assertEquals(0.5f, WatchMath.progressFraction(500, 0, 1000), 0.0001f)
        assertEquals(0f, WatchMath.progressFraction(10, 0, 0), 0.0f)
        assertEquals(1f, WatchMath.progressFraction(7200, 3600, 0), 0.0f)
    }

    @Test fun resumeGuardSnapshotBeforeSave() {
        val g = ResumeGuard(600)
        assertFalse(g.seekApplied)
        // The early save at ~0 (player not yet seeked) must never go out.
        assertFalse(g.allowSave(0))
        assertFalse(g.allowSave(3))
        // A position at/past the snapshot is real even before the flag flips.
        assertTrue(g.allowSave(600))
        assertTrue(g.allowSave(615))
        g.onSeekApplied()
        assertTrue(g.allowSave(0))
        assertTrue(g.allowSave(601))
        // No saved position: saves are free from the start.
        val fresh = ResumeGuard(0)
        assertTrue(fresh.seekApplied)
        assertTrue(fresh.allowSave(0))
    }

    @Test fun continueWatchingFilterAndOrder() {
        fun item(id: String, runtime: Long = 3600) = WatchItem(id, "T$id", "movie", "", 0, 0, runtime, "aa", "", "mp4", "bb", 1, 1)
        val items = listOf(item("01"), item("02"), item("03"), item("04"), item("05"))
        val progress = mapOf(
            "01" to WatchProgressRow("01", "me", 100, false, 500),   // started: in
            "02" to WatchProgressRow("02", "me", 3500, false, 900),  // past 90%: out (finished in effect)
            "03" to WatchProgressRow("03", "me", 200, true, 800),    // watched flag: out
            "04" to WatchProgressRow("04", "me", 0, false, 950),     // never started: out
            // "05": no row: out
            "02b" to WatchProgressRow("02", "me", 10, false, 1),
        )
        val extra = WatchItem("06", "T06", "movie", "", 0, 0, 3600, "aa", "", "mp4", "bb", 1, 1)
        val withExtra = items + extra
        val progress2 = progress + ("06" to WatchProgressRow("06", "me", 50, false, 700))
        val cw = WatchMath.continueWatching(withExtra, progress2)
        // Most recent first: 06 (700) before 01 (500).
        assertEquals(listOf("06", "01"), cw.map { it.itemIdHex })
    }

    @Test fun shelfGroupingMoviesAndShows() {
        fun ep(show: String, s: Int, e: Int, title: String) =
            WatchItem("$show-$s-$e", title, "episode", show, s, e, 1800, "aa", "", "mp4", "bb", 1, 1)
        val items = listOf(
            WatchItem("m1", "Film One", "movie", "", 0, 0, 3600, "aa", "", "mp4", "bb", 1, 1),
            ep("Zoo Tales", 1, 2, "B"), ep("Zoo Tales", 1, 1, "A"), ep("Zoo Tales", 2, 1, "C"),
            ep("Alpha Show", 1, 1, "Pilot"),
            WatchItem("m2", "Film Two", "movie", "", 0, 0, 3600, "aa", "", "mp4", "bb", 2, 2),
        )
        assertEquals(listOf("Film One", "Film Two"), WatchMath.movies(items).map { it.title })
        val shows = WatchMath.shows(items)
        assertEquals(listOf("Alpha Show", "Zoo Tales"), shows.keys.toList())
        assertEquals(listOf("A", "B", "C"), shows["Zoo Tales"]!!.map { it.title })
    }

    @Test fun formatDecisionTargetNotGate() {
        // Already MP4 H.264+AAC: as-is.
        val (d1, _) = WatchFormats.decide(MediaProbe("video/mp4", "video/avc", "audio/mp4a-latm", true))
        assertEquals(FormatDecision.AS_IS, d1)
        // Silent MP4 (no audio track) is still as-is.
        val (d2, _) = WatchFormats.decide(MediaProbe("video/mp4", "video/avc", null, true))
        assertEquals(FormatDecision.AS_IS, d2)
        // Anything else playable converts on device — it is not refused.
        val (d3, why3) = WatchFormats.decide(MediaProbe("video/x-matroska", "video/hevc", "audio/ac3", true))
        assertEquals(FormatDecision.CONVERT, d3)
        assertTrue(why3.contains("convert"))
        val (d4, _) = WatchFormats.decide(MediaProbe("video/mp4", "video/hevc", "audio/mp4a-latm", true))
        assertEquals(FormatDecision.CONVERT, d4)
        // No video at all: refused, in plain words.
        val (d5, why5) = WatchFormats.decide(MediaProbe("audio/mpeg", null, "audio/mpeg", false))
        assertEquals(FormatDecision.REFUSE, d5)
        assertTrue(why5.contains("no video"))
    }

    @Test fun watchJsonParsing() {
        val itemsJson = """{"items":[{"item_id":"aabb","title":"Test Movie","kind":"movie","show_title":"","season":0,"episode":0,"runtime_seconds":3600,"media_blob_id":"ccdd","poster_blob_id":"","format":"mp4","added_by_member_pubkey":"eeff","added_by_device_pubkey":"0011","created_at":1700000000,"updated_at":1700000100}],"count":1}"""
        val objs = NodeClient.extractJsonObjects(itemsJson, "items")
        assertEquals(1, objs.size)
        assertEquals("Test Movie", NodeClient.extractJsonString(objs[0], "title"))
        assertEquals(3600L, NodeClient.extractJsonLong(objs[0], "runtime_seconds"))
        assertEquals("", NodeClient.extractJsonString(objs[0], "poster_blob_id"))

        val progJson = """{"progress":[{"item_id":"aabb","member_pubkey":"eeff","position_seconds":42,"watched":true,"updated_at":1700000200}],"count":1}"""
        val pobjs = NodeClient.extractJsonObjects(progJson, "progress")
        assertEquals(1, pobjs.size)
        assertEquals(42L, NodeClient.extractJsonLong(pobjs[0], "position_seconds"))
        assertEquals(true, NodeClient.extractJsonBool(pobjs[0], "watched"))

        val tokenJson = """{"stream_token":"0123abcd","expires_at":1700021600}"""
        assertEquals("0123abcd", NodeClient.extractJsonString(tokenJson, "stream_token"))
        assertEquals(1700021600L, NodeClient.extractJsonLong(tokenJson, "expires_at"))
    }
}
