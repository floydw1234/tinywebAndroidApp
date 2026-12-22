package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class InvitePayloadTest {

    private val inviteId = "0123456789abcdef0123456789abcdef"
    private val node = "https://dev.tinyweb.win/api"

    @Test
    fun invitePayloadParsesValid() {
        val raw = "tinyweb://v1/invite?node=https%3A%2F%2Fdev.tinyweb.win%2Fapi&inv=$inviteId"
        assertEquals(EntryRoute.Invite(node, inviteId), EntryCode.parse(raw))
    }

    @Test
    fun inviteStringRoundTripsAndIsWellFormed() {
        val payload = EntryCode.inviteString(node, inviteId)
        assertTrue(payload.startsWith("tinyweb://v1/invite?node="))
        assertTrue(payload.contains("&inv=$inviteId"))
        assertEquals(EntryRoute.Invite(node, inviteId), EntryCode.parse(payload))
        // Node URL with a path survives the round trip.
        assertEquals(
            EntryRoute.Invite("https://box.local:8000/api", inviteId),
            EntryCode.parse(EntryCode.inviteString("https://box.local:8000/api", inviteId)),
        )
    }

    @Test
    fun invitePayloadMissingInvIsRejected() {
        expectInviteError("tinyweb://v1/invite?node=https://192.168.1.20:8000", EntryCodeError.MISSING_INVITE_ID)
        expectInviteError("tinyweb://v1/invite?node=https://192.168.1.20:8000&inv=", EntryCodeError.MISSING_INVITE_ID)
    }

    @Test
    fun invitePayloadHttpNodeIsRejected() {
        expectInviteError("tinyweb://v1/invite?node=http://192.168.1.20:8000&inv=$inviteId", EntryCodeError.BAD_NODE)
        expectInviteError("tinyweb://v1/invite?node=HTTP://box.local:8000/api&inv=$inviteId", EntryCodeError.BAD_NODE)
    }

    @Test
    fun invitePayloadBadNodeIsRejected() {
        expectInviteError("tinyweb://v1/invite?node=notaurl&inv=$inviteId", EntryCodeError.BAD_NODE)
        expectInviteError("tinyweb://v1/invite?inv=$inviteId", EntryCodeError.MISSING_NODE)
    }

    @Test
    fun invitePayloadMalformedInvIsRejected() {
        expectInviteError("tinyweb://v1/invite?node=https://192.168.1.20:8000&inv=abc123", EntryCodeError.BAD_INVITE_ID)
        expectInviteError(
            "tinyweb://v1/invite?node=https://192.168.1.20:8000&inv=0123456789ABCDEF0123456789ABCDEF",
            EntryCodeError.BAD_INVITE_ID,
        )
        expectInviteError(
            "tinyweb://v1/invite?node=https://192.168.1.20:8000&inv=zzzz56789abcdef0123456789abcdef",
            EntryCodeError.BAD_INVITE_ID,
        )
    }

    @Test
    fun generatedInviteIdsAre32LowercaseHexAndUnique() {
        val a = EntryCode.newInviteId()
        val b = EntryCode.newInviteId()
        assertTrue(a.matches(Regex("[0-9a-f]{32}")))
        assertTrue(b.matches(Regex("[0-9a-f]{32}")))
        assertFalse(a == b)
        assertTrue(EntryCode.isValidInviteId(a))
        assertFalse(EntryCode.isValidInviteId("abc"))
        assertFalse(EntryCode.isValidInviteId(a.uppercase()))
    }

    private fun expectInviteError(raw: String, expected: EntryCodeError) {
        try {
            EntryCode.parse(raw); fail("expected $expected for: $raw")
        } catch (e: EntryCodeException) {
            assertEquals(expected, e.error)
            assertTrue(e.error.plainMessage.isNotBlank())
        }
    }
}
