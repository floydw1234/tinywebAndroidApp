package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Watch shelf add/delete (audit rows 15/23, Dec 2026 brief):
 * the phone may now fill and prune the shelf from the watch UI,
 * superseding the K23 web-only rule for the submit/delete calls.
 *
 * Nov 19, 2026 (togetherness rule) still holds: solo watching is
 * gone — the living-room TV is the only screen — so the solo
 * player state is required to be ABSENT.
 */
class WatchAddRemovalTest {

    @Test
    fun uiStateHasAddFlowStateAndKeepsTheShelf() {
        val fields = UiState::class.java.declaredFields.map { it.name }
        assertTrue("watchAdd" in fields)
        assertTrue("watchItems" in fields)
        assertTrue("watchProgress" in fields)
        assertTrue("posters" in fields)
        assertFalse("solo player state is gone (togetherness rule)", "playerItem" in fields)
        assertFalse("solo player state is gone (togetherness rule)", "playerUrl" in fields)
    }

    @Test
    fun viewModelHasAddAndDeleteEntryPoints() {
        val methods = WatchController::class.java.declaredMethods.map { it.name }
        assertTrue("addVideo" in methods)
        assertTrue("clearWatchAdd" in methods)
        assertTrue("deleteWatchItem" in methods)
        assertTrue("saveWatchProgress" in methods)
    }

    @Test
    fun addFlowTypesExistInTheApp() {
        Class.forName("win.tinyweb.tinyweb.WatchAdd")
        Class.forName("win.tinyweb.tinyweb.WatchAddState")
        Class.forName("win.tinyweb.tinyweb.PickedVideo")
    }
}
