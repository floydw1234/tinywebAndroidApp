package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/**
 * Watch submit wiring (audit rows 14/15/23): progress (167) and item
 * (166) go through POST /content/submit; delete is
 * DELETE /watch/items/:id carrying the signed tombstone envelope.
 * Contracts copied from the box (api.rs handle_watch_item_delete and
 * the /content/submit per-type checks, watch.rs verify_*).
 */
class WatchSubmitWireTest {

    private fun listedItem(addedByMember: ByteArray, addedByDevice: ByteArray): WatchItem = WatchItem(
        itemIdHex = Hex.encode(ByteArray(16) { 7 }),
        title = "Test Movie", kind = "movie", showTitle = "", season = 0, episode = 0,
        runtimeSeconds = 3600,
        mediaBlobHex = Hex.encode(ByteArray(32) { 0x11 }),
        posterBlobHex = Hex.encode(ByteArray(32) { 0x22 }),
        format = "mp4",
        addedByMemberHex = Hex.encode(addedByMember),
        createdAt = 1_700_000_000L, updatedAt = 1_700_000_100L,
        addedByDeviceHex = Hex.encode(addedByDevice),
    )

    @Test fun tombstonePreservesItemFieldsAndVerifies() {
        val alice = Identity.generate("Alice")
        val env = Watch.buildWatchItemTombstone(alice, listedItem(alice.memberPubkey, alice.devicePubkey), 1_700_000_200L)
        assertEquals(ContentTypes.WATCH_LIBRARY_ITEM, env.header.contentType)
        assertEquals(1_700_000_200L, env.header.timestamp)
        val rec = WatchLibraryItem.parse(env.payloadCiphertext)
        assertTrue(rec.deleted)
        assertArrayEquals(ByteArray(16) { 7 }, rec.itemId)
        assertEquals("Test Movie", rec.title)
        assertEquals("movie", rec.kind)
        assertArrayEquals(ByteArray(32) { 0x11 }, rec.mediaBlobId)
        assertArrayEquals(ByteArray(32) { 0x22 }, rec.posterBlobId)
        assertEquals(1_700_000_000L, rec.createdAt)
        assertEquals(1_700_000_200L, rec.updatedAt)
        assertArrayEquals(alice.memberPubkey, rec.addedByMemberPubkey)
        assertArrayEquals(alice.devicePubkey, rec.addedByDevicePubkey)
        assertArrayEquals(alice.memberPubkey, rec.actorMemberPubkey)
        assertTrue(Watch.verifyWatchItem(rec))
        // A forged tombstone (different adder) does not verify as Alice's.
        assertFalse(Watch.verifyWatchItem(rec.copy(title = "Forged")))
    }

    @Test fun progressSaveIsDueEvery15SecondsAndAtOnceFirstTime() {
        assertEquals(15L, Watch.PROGRESS_SAVE_INTERVAL_SECONDS)
        assertTrue(WatchMath.isProgressSaveDue(0L, 100L))
        assertFalse(WatchMath.isProgressSaveDue(100L, 114L))
        assertTrue(WatchMath.isProgressSaveDue(100L, 115L))
        assertTrue(WatchMath.isProgressSaveDue(100L, 200L))
    }

    private data class Captured(val method: String, val path: String, val body: ByteArray)

    private fun captureServer(status: Int, reply: String, captured: AtomicReference<Captured>): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            captured.set(Captured(exchange.requestMethod, exchange.requestURI.path, exchange.requestBody.readBytes()))
            val bytes = reply.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        return server
    }

    @Test fun progressSubmitPostsType167EnvelopeToContentSubmit() {
        val alice = Identity.generate("Alice")
        val env = Watch.buildWatchProgressEnvelope(alice, ByteArray(16) { 7 }, 42, false, 1_700_000_200L)
        val captured = AtomicReference<Captured>()
        val server = captureServer(202, """{"status":"accepted"}""", captured)
        try {
            NodeClient("http://127.0.0.1:${server.address.port}").submitWatchProgress(alice, env)
            assertEquals("POST", captured.get().method)
            assertEquals("/content/submit", captured.get().path)
            assertArrayEquals(env.serialize(), captured.get().body)
            assertEquals(167, Envelope.parse(captured.get().body).header.contentType)
        } finally { server.stop(0) }
    }

    @Test fun itemSubmitPostsType166EnvelopeToContentSubmit() {
        val alice = Identity.generate("Alice")
        val item = WatchLibraryItem(
            itemId = ByteArray(16) { 7 }, title = "Test Movie", kind = "movie",
            runtimeSeconds = 3600, mediaBlobId = ByteArray(32) { 0x11 }, format = "mp4",
            createdAt = 1_700_000_000L, updatedAt = 1_700_000_000L,
        )
        val env = Watch.buildWatchItemEnvelope(alice, item)
        val captured = AtomicReference<Captured>()
        val server = captureServer(202, """{"status":"accepted"}""", captured)
        try {
            NodeClient("http://127.0.0.1:${server.address.port}").submitWatchItem(alice, env)
            assertEquals("POST", captured.get().method)
            assertEquals("/content/submit", captured.get().path)
            assertArrayEquals(env.serialize(), captured.get().body)
            assertEquals(166, Envelope.parse(captured.get().body).header.contentType)
        } finally { server.stop(0) }
    }

    @Test fun deleteWatchItemSendsDeleteWithTombstoneBodyToExactPath() {
        val alice = Identity.generate("Alice")
        val itemIdHex = Hex.encode(ByteArray(16) { 7 })
        val env = Watch.buildWatchItemTombstone(alice, listedItem(alice.memberPubkey, alice.devicePubkey), 1_700_000_200L)
        val captured = AtomicReference<Captured>()
        val server = captureServer(200, """{"deleted":true,"item_id":"$itemIdHex"}""", captured)
        try {
            val reply = NodeClient("http://127.0.0.1:${server.address.port}").deleteWatchItem(alice, itemIdHex, env)
            assertTrue(reply.contains("\"deleted\":true"))
            assertEquals("DELETE", captured.get().method)
            assertEquals("/watch/items/$itemIdHex", captured.get().path)
            assertArrayEquals(env.serialize(), captured.get().body)
        } finally { server.stop(0) }
    }

    @Test fun deleteWatchItemSurfacesParentOnlyRefusal() {
        val alice = Identity.generate("Alice")
        val itemIdHex = Hex.encode(ByteArray(16) { 7 })
        val env = Watch.buildWatchItemTombstone(alice, listedItem(alice.memberPubkey, alice.devicePubkey), 1_700_000_200L)
        val captured = AtomicReference<Captured>()
        val server = captureServer(403, """{"error":"Only a parent may delete a watch item"}""", captured)
        try {
            NodeClient("http://127.0.0.1:${server.address.port}").deleteWatchItem(alice, itemIdHex, env)
            fail("a 403 from the box must surface, never be swallowed")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
            assertTrue(e.responseBody.contains("Only a parent"))
        } finally { server.stop(0) }
    }
}
