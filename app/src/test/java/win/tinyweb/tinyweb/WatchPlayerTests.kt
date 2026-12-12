package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Watch player slice 1 (Jellyfin chrome), mirroring iOS
 * WatchPlayerTests.swift: track-menu model, chrome auto-hide/lock
 * reducer, and the player wiring (skip clamp / resume seam are
 * covered in wire's WatchPlayerWireTest).
 */
class WatchPlayerTests {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
    }

    // MARK: Track menu model

    @Test
    fun captionsMenuHasOffPlusOptions() {
        val entries = TrackMenuModel.entries(TrackMenuKind.CAPTIONS, listOf("English", "Spanish"), null)
        assertEquals(listOf("Off", "English", "Spanish"), entries.map { it.title })
        assertEquals(listOf(true, false, false), entries.map { it.isSelected })
        assertNull(TrackMenuModel.selection(entries[0]))
        assertEquals(0, TrackMenuModel.selection(entries[1]))
        assertEquals(1, TrackMenuModel.selection(entries[2]))
    }

    @Test
    fun captionsMenuMarksSelectedOption() {
        val entries = TrackMenuModel.entries(TrackMenuKind.CAPTIONS, listOf("English", "Spanish"), 1)
        assertEquals(listOf(false, false, true), entries.map { it.isSelected })
    }

    @Test
    fun audioMenuHasNoOff() {
        val entries = TrackMenuModel.entries(TrackMenuKind.AUDIO, listOf("English", "French"), 0)
        assertEquals(listOf("English", "French"), entries.map { it.title })
        assertEquals(listOf(true, false), entries.map { it.isSelected })
        assertEquals(1, TrackMenuModel.selection(entries[1]))
        assertTrue(TrackMenuModel.entries(TrackMenuKind.AUDIO, emptyList(), null).isEmpty())
        assertEquals(
            listOf("Off"),
            TrackMenuModel.entries(TrackMenuKind.CAPTIONS, emptyList(), null).map { it.title },
        )
    }

    // MARK: Chrome state reducer

    @Test
    fun autoHideOnlyWhilePlayingUnlockedAfterDelay() {
        val t0 = 1_000_000L
        var chrome = PlayerChromeState(lastInteractionMs = t0)
        assertFalse(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 3_900))
        assertTrue(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 4_000))
        // Paused / standing by never auto-hides.
        assertFalse(chrome.shouldAutoHide(isPlaying = false, isSeeking = false, nowMs = t0 + 60_000))
        // Scrubbing holds the chrome.
        assertFalse(chrome.shouldAutoHide(isPlaying = true, isSeeking = true, nowMs = t0 + 60_000))
        // Interaction restarts the clock.
        chrome = chrome.noteInteraction(t0 + 50_000)
        assertFalse(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 53_000))
        assertTrue(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 54_000))
        // Chat open holds the chrome.
        chrome = chrome.copy(isChatOpen = true)
        assertFalse(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 500_000))
    }

    @Test
    fun lockHidesChromeAndBlocksToggleUntilUnlock() {
        val t0 = 2_000_000L
        var chrome = PlayerChromeState(lastInteractionMs = t0)
        chrome = chrome.setLocked(true, t0)
        assertTrue(chrome.isLocked)
        assertFalse(chrome.isChromeVisible)
        assertFalse(chrome.shouldAutoHide(isPlaying = true, isSeeking = false, nowMs = t0 + 500_000))
        chrome = chrome.toggleChrome() // no-op while locked
        assertFalse(chrome.isChromeVisible)
        chrome = chrome.noteInteraction(t0 + 10_000) // locked: stays hidden
        assertFalse(chrome.isChromeVisible)
        chrome = chrome.setLocked(false, t0 + 20_000)
        assertFalse(chrome.isLocked)
        assertTrue(chrome.isChromeVisible)
        chrome = chrome.toggleChrome()
        assertFalse(chrome.isChromeVisible)
    }

    @Test
    fun positionLabels() {
        // Mirrors iOS formatTVPosition: h:mm:ss at/past an hour.
        assertEquals("0:00", formatTvPosition(0))
        assertEquals("1:05", formatTvPosition(65))
        assertEquals("59:59", formatTvPosition(3599))
        assertEquals("1:00:00", formatTvPosition(3600))
        assertEquals("1:01:01", formatTvPosition(3661))
        assertEquals("-59:00", formatTvRemaining(60, 3600))
        assertEquals("-0:00", formatTvRemaining(9999, 3600))
    }

    // MARK: Wiring (player surface, transport, resume seam)

    @Test
    fun playerSurfaceIsEdgeToEdgeWithoutController() {
        val player = source("TvPlayerScreen.kt")
        assertTrue(player.contains("useController = false"))
        assertTrue(player.contains("Modifier.fillMaxSize()"))
        // No playback-speed control anywhere in the player (TvState has no rate field).
        assertFalse(player.contains("playbackParameters"))
        assertFalse(player.contains("setPlaybackSpeed"))
    }

    @Test
    fun transportUsesMinusTenPlusThirtyThroughExistingFunnels() {
        val player = source("TvPlayerScreen.kt")
        assertTrue(player.contains("skipBy(-10L, forward = false)"))
        assertTrue(player.contains("skipBy(30L, forward = true)"))
        assertTrue(player.contains("TvMath.clampedSkipSeconds"))
        assertTrue(player.contains("vm.tvSeekTo(target)"))
        assertTrue(player.contains("vm.tvPlayPause(player.currentPosition / 1000)"))
        assertFalse(player.contains("-30"))
        // Track selection is local only.
        assertTrue(player.contains("trackSelectionParameters"))
    }

    @Test
    fun turnOnTvStartsAtSavedResumePosition() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun tvStartPositionSeconds"))
        assertTrue(vm.contains("WatchMath.resumePositionSeconds"))
        assertTrue(vm.contains("positionSeconds = tvStartPositionSeconds(item)"))
        // No wire change: turn-on still publishes through the same TvState envelope.
        assertTrue(vm.contains("Tv.buildTvStateEnvelope"))
    }
}
