package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity

class InviteFlowTest {

    private val inviteId = "0123456789abcdef0123456789abcdef"

    @Test
    fun waitingScreenHasNoQrElement() {
        val pending = screenSection("PendingScreen")
        assertFalse(pending.contains("QrCodeImage"))
        assertFalse(pending.contains("joinPayloadString"))
        assertFalse(pending.contains("Show this to a parent"))
        assertTrue(pending.lowercase().contains("waiting to be let in"))
        assertTrue(pending.lowercase().contains("keep this screen open"))
        // The K12 escapes and polling stay on the waiting screen.
        assertTrue(pending.contains("Check now"))
        assertTrue(pending.contains("Cancel"))
        assertTrue(pending.contains("Start over"))
    }

    @Test
    fun parentInviteScreenShowsQrAndHasNoScanToIdentify() {
        val invite = screenSection("InviteSomeoneSection")
        assertTrue(invite.contains("QrCodeImage"))
        assertTrue(invite.contains("parentInvitePayload"))
        assertTrue(invite.lowercase().contains("scan this code"))
        assertFalse(invite.contains("openJoinerScanner"))
        assertFalse(invite.contains("Scan their code"))
    }

    @Test
    fun parentInvitePayloadIsWellFormed() {
        val node = "https://dev.tinyweb.win/api"
        val payload = EntryCode.inviteString(node, inviteId)
        assertEquals(EntryRoute.Invite(node, inviteId), EntryCode.parse(payload))
    }

}
