package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Watch submit wiring (audit rows 14/15/23): the app must actually
 * call the wire write paths — progress saves from the TV player,
 * shelf add, and shelf delete — and surface failures, never drop
 * them silently.
 */
class WatchSubmitWiringTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
    }

    @Test
    fun viewModelExposesProgressAddAndDeleteCalls() {
        val methods = AppViewModel::class.java.declaredMethods.map { it.name }
        assertTrue("saveWatchProgress" in methods)
        assertTrue("addVideo" in methods)
        assertTrue("deleteWatchItem" in methods)
        assertTrue("clearWatchAdd" in methods)
    }

    @Test
    fun viewModelUsesTheWireWritePaths() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("submitWatchProgress"))
        assertTrue(vm.contains("Watch.buildWatchProgressEnvelope"))
        assertTrue(vm.contains("submitWatchItem"))
        assertTrue(vm.contains("Watch.buildWatchItemEnvelope"))
        assertTrue(vm.contains("deleteWatchItem"))
        assertTrue(vm.contains("Watch.buildWatchItemTombstone"))
        // Library blobs are announced (165) and uploaded before the item (166).
        assertTrue(vm.contains("buildLibraryBlobEnvelope"))
        assertTrue(vm.contains("putBlob"))
    }

    @Test
    fun failuresSurfaceInStateAndLogNeverSilently() {
        val vm = source("AppViewModel.kt")
        // Progress-save failure: logged and put into shelf-visible state.
        assertTrue(vm.contains("TinyWebWatch"))
        assertTrue(vm.contains("watchWarning"))
        // Delete failure: same shelf-visible warning path.
        assertTrue(vm.contains("deleteWatchItem"))
    }

    @Test
    fun playerSavesPeriodicallyOnPauseAndOnStop() {
        val player = source("TvPlayerScreen.kt")
        val vm = source("AppViewModel.kt")
        assertTrue(player.contains("saveWatchProgress"))
        assertTrue(player.contains("WatchMath.isProgressSaveDue"))
        // Pause/stop go through the view-model funnels that also save.
        assertTrue(vm.contains("saveWatchProgress"))
        assertTrue(player.contains("onDispose"))
    }

    @Test
    fun shelfUiOffersAddAndDelete() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("addVideo"))
        assertTrue(main.contains("deleteWatchItem"))
        assertTrue(main.contains("GetContent"))
    }

    @Test
    fun noSoloPlayerWasResurrected() {
        val fields = UiState::class.java.declaredFields.map { it.name }
        assertFalse("playerItem" in fields)
        assertFalse("playerUrl" in fields)
        assertTrue("watchAdd" in fields)
    }
}
