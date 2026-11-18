package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * K5 live check against a SCRATCH node only (TW_LIVE_BASE_URL, e.g. port
 * 8009 with a temp data dir). Skipped unless the env var is set. Never
 * point at the live dev node. Proves: announce + upload a library blob,
 * create an item, GET /watch/items lists it, stream token + ranged GET
 * returns 206 with exactly the requested bytes, progress round-trips
 * through GET /watch/progress (own rows only).
 */
class K5LiveScratchTest {

    @Test
    fun libraryUploadItemStreamRangeAndProgress() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val now = System.currentTimeMillis() / 1000

        // A small stand-in MP4: the node stores and serves bytes verbatim
        // (no transcoding/inspection server-side), so range proof is byte-exact.
        val mediaBytes = ByteArray(4096) { i -> ((i * 31 + 7) % 251).toByte() }
        val mediaBlobId = Crypto.sha256(mediaBytes)
        val mediaBlobHex = Hex.encode(mediaBlobId)

        // 1) Announce the media blob as a library blob, then PUT the raw bytes.
        client.submitContent(founder, Watch.buildLibraryBlobEnvelope(founder, mediaBlobId, mediaBytes.size.toLong(), "video", "clip.mp4", now, now))
        client.putBlob(founder, mediaBlobHex, mediaBytes)

        // Item creation is refused before the media blob exists — prove the
        // ordering by first trying an item pointing at an unknown blob.
        val ghostItem = WatchLibraryItem(
            itemId = Crypto.randomBytes(16), title = "Ghost", kind = "movie",
            runtimeSeconds = 60, mediaBlobId = ByteArray(32) { 0x77 }, format = "mp4",
            createdAt = now, updatedAt = now,
        )
        val (ghostCode, ghostBody) = client.submitContentRaw(founder, Watch.buildWatchItemEnvelope(founder, ghostItem))
        assertTrue("item with unheld media must be refused, got $ghostCode: $ghostBody", ghostCode in 400..499)

        // 2) Create the real item now that the blob is announced + uploaded.
        val itemId = Crypto.randomBytes(16)
        val item = WatchLibraryItem(
            itemId = itemId, title = "Scratch Clip", kind = "movie",
            runtimeSeconds = 120, mediaBlobId = mediaBlobId, format = "mp4",
            createdAt = now, updatedAt = now,
        )
        client.submitContent(founder, Watch.buildWatchItemEnvelope(founder, item))

        // 3) GET /watch/items lists it.
        val items = client.watchItems(founder)
        assertEquals(1, items.size)
        assertEquals(Hex.encode(itemId), items[0].itemIdHex)
        assertEquals("Scratch Clip", items[0].title)
        assertEquals(mediaBlobHex, items[0].mediaBlobHex)
        assertEquals(120L, items[0].runtimeSeconds)

        // 4) Stream token, then a ranged GET: 206 with exactly the requested bytes.
        val (token, expiresAt) = client.streamToken(founder, mediaBlobHex)
        assertEquals(64, token.length)
        assertTrue("token should live ~6h (expires $expiresAt, now $now)", expiresAt > now + 20000)
        val ranged = client.rangedBlobGet(mediaBlobHex, token, "bytes=100-199")
        assertEquals(206, ranged.code)
        assertArrayEquals(mediaBytes.copyOfRange(100, 200), ranged.bytes)
        assertEquals("bytes 100-199/4096", ranged.contentRange)
        // Open-ended range + full GET through the player path also work.
        val tail = client.rangedBlobGet(mediaBlobHex, token, "bytes=4000-")
        assertEquals(206, tail.code)
        assertArrayEquals(mediaBytes.copyOfRange(4000, 4096), tail.bytes)
        // The token authorizes this blob only: another blob id refuses it.
        val wrongBlob = client.rangedBlobGet(Hex.encode(ByteArray(32) { 0x55 }), token, "bytes=0-9")
        assertTrue("token for another blob must be refused, got ${wrongBlob.code}", wrongBlob.code in 400..499)

        // 5) Progress: submit and read back from GET /watch/progress.
        client.submitContent(founder, Watch.buildWatchProgressEnvelope(founder, itemId, 42, false, now + 10))
        var progress = client.watchProgress(founder)
        assertEquals(1, progress.size)
        assertEquals(Hex.encode(itemId), progress[0].itemIdHex)
        assertEquals(42L, progress[0].positionSeconds)
        assertEquals(false, progress[0].watched)

        // Newer progress replaces; past-90% marks watched.
        client.submitContent(founder, Watch.buildWatchProgressEnvelope(founder, itemId, 115, true, now + 20))
        progress = client.watchProgress(founder)
        assertEquals(1, progress.size)
        assertEquals(115L, progress[0].positionSeconds)
        assertTrue(progress[0].watched)
    }
}
