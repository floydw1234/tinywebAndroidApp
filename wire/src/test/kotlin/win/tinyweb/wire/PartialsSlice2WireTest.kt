package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** Audit rows 25-33 (slice 2): direct events route, 30-day window, protobuf label, 176/179 recent merges, health/login. */
class PartialsSlice2WireTest {

    private data class Seen(val method: String, val path: String, val query: String?, val contentType: String?, val body: ByteArray)

    private fun capture(reply: (String) -> ByteArray, block: (NodeClient) -> Unit): Seen {
        val seen = AtomicReference<Seen>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes()
            seen.set(Seen(exchange.requestMethod, exchange.requestURI.path, exchange.requestURI.rawQuery, exchange.requestHeaders.getFirst("Content-Type"), body))
            val out = reply(exchange.requestURI.path)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, out.size.toLong())
            exchange.responseBody.use { it.write(out) }
        }
        server.start()
        try {
            block(NodeClient("http://127.0.0.1:${server.address.port}"))
        } finally {
            server.stop(0)
        }
        return seen.get()
    }

    @Test fun submitEventUsesDirectEventsRouteWithProtobufLabel() {
        val alice = Identity.generate("Alice")
        val env = Records.buildEventEnvelope(alice, Records.newEvent(alice, "Party", 100L, 200L, 50L))
        val seen = capture({ """{"status":"accepted"}""".toByteArray() }) { it.submitEvent(alice, env) }
        assertEquals("POST", seen.method)
        assertEquals("/events", seen.path)
        assertEquals("application/x-protobuf", seen.contentType)
        assertArrayEquals(env.serialize(), seen.body)
        assertEquals(162, env.header.contentType)
    }

    @Test fun submitContentUsesProtobufLabel() {
        val alice = Identity.generate("Alice")
        val env = Announcements.buildEnvelope(alice, "Dinner", 100L)
        val seen = capture({ """{"status":"accepted"}""".toByteArray() }) { it.submitContent(alice, env) }
        assertEquals("POST", seen.method)
        assertEquals("/content/submit", seen.path)
        assertEquals("application/x-protobuf", seen.contentType)
        assertArrayEquals(env.serialize(), seen.body)
        val raw = capture({ """{"status":"accepted"}""".toByteArray() }) { it.submitContentRaw(alice, env) }
        assertEquals("application/x-protobuf", raw.contentType)
    }

    @Test fun eventsUsesExplicitWindowAndFiltersDeleted() {
        val alice = Identity.generate("Alice")
        val reply = """{"events":[{"event_id":"e1","title":"Live","start_unix":110,"end_unix":120,"created_by":"${alice.memberHex()}","deleted":false},{"event_id":"e2","title":"Gone","start_unix":110,"end_unix":120,"created_by":"${alice.memberHex()}","deleted":true}],"count":2}"""
        val seen = capture({ reply.toByteArray() }) { client ->
            val rows = client.events(alice, from = 100L, to = 100L + NodeClient.EVENTS_WINDOW_SECONDS, includeDeleted = true)
            assertEquals(listOf("Live"), rows.map { it.title })
        }
        assertEquals("GET", seen.method)
        assertEquals("/events", seen.path)
        assertEquals("from=100&to=2592100&include_deleted=1", seen.query)
        assertEquals(30L * 86_400L, NodeClient.EVENTS_WINDOW_SECONDS)
    }

    @Test fun healthIsUnsignedAndLoginIsSignedJsonEmptyObject() {
        val alice = Identity.generate("Alice")
        val health = capture({ """{"status":"healthy"}""".toByteArray() }) { assertEquals("""{"status":"healthy"}""", it.health()) }
        assertEquals("GET", health.method)
        assertEquals("/health", health.path)
        val login = capture({ """{"status":"success"}""".toByteArray() }) { it.login(alice) }
        assertEquals("POST", login.method)
        assertEquals("/auth/login", login.path)
        assertEquals("application/json", login.contentType)
        assertEquals("{}", String(login.body, Charsets.UTF_8))
    }

    @Test fun memberHexForDeviceMapsOnlyActiveDevices() {
        val bob = Identity.generate("Bob")
        val carol = Identity.generate("Carol")
        val members = listOf(
            HouseholdMemberDevices(memberHex = bob.memberHex(), devices = listOf(NodeDevice(bob.deviceHex(), "", "active"))),
            HouseholdMemberDevices(memberHex = carol.memberHex(), devices = listOf(NodeDevice(carol.deviceHex(), "", "revoked"))),
        )
        assertEquals(bob.memberHex(), FamilyAdmin.memberHexForDevice(bob.deviceHex().uppercase(), members))
        assertNull(FamilyAdmin.memberHexForDevice(carol.deviceHex(), members))
        assertNull(FamilyAdmin.memberHexForDevice("ff".repeat(32), members))
        assertNull(FamilyAdmin.memberHexForDevice("", members))
    }

    @Test fun announcementMemberResolvedFromRoster() {
        val bob = Identity.generate("Bob")
        val members = listOf(HouseholdMemberDevices(memberHex = bob.memberHex(), devices = listOf(NodeDevice(bob.deviceHex(), "", "active"))))
        val node = NodeAnnouncement("hi", memberPubkey = "", devicePubkey = bob.deviceHex(), createdAt = 7L)
        assertEquals(bob.memberHex(), Announcements.withResolvedMember(node, members).memberPubkey)
        val kept = node.copy(memberPubkey = "aa".repeat(32))
        assertEquals("aa".repeat(32), Announcements.withResolvedMember(kept, members).memberPubkey)
        val unknown = NodeAnnouncement("hi", memberPubkey = "", devicePubkey = "ff".repeat(32), createdAt = 7L)
        assertEquals("", Announcements.withResolvedMember(unknown, members).memberPubkey)
    }

    @Test fun mergeCommentsFromRecentAddsFreshResolvesDropsAndDedupes() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val stranger = Identity.generate("Stranger")
        val photo = "dd".repeat(32)
        val otherPhoto = "ee".repeat(32)
        val roster = listOf(HouseholdMemberDevices(memberHex = bob.memberHex(), devices = listOf(NodeDevice(bob.deviceHex(), "", "active"))))
        fun fetched(actor: Identity, blob: String, text: String, now: Long, tamper: Boolean = false): FetchedEnvelope {
            var env = Photos.buildPhotoCommentEnvelope(actor, blob, text, ByteArray(16) { now.toByte() }, now)
            if (tamper) {
                val bad = env.signature.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
                env = Envelope(env.header, env.payloadNonce, env.ephemeralPubkey, env.payloadCiphertext, env.keywraps, bad)
            }
            return FetchedEnvelope(env.header.contentType, now, env)
        }
        val existing = listOf(NodePhotoComment(commentId = "x", memberPubkey = bob.memberHex(), text = "old", createdAt = 100L))
        val merged = Photos.mergeCommentsFromRecent(
            existing,
            listOf(
                fetched(bob, photo, "old", 100L),
                fetched(bob, photo, "fresh", 200L),
                fetched(alice, photo, "mine", 150L),
                fetched(stranger, photo, "dropped", 300L),
                fetched(bob, otherPhoto, "wrong photo", 400L),
                fetched(bob, photo, "forged", 500L, tamper = true),
            ),
            photo, roster, alice.memberHex(), alice.deviceHex(),
        )
        assertEquals(listOf("old", "mine", "fresh"), merged.map { it.text })
        assertEquals(listOf(bob.memberHex(), alice.memberHex(), bob.memberHex()), merged.map { it.memberPubkey })
        assertTrue(merged.none { it.text == "dropped" || it.text == "forged" || it.text == "wrong photo" })
    }
}
