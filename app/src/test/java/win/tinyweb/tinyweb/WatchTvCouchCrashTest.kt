package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression for the Dec 11, 2026 Android crash on tapping
 * "Join the TV" or "Sit on couch" (iPhone works).
 *
 * Join: the TV player opened with its seek thumb at position 0, and
 * CapsuleSeekBar padded the thumb by (track width x fraction - 7.dp),
 * which is negative at fraction 0. Compose padding must be
 * non-negative, so the first composition of the player threw and
 * killed the app.
 *
 * Sit (and the other couch/TV publishes): the tap ran in a bare
 * viewModelScope.launch with no handler, so any failure in the
 * seat-claim publish (hex decode, stamper/persist, signing,
 * transport) escaped the coroutine and killed the app instead of
 * showing the plain-words error the rest of the TV flow uses.
 */
class WatchTvCouchCrashTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
    }

    private fun functionBody(source: String, header: String, nextHeader: String): String {
        val start = source.indexOf(header)
        assertTrue("missing $header", start >= 0)
        val end = source.indexOf(nextHeader, start + header.length)
        assertTrue("missing $nextHeader after $header", end > start)
        return source.substring(start, end)
    }

    @Test
    fun seekThumbPaddingIsNeverNegative() {
        val player = source("TvPlayerScreen.kt")
        assertFalse(
            "seek thumb padding must be clamped at 0, not (maxWidth * fraction) - 7.dp",
            player.contains("(maxWidth * fraction) - 7.dp"),
        )
        assertTrue(player.contains("seekThumbStartDp"))
    }

    @Test
    fun seekThumbOffsetIsZeroAtStartAndCentredAfter() {
        // Joining starts at position 0: the thumb sits at the track start, not at -7 dp.
        assertEquals(0f, seekThumbStartDp(300f, 0f), 0.001f)
        assertEquals(143f, seekThumbStartDp(300f, 0.5f), 0.001f)
        assertEquals(293f, seekThumbStartDp(300f, 1f), 0.001f)
        // Out-of-range fractions clamp instead of pushing the thumb off either end.
        assertEquals(0f, seekThumbStartDp(300f, -0.5f), 0.001f)
    }

    @Test
    fun sitAndLeaveCouchSurfaceFailuresInsteadOfCrashing() {
        val vm = source("AppViewModel.kt")
        val sit = functionBody(vm, "fun sitOnCouch()", "fun leaveCouch()")
        val leave = functionBody(vm, "fun leaveCouch()", "fun sendCouchChat")
        assertTrue("sitOnCouch must run through the guarded TV action launcher", sit.contains("launchTvAction"))
        assertTrue("leaveCouch must run through the guarded TV action launcher", leave.contains("launchTvAction"))
    }

    @Test
    fun couchChatAndRemoteRequestSurfaceFailuresInsteadOfCrashing() {
        val vm = source("AppViewModel.kt")
        val chat = functionBody(vm, "fun sendCouchChat", "fun askForRemote()")
        val ask = functionBody(vm, "fun askForRemote()", "fun openTvPlayer()")
        assertTrue(chat.contains("launchTvAction"))
        assertTrue(ask.contains("launchTvAction"))
    }

    @Test
    fun tvPublishTapsSurfaceFailuresInsteadOfCrashing() {
        val vm = source("AppViewModel.kt")
        val turnOn = functionBody(vm, "fun turnOnTv(", "fun tvPlayPause(")
        val playPause = functionBody(vm, "fun tvPlayPause(", "fun tvSeekTo(")
        val seek = functionBody(vm, "fun tvSeekTo(", "fun turnOffTv()")
        val turnOff = functionBody(vm, "fun turnOffTv()", "private suspend fun turnOffTvInternal()")
        val pass = functionBody(vm, "fun passRemoteTo(", "private suspend fun publishSeatInternal")
        assertTrue(turnOn.contains("launchTvAction"))
        assertTrue(playPause.contains("launchTvAction"))
        assertTrue(seek.contains("launchTvAction"))
        assertTrue(turnOff.contains("launchTvAction"))
        assertTrue(pass.contains("launchTvAction"))
    }

    @Test
    fun guardedTvActionLauncherShowsARealError() {
        val vm = source("AppViewModel.kt")
        val helper = functionBody(vm, "private fun launchTvAction", "private fun plainTvRefusal")
        // The catch is the shared one every action's failure goes through.
        assertTrue(helper.contains("= request("))
        assertTrue(functionBody(vm, "private fun request(", "private fun signedIn()").contains("reporting(failing, always)"))
        assertTrue(functionBody(vm, "private fun reporting(", "private fun surface(").contains("catch (e: Exception) { failing(e) }"))
        assertTrue(helper.contains("tvRefusal = HumanError.forThrowable(e)"))
        assertTrue(helper.contains("HumanError.detail(e)"))
    }
}
