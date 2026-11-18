package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import java.io.File

class InviteFlowTest {

    private val inviteId = "0123456789abcdef0123456789abcdef"

    private fun mainActivitySource(): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/MainActivity.kt"),
            File("app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("MainActivity.kt not found from ${File("").absolutePath}")
        return file.readText()
    }

    /** Source slice of one top-level composable, up to the next top-level declaration. */
    private fun section(source: String, name: String): String {
        val start = source.indexOf("private fun $name")
        assertTrue("missing composable $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    @Test
    fun waitingScreenHasNoQrElement() {
        val pending = section(mainActivitySource(), "PendingScreen")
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
        val invite = section(mainActivitySource(), "InviteSomeoneSection")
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

    @Test
    fun abandonClearsScannedInviteId() {
        val pending = Family(
            Identity(
                ByteArray(32) { 1 }, ByteArray(32) { 1 },
                ByteArray(32) { 2 }, ByteArray(32) { 2 },
                "Joiner", "android", false, "https://dev.tinyweb.win/api",
            ),
            null, pairingCode = "CODE-1", pairingCertHex = "ab",
        )
        val state = UiState(
            families = listOf(pending), activeFamily = 0,
            screen = Screen.PENDING, pairingCode = "CODE-1", enrollmentStatus = "pending",
            scannedInviteId = inviteId,
        )
        val next = state.afterAbandonJoin()
        assertEquals(Screen.FIRST_RUN, next.screen)
        assertNull(next.scannedInviteId)
        assertNull(next.pairingCode)
    }
}
