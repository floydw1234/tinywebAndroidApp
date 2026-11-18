package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

class JoinAbandonTest {

    private fun identity(name: String, enrolled: Boolean, seed: Byte): Identity = Identity(
        ByteArray(32) { seed }, ByteArray(32) { seed },
        ByteArray(32) { (seed + 1).toByte() }, ByteArray(32) { (seed + 1).toByte() },
        name, "android", enrolled, "https://dev.tinyweb.win/api",
    )

    private fun pendingFamily(seed: Byte = 1) =
        Family(identity("Joiner", enrolled = false, seed), null, pairingCode = "CODE-$seed", pairingCertHex = "ab")

    @Test
    fun expiredAndUnknownStatusesAreDead() {
        assertTrue(isDeadJoinStatus("expired"))
        assertTrue(isDeadJoinStatus("unknown"))
    }

    @Test
    fun liveStatusesAreNotDead() {
        assertFalse(isDeadJoinStatus("pending"))
        assertFalse(isDeadJoinStatus("approved"))
        assertFalse(isDeadJoinStatus(null))
    }

    @Test
    fun abandonExpiredPendingReturnsToFirstRunAndClearsPersistedPending() {
        val state = UiState(
            families = listOf(pendingFamily()), activeFamily = 0,
            screen = Screen.PENDING, pairingCode = "CODE-1", enrollmentStatus = "expired",
            notice = "This join request has expired. Join again to get a fresh one.",
        )
        val next = state.afterAbandonJoin()
        assertEquals(Screen.FIRST_RUN, next.screen)
        assertTrue(next.families.isEmpty())
        assertNull(next.pairingCode)
        assertNull(next.enrollmentStatus)
        assertNull(next.notice)
        assertNull(next.identity)
    }

    @Test
    fun abandonLivePendingAlsoEscapes() {
        val state = UiState(
            families = listOf(pendingFamily()), activeFamily = 0,
            screen = Screen.PENDING, pairingCode = "CODE-1", enrollmentStatus = "pending",
        )
        val next = state.afterAbandonJoin()
        assertEquals(Screen.FIRST_RUN, next.screen)
        assertTrue(next.families.isEmpty())
        assertNull(next.pairingCode)
    }

    @Test
    fun abandonKeepsEnrolledFamilyAndGoesToItsHouse() {
        val enrolled = Family(identity("Parent", enrolled = true, 7), null)
        val state = UiState(
            families = listOf(enrolled, pendingFamily(3)), activeFamily = 1,
            screen = Screen.PENDING, pairingCode = "CODE-3", enrollmentStatus = "unknown",
        )
        val next = state.afterAbandonJoin()
        assertEquals(listOf(enrolled), next.families)
        assertEquals(0, next.activeFamily)
        assertEquals(Screen.HOUSE, next.screen)
        assertNull(next.pairingCode)
        assertNull(next.enrollmentStatus)
    }

    @Test
    fun abandonDoesNotTouchEnrolledActiveFamily() {
        val enrolled = Family(identity("Parent", enrolled = true, 7), null)
        val state = UiState(families = listOf(enrolled), activeFamily = 0, screen = Screen.HOUSE)
        val next = state.afterAbandonJoin()
        assertEquals(listOf(enrolled), next.families)
        assertEquals(Screen.HOUSE, next.screen)
    }
}
