package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** K9: x-api-key header is sent only when a key is configured, and only to a box that takes it ([NodeClient.takesApiKey]). */
class K9WireTest {

    private fun withServer(block: (String, AtomicReference<String?>) -> Unit) {
        val seen = AtomicReference<String?>(null)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            seen.set(ex.requestHeaders.getFirst("x-api-key"))
            val body = """{"fresh":true,"member_count":0}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}", seen)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sendsApiKeyWhenConfigured() = withServer { base, seen ->
        val (fresh, count) = NodeClient(base, "test-key-123").setupStatus()
        assertTrue(fresh); assertEquals(0, count)
        assertEquals("test-key-123", seen.get())
    }

    @Test
    fun sendsNoHeaderWhenKeyEmpty() = withServer { base, seen ->
        NodeClient(base).setupStatus()
        assertNull(seen.get())
    }

    @Test
    fun sendsNoHeaderWhenKeyBlank() = withServer { base, seen ->
        NodeClient(base, "  ").setupStatus()
        assertNull(seen.get())
    }

    @Test
    fun rangedGetAlsoSendsApiKey() = withServer { base, seen ->
        // The stub replies 200 JSON; only the captured header matters here.
        NodeClient(base, "test-key-123").rangedBlobGet("aabb", "tok", "bytes=0-3")
        assertEquals("test-key-123", seen.get())
    }
}
