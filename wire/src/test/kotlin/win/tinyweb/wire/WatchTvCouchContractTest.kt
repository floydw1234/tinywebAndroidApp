package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract rows for the Watch Together reads, copied field-by-field
 * from the box at ~/TinyWebC/rust/src/api.rs (`handle_watch_tv`,
 * `handle_watch_couch`, `handle_watch_chat`) and the records in
 * ~/TinyWebC/src/proto/content.proto (TvState 169, CouchSeat 170,
 * CouchChat 171). These are the shapes the Android "Join the TV" and
 * "Sit on couch" taps consume, so a field rename on either side
 * fails here instead of on a phone.
 */
class WatchTvCouchContractTest {

    @Test
    fun watchTvOnShapeParsesEveryBoxField() {
        // Box handle_watch_tv, Ok(Some) branch, in field order.
        val json = """{"item_id":"11111111111111111111111111111111","status":"playing","position_seconds":42,"playback_rate":1.5,"stamped_at":1700000100,"remote_member_pubkey":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","remote_device_pubkey":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","session_id":"22222222222222222222222222222222","updated_at":1700000200,"actor_member_pubkey":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","actor_device_pubkey":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}"""
        val row = NodeClient.parseTvStateRow(json)
        assertEquals("11111111111111111111111111111111", row.itemIdHex)
        assertEquals("playing", row.status)
        assertEquals(42L, row.positionSeconds)
        assertEquals(1.5, row.playbackRate, 0.0)
        assertEquals(1700000100L, row.stampedAt)
        assertEquals("aa".repeat(32), row.remoteMemberHex)
        assertEquals("bb".repeat(32), row.remoteDeviceHex)
        assertEquals("22222222222222222222222222222222", row.sessionIdHex)
        assertEquals(1700000200L, row.updatedAt)
        assertEquals("aa".repeat(32), row.actorMemberHex)
        assertEquals("bb".repeat(32), row.actorDeviceHex)
        assertTrue(row.isOn)
        // The seat claim decodes the session to exactly 16 bytes.
        assertEquals(16, Hex.decode(row.sessionIdHex).size)
    }

    @Test
    fun watchTvOffShapeIsTheDocumentedEmptyShape() {
        // Box handle_watch_tv, Ok(None) branch.
        val json = """{"item_id":"","status":"off","position_seconds":0,"stamped_at":0,"remote_member_pubkey":"","remote_device_pubkey":"","session_id":"","updated_at":0,"actor_member_pubkey":"","actor_device_pubkey":""}"""
        val row = NodeClient.parseTvStateRow(json)
        assertEquals("", row.itemIdHex)
        assertEquals("off", row.status)
        assertEquals("", row.sessionIdHex)
        assertFalse(row.isOn)
    }

    @Test
    fun watchCouchParsesSeatsWithCountFieldPresent() {
        // Box handle_watch_couch: {"seats":[...],"count":n}.
        val json = """{"seats":[{"member_pubkey":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","updated_at":1700000200},{"member_pubkey":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","updated_at":1700000210}],"count":2}"""
        val seats = NodeClient.parseCouchSeats(json)
        assertEquals(2, seats.size)
        assertEquals("aa".repeat(32), seats[0].memberHex)
        assertEquals(1700000200L, seats[0].updatedAt)
        assertEquals("cc".repeat(32), seats[1].memberHex)
        assertEquals(1700000210L, seats[1].updatedAt)
    }

    @Test
    fun watchCouchEmptyWhenTvOff() {
        assertTrue(NodeClient.parseCouchSeats("""{"seats":[],"count":0}""").isEmpty())
    }

    @Test
    fun watchChatParsesLinesWithKinds() {
        // Box handle_watch_chat: {"lines":[...],"count":n}.
        val json = """{"lines":[{"message_id":"33333333333333333333333333333333","member_pubkey":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","kind":"text","text":"hello couch","created_at":1700000300},{"message_id":"44444444444444444444444444444444","member_pubkey":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","kind":"remote_request","text":"Can I have the remote?","created_at":1700000310}],"count":2}"""
        val lines = NodeClient.parseCouchChat(json)
        assertEquals(2, lines.size)
        assertEquals("33".repeat(16), lines[0].messageIdHex)
        assertEquals("aa".repeat(32), lines[0].memberHex)
        assertEquals("text", lines[0].kind)
        assertEquals("hello couch", lines[0].text)
        assertEquals(1700000300L, lines[0].createdAt)
        assertEquals("remote_request", lines[1].kind)
    }

    @Test
    fun couchSeatEnvelopeRoundTripsAndVerifies() {
        val alice = Identity.generate("Alice")
        val sessionId = ByteArray(16) { 9 }
        val env = Tv.buildCouchSeatEnvelope(alice, sessionId, true, 1700000200L)
        assertEquals(ContentTypes.COUCH_SEAT, env.header.contentType)
        assertEquals(1700000200L, env.header.timestamp)
        val record = CouchSeat.parse(env.payloadCiphertext)
        assertTrue(record.sessionId.contentEquals(sessionId))
        assertTrue(record.seated)
        assertEquals(1700000200L, record.updatedAt)
        assertTrue(record.actorMemberPubkey.contentEquals(alice.memberPubkey))
        assertTrue(record.actorDevicePubkey.contentEquals(alice.devicePubkey))
        assertTrue(Tv.verifyCouchSeat(record))
        assertFalse(Tv.verifyCouchSeat(record.copy(seated = false)))
    }

    @Test
    fun tvStateEnvelopeRoundTripsAndVerifies() {
        val alice = Identity.generate("Alice")
        val state = TvState(
            itemId = ByteArray(16) { 0x11 }, status = "playing", positionSeconds = 42,
            stampedAt = 1700000100L, sessionId = ByteArray(16) { 0x22 }, updatedAt = 1700000200L,
        )
        val env = Tv.buildTvStateEnvelope(alice, state)
        assertEquals(ContentTypes.TV_STATE, env.header.contentType)
        val record = TvState.parse(env.payloadCiphertext)
        assertTrue(record.remoteMemberPubkey.contentEquals(alice.memberPubkey))
        assertTrue(record.remoteDevicePubkey.contentEquals(alice.devicePubkey))
        assertTrue(Tv.verifyTvState(record))
        assertFalse(Tv.verifyTvState(record.copy(status = "paused")))
    }
}
