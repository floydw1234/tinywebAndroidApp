package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * K23: putting videos on the Watch shelf is web-page only. The phone
 * app must offer no picker, conversion, or upload path, while the
 * shelf and progress state stay in place.
 *
 * Nov 19, 2026 (togetherness rule): solo watching is gone — the
 * living-room TV is the only screen — so the solo player state is
 * now required to be ABSENT, superseding the K23 wording above.
 */
class WatchAddRemovalTest {

    @Test
    fun uiStateHasNoAddFlowStateButKeepsTheShelf() {
        val fields = UiState::class.java.declaredFields.map { it.name }
        assertFalse("watchAdd state must stay gone", "watchAdd" in fields)
        assertTrue("watchItems" in fields)
        assertTrue("watchProgress" in fields)
        assertTrue("posters" in fields)
        assertFalse("solo player state is gone (togetherness rule)", "playerItem" in fields)
        assertFalse("solo player state is gone (togetherness rule)", "playerUrl" in fields)
    }

    @Test
    fun viewModelHasNoAddOrUploadEntryPoint() {
        val methods = AppViewModel::class.java.declaredMethods.map { it.name }
        assertFalse("addVideo" in methods)
        assertFalse("clearWatchAdd" in methods)
    }

    @Test
    fun addFlowTypesAreGone() {
        for (name in listOf(
            "win.tinyweb.tinyweb.WatchAdd",
            "win.tinyweb.tinyweb.WatchAddState",
            "win.tinyweb.tinyweb.PickedVideo",
        )) {
            try {
                Class.forName(name)
                fail("$name must not exist in the app")
            } catch (expected: ClassNotFoundException) {
                // Gone, as required.
            }
        }
    }
}
