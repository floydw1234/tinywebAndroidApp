package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

/** Group member add/remove shapes, event update/tombstone envelopes, DELETE-with-body. */
class GroupEventMgmtTest {

    private val memberHex = "aa".repeat(32)
    private val otherHex = "bb".repeat(32)
    private val groupHex = "cc".repeat(16)

    @Test fun addGroupMemberBodyIsExactlyMemberPubkey() {
        assertEquals("{\"member_pubkey\":\"$memberHex\"}", NodeClient.addGroupMemberBody(memberHex))
        assertEquals("{\"member_pubkey\":\"$memberHex\"}", NodeClient.addGroupMemberBody(memberHex.uppercase()))
    }

    @Test fun addedReplyParsesAsGroup() {
        val json = """{"group_id":"$groupHex","name":"Book club","creator":"$memberHex","members":["$memberHex","$otherHex"],"status":"added","retired_sessions":1}"""
        val group = NodeClient.parseGroup(json)!!
        assertEquals(groupHex, group.groupIdHex)
        assertEquals("Book club", group.name)
        assertEquals(listOf(memberHex, otherHex), group.membersHex)
        assertEquals("added", NodeClient.extractJsonString(json, "status"))
    }

    @Test fun alreadyMemberAndRemovedRepliesParseAsGroup() {
        val already = """{"group_id":"$groupHex","name":"Book club","creator":"$memberHex","members":["$memberHex"],"status":"already_member"}"""
        assertEquals(listOf(memberHex), NodeClient.parseGroup(already)!!.membersHex)
        assertEquals("already_member", NodeClient.extractJsonString(already, "status"))
        val removed = """{"group_id":"$groupHex","name":"Book club","creator":"$memberHex","members":["$otherHex"],"status":"removed","retired_sessions":2}"""
        assertEquals(listOf(otherHex), NodeClient.parseGroup(removed)!!.membersHex)
        assertEquals("removed", NodeClient.extractJsonString(removed, "status"))
    }

    private fun existingEvent(actor: Identity): CalendarEvent = CalendarEvent(
        eventId = ByteArray(16) { 0x11 }, title = "Dentist", notes = "bring card", location = "Clinic",
        startUnix = 1_700_000_000L, endUnix = 1_700_003_600L, timezone = "America/Denver",
        allDay = false, rrule = "FREQ=WEEKLY", createdBy = actor.memberPubkey,
        actorMemberPubkey = actor.memberPubkey, actorDevicePubkey = actor.devicePubkey,
        createdAt = 1_699_000_000L, updatedAt = 1_699_500_000L, deleted = false,
    )

    @Test fun updateKeepsIdentityAndBumpsUpdatedAtStrictlyLater() {
        val alice = Identity.generate("Alice")
        val existing = existingEvent(alice)
        // now earlier than the stored version: still strictly later.
        val env = Records.buildEventVersionEnvelope(alice, existing, "Dentist moved", 1_700_100_000L, 1_700_103_600L, now = 1_699_000_000L)
        val record = CalendarEvent.parse(env.payloadCiphertext)
        assertArrayEquals(existing.eventId, record.eventId)
        assertArrayEquals(existing.createdBy, record.createdBy)
        assertEquals(existing.createdAt, record.createdAt)
        assertEquals(existing.updatedAt + 1, record.updatedAt)
        assertEquals("Dentist moved", record.title)
        assertEquals(1_700_100_000L, record.startUnix)
        // Stored fields the edit form does not touch ride along unchanged.
        assertEquals("bring card", record.notes)
        assertEquals("Clinic", record.location)
        assertEquals("America/Denver", record.timezone)
        assertEquals("FREQ=WEEKLY", record.rrule)
        assertEquals(false, record.deleted)
        assertTrue(Records.verifyEvent(record))
    }

    @Test fun updateWithLaterNowUsesNow() {
        val alice = Identity.generate("Alice")
        val existing = existingEvent(alice)
        val env = Records.buildEventVersionEnvelope(alice, existing, "Dentist", existing.startUnix, existing.endUnix, now = 1_800_000_000L)
        assertEquals(1_800_000_000L, CalendarEvent.parse(env.payloadCiphertext).updatedAt)
    }

    @Test fun tombstoneSetsDeletedAndStillVerifies() {
        val alice = Identity.generate("Alice")
        val existing = existingEvent(alice)
        val env = Records.buildEventTombstoneEnvelope(alice, existing, now = 1_800_000_000L)
        val record = CalendarEvent.parse(env.payloadCiphertext)
        assertEquals(true, record.deleted)
        assertArrayEquals(existing.eventId, record.eventId)
        assertArrayEquals(existing.createdBy, record.createdBy)
        assertEquals(existing.createdAt, record.createdAt)
        assertTrue(record.updatedAt > existing.updatedAt)
        assertEquals(existing.title, record.title)
        assertTrue(Records.verifyEvent(record))
    }

    @Test fun existingRecordRebuildsFromEventRow() {
        val alice = Identity.generate("Alice")
        val row = NodeClient.EventRow(
            eventIdHex = Hex.encode(ByteArray(16) { 0x22 }), title = "Party", startUnix = 10L, endUnix = 20L,
            createdByHex = Hex.encode(alice.memberPubkey), deleted = false,
            notes = "n", location = "l", timezone = "UTC", allDay = true, rrule = "FREQ=DAILY",
            createdAt = 5L, updatedAt = 9L,
        )
        val record = Records.existingRecord(row)
        assertEquals("Party", record.title)
        assertArrayEquals(alice.memberPubkey, record.createdBy)
        assertEquals(5L, record.createdAt)
        assertEquals(9L, record.updatedAt)
        assertEquals("FREQ=DAILY", record.rrule)
    }

    @Test fun deleteEventSendsTombstoneBodyWithDeleteMethod() {
        val alice = Identity.generate("Alice")
        val env = Records.buildEventTombstoneEnvelope(alice, existingEvent(alice), now = 1_800_000_000L)
        val seenMethod = AtomicReference<String>()
        val seenBody = AtomicReference<ByteArray>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/events/") { exchange ->
            seenMethod.set(exchange.requestMethod)
            seenBody.set(exchange.requestBody.readBytes())
            val reply = """{"status":"accepted"}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(202, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        try {
            val client = NodeClient("http://127.0.0.1:${server.address.port}")
            val eventIdHex = Hex.encode(ByteArray(16) { 0x11 })
            client.deleteEvent(alice, eventIdHex, env)
            assertEquals("DELETE", seenMethod.get())
            assertArrayEquals(env.serialize(), seenBody.get())
        } finally {
            server.stop(0)
        }
    }
}
