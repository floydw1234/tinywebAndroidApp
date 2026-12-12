package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** Audit P1 #20-22: push register/unregister and calls/stats carry device_pubkey. */
class PushDeviceKeyTest {

    private data class Seen(val method: String, val path: String, val signed: String?, val body: String)

    private fun withStub(reply: String, block: (String, AtomicReference<Seen?>) -> Unit) {
        val seen = AtomicReference<Seen?>(null)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            seen.set(Seen(ex.requestMethod, ex.requestURI.path, ex.requestHeaders.getFirst("X-User-Pubkey"), body))
            val bytes = reply.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}", seen)
        } finally {
            server.stop(0)
        }
    }

    @Test fun pushRegisterRouteSendsDeviceEnvironmentAndTokenSigned() {
        val me = Identity.generate("Alice")
        withStub("""{"status":"registered"}""") { base, seen ->
            NodeClient(base).pushRegister(me, "fcm-token-123", "production")
            val s = seen.get()!!
            assertEquals("POST", s.method)
            assertEquals("/push/register", s.path)
            assertEquals(me.memberHex(), s.signed?.lowercase())
            assertEquals(
                """{"platform":"fcm","token":"fcm-token-123","environment":"production","device_pubkey":"${me.deviceHex()}"}""",
                s.body,
            )
        }
    }

    @Test fun pushUnregisterRouteSendsDeviceSignedWithoutToken() {
        val me = Identity.generate("Alice")
        withStub("""{"status":"unregistered"}""") { base, seen ->
            NodeClient(base).pushUnregister(me)
            val s = seen.get()!!
            assertEquals("POST", s.method)
            assertEquals("/push/unregister", s.path)
            assertEquals(me.memberHex(), s.signed?.lowercase())
            assertEquals("""{"platform":"fcm","device_pubkey":"${me.deviceHex()}"}""", s.body)
            assertFalse(s.body.contains("token"))
        }
    }

    @Test fun callStatsRouteSendsDeviceFromTrackerSummary() {
        val me = Identity.generate("Alice")
        val tracker = CallStatsTracker("aabbccddeeff00112233445566778899", "caller", 1000)
        tracker.addSample(CallQualitySample(20.0, 5.0, 80.0, "relay"))
        val summary = tracker.summary("ended", 1065, me.deviceHex())
        assertEquals(me.deviceHex(), summary.devicePubkey)
        withStub("""{"status":"recorded"}""") { base, seen ->
            NodeClient(base).postCallStats(me, summary)
            val s = seen.get()!!
            assertEquals("POST", s.method)
            assertEquals("/calls/stats", s.path)
            assertEquals(me.memberHex(), s.signed?.lowercase())
            assertTrue(s.body.contains(""""device_pubkey":"${me.deviceHex()}""""))
            assertTrue(s.body.contains(""""call_id":"aabbccddeeff00112233445566778899""""))
            assertTrue(s.body.contains(""""duration_seconds":65"""))
        }
    }

    @Test fun callStatsEmptyDeviceOmitsKeyForBoxFallback() {
        val summary = CallStatsTracker("ff".repeat(16), "callee", 10).summary("connection-lost", 10)
        assertEquals("", summary.devicePubkey)
        assertFalse(summary.toJson().contains("device_pubkey"))
    }
}
