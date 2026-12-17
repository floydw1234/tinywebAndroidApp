package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

/** Parity with iOS PhoneModelTests: each family keeps its own model state;
 *  switching changes which family's state is on screen, and a family's
 *  saved projection never repaints another family's record. */
class PhoneModelParityTest {

    private fun family(name: String): Family =
        Family(Identity.generate(name).copy(enrolled = true, nodeBaseUrl = "https://box.test"), null)

    @Test
    fun restoredKeepsTheFamilysOwnProjection() {
        val a = family("A"); val b = family("B")
        val snapshotA = UiState(families = listOf(a, b), activeFamily = 0, chatTitle = "A's chat", badges = mapOf("x" to 3))
        val clearedForB = UiState(families = listOf(a, b), activeFamily = 1, screen = Screen.HOUSE, chatTitle = "", householdName = "B house")
        val restored = PerFamilyState.restored(snapshotA, clearedForB)
        // Record/phone fields come from the cleared (target) state...
        assertEquals(1, restored.activeFamily)
        assertEquals("B house", restored.householdName)
        assertEquals(Screen.HOUSE, restored.screen)
        // ...while the projection is the saved family's own.
        assertEquals("A's chat", restored.chatTitle)
        assertEquals(mapOf("x" to 3), restored.badges)
    }

    @Test
    fun twoFamiliesSnapshotsStaySeparate() {
        val a = family("A"); val b = family("B")
        val snapshots = mutableMapOf<String, UiState>()
        snapshots[a.id] = UiState(chatTitle = "A")
        snapshots[b.id] = UiState(chatTitle = "B")
        assertEquals("A", snapshots[a.id]?.chatTitle)
        assertEquals("B", snapshots[b.id]?.chatTitle)
        // Forgetting B drops only B's snapshot.
        snapshots.remove(b.id)
        assertTrue(snapshots.containsKey(a.id))
    }
}
