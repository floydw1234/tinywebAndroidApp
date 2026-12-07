package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Test

/** Watch player slice 1: skip clamping (TvMath) and the TV-start resume choice (WatchMath). */
class WatchPlayerWireTest {

    @Test
    fun skipClampingDouble() {
        assertEquals(90.0, TvMath.clampedSkip(100.0, -10.0, 3600.0), 0.0)
        assertEquals(130.0, TvMath.clampedSkip(100.0, 30.0, 3600.0), 0.0)
        assertEquals(0.0, TvMath.clampedSkip(5.0, -10.0, 3600.0), 0.0)
        assertEquals(3600.0, TvMath.clampedSkip(3590.0, 30.0, 3600.0), 0.0)
        assertEquals(3600.0, TvMath.clampedSkip(3600.0, 30.0, 3600.0), 0.0)
        // Unknown runtime clamps only at 0.
        assertEquals(0.0, TvMath.clampedSkip(5.0, -10.0, 0.0), 0.0)
        assertEquals(35.0, TvMath.clampedSkip(5.0, 30.0, 0.0), 0.0)
        assertEquals(0.0, TvMath.clampedSkip(Double.NaN, 30.0, 3600.0), 0.0)
    }

    @Test
    fun skipClampingSeconds() {
        assertEquals(90L, TvMath.clampedSkipSeconds(100, -10, 3600))
        assertEquals(130L, TvMath.clampedSkipSeconds(100, 30, 3600))
        assertEquals(0L, TvMath.clampedSkipSeconds(5, -10, 3600))
        assertEquals(3600L, TvMath.clampedSkipSeconds(3595, 30, 3600))
        assertEquals(0L, TvMath.clampedSkipSeconds(5, -10, 0))
        assertEquals(35L, TvMath.clampedSkipSeconds(5, 30, 0))
    }

    private fun row(position: Long, watched: Boolean = false) =
        WatchProgressRow("aa", "me", position, watched, 99L)

    @Test
    fun resumeChoiceMirrorsSavedPositionRule() {
        assertEquals(0L, WatchMath.resumePositionSeconds(null, 3600))
        assertEquals(0L, WatchMath.resumePositionSeconds(row(0), 3600))
        // Under 10s in is treated as not started.
        assertEquals(0L, WatchMath.resumePositionSeconds(row(9), 3600))
        assertEquals(300L, WatchMath.resumePositionSeconds(row(300), 3600))
        // Watched rows and positions at/past the 90% watched threshold start at 0.
        assertEquals(0L, WatchMath.resumePositionSeconds(row(300, watched = true), 3600))
        assertEquals(0L, WatchMath.resumePositionSeconds(row(3240), 3600))
        assertEquals(0L, WatchMath.resumePositionSeconds(row(3600), 3600))
        // Unknown runtime: a valid saved position still resumes.
        assertEquals(300L, WatchMath.resumePositionSeconds(row(300), 0))
    }
}
