package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParentInviteTest {

    private val existingId = "0123456789abcdef0123456789abcdef"
    private val mintedId = "fedcba9876543210fedcba9876543210"
    private val createdAt = 1_700_000_000_000L

    @Test
    fun reusesInviteWithinWindow() {
        var mintCalls = 0
        val resolved = resolveParentInvite(existingId, createdAt, createdAt + 9 * 60_000L + 59_000L) {
            mintCalls++; mintedId
        }
        assertEquals(existingId, resolved.id)
        assertEquals(createdAt, resolved.createdAtMillis)
        assertFalse(resolved.minted)
        assertEquals(0, mintCalls)
    }

    @Test
    fun reusesInviteAtStartOfWindow() {
        val resolved = resolveParentInvite(existingId, createdAt, createdAt) { mintedId }
        assertEquals(existingId, resolved.id)
        assertFalse(resolved.minted)
    }

    @Test
    fun rotatesInviteAfterWindow() {
        var mintCalls = 0
        val now = createdAt + PARENT_INVITE_LIFETIME_MS + 1L
        val resolved = resolveParentInvite(existingId, createdAt, now) {
            mintCalls++; mintedId
        }
        assertEquals(mintedId, resolved.id)
        assertEquals(now, resolved.createdAtMillis)
        assertTrue(resolved.minted)
        assertEquals(1, mintCalls)
    }

    @Test
    fun rotatesInviteAtWindowEnd() {
        val now = createdAt + PARENT_INVITE_LIFETIME_MS
        val resolved = resolveParentInvite(existingId, createdAt, now) { mintedId }
        assertEquals(mintedId, resolved.id)
        assertTrue(resolved.minted)
    }

    @Test
    fun mintsWhenThereIsNoInvite() {
        val resolved = resolveParentInvite(null, 0L, createdAt) { mintedId }
        assertEquals(mintedId, resolved.id)
        assertEquals(createdAt, resolved.createdAtMillis)
        assertTrue(resolved.minted)
    }

    @Test
    fun captionMinutesComeFromCreationTime() {
        assertEquals("This code works for about 10 more minutes.", parentInviteCaption(createdAt, createdAt))
        assertEquals("This code works for about 4 more minutes.", parentInviteCaption(createdAt, createdAt + 6 * 60_000L))
        assertEquals("This code works for about 1 more minute.", parentInviteCaption(createdAt, createdAt + 9 * 60_000L + 30_000L))
    }

    @Test
    fun closingInviteScreenKeepsInviteAndWatchedSet() {
        val source = appViewModelSource()
        val close = section(source, "fun closeParentInvite()")
        assertFalse(close.contains("parentInviteId = null"))
        assertFalse(close.contains("knownPending.clear"))
        assertFalse(close.contains("setWatchedEnrollments(emptyList"))
        assertTrue(close.contains("invitePollJob?.cancel()"))
        assertTrue(close.contains("stopParentPresence()"))
    }

    @Test
    fun approvalDoesNotConsumeInvite() {
        val source = appViewModelSource()
        val approve = section(source, "private suspend fun presenceApproveAttempt")
        assertFalse(approve.contains("parentInviteId = null"))
    }

    private fun appViewModelSource(): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/AppViewModel.kt"),
            File("app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("AppViewModel.kt not found from ${File("").absolutePath}")
        return file.readText()
    }

    /** Source slice from [marker] up to the next function at the same level. */
    private fun section(source: String, marker: String): String {
        val start = source.indexOf(marker)
        assertTrue("missing $marker", start >= 0)
        val rest = source.substring(start + marker.length)
        val next = Regex("\n    (private |internal |public )?fun ").find(rest)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }
}
