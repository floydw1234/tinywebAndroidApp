package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class K8WireTest {

    // Playing from position 100 stamped at t=1000 with runtime 160:
    // endTime = 1000 + (160 - 100) = 1060, auto-off deadline = 1120.
    private fun row(status: String = "playing", pos: Long = 100, stamped: Long = 1000) =
        TvStateRow("aa", status, pos, stamped, "mm", "dd", "ss", stamped, "mm", "dd")

    @Test fun standingByDetectionAtBeforeAndPastEnd() {
        val r = row()
        assertFalse(TvMath.isStandingBy(r, 160, 1000)) // live 100 < 160
        assertFalse(TvMath.isStandingBy(r, 160, 1059)) // live 159, one second short
        assertTrue(TvMath.isStandingBy(r, 160, 1060))  // live 160 == runtime: at the end
        assertTrue(TvMath.isStandingBy(r, 160, 1061))  // just past
        assertTrue(TvMath.isStandingBy(r, 160, 5000))  // long past: still standing by until off
    }

    @Test fun standingByRequiresPlayingAndKnownRuntime() {
        assertFalse(TvMath.isStandingBy(row(status = "paused"), 160, 5000))
        assertFalse(TvMath.isStandingBy(row(status = "off"), 160, 5000))
        assertFalse(TvMath.isStandingBy(row(), 0, 5000))   // unknown runtime never stands by
        assertFalse(TvMath.isStandingBy(row(), -5, 5000))
    }

    @Test fun displayPositionClampsAtRuntime() {
        val r = row()
        assertEquals(100L, TvMath.displayPositionSeconds(r, 160, 1000))
        assertEquals(159L, TvMath.displayPositionSeconds(r, 160, 1059))
        assertEquals(160L, TvMath.displayPositionSeconds(r, 160, 1060))
        assertEquals(160L, TvMath.displayPositionSeconds(r, 160, 5000)) // timer stops at the end
        // Unknown runtime: live position passes through unclamped.
        assertEquals(4100L, TvMath.displayPositionSeconds(r, 0, 5000))
        // Paused stays at its position (already under runtime); a paused
        // position past the runtime also clamps for display.
        assertEquals(100L, TvMath.displayPositionSeconds(row(status = "paused"), 160, 5000))
        assertEquals(160L, TvMath.displayPositionSeconds(row(status = "paused", pos = 200), 160, 5000))
    }

    @Test fun autoOffDeadlineIsEndTimePlusSixty() {
        val r = row()
        assertEquals(1060L, TvMath.endTimeSeconds(r, 160))
        assertEquals(1120L, TvMath.autoOffDeadlineSeconds(r, 160))
        assertEquals(60L, TvMath.STANDBY_AUTO_OFF_SECONDS)
        assertEquals(TvMath.endTimeSeconds(r, 160)!! + TvMath.STANDBY_AUTO_OFF_SECONDS,
            TvMath.autoOffDeadlineSeconds(r, 160))
        // No deadline when not playing or runtime unknown.
        assertNull(TvMath.endTimeSeconds(row(status = "paused"), 160))
        assertNull(TvMath.autoOffDeadlineSeconds(row(status = "paused"), 160))
        assertNull(TvMath.endTimeSeconds(r, 0))
        assertNull(TvMath.autoOffDeadlineSeconds(r, 0))
    }

    @Test fun alreadyExpiredDeadlineIsInThePast() {
        // Position already past the runtime when stamped: the end (and
        // the deadline) have already passed, so the holder must turn
        // the TV off immediately on observing this state.
        val r = row(pos = 200, stamped = 1000) // stamped position already past runtime
        assertTrue(TvMath.isStandingBy(r, 160, 1000))
        assertEquals(1000L, TvMath.endTimeSeconds(r, 160))       // end is stamped_at when position >= runtime
        assertEquals(1060L, TvMath.autoOffDeadlineSeconds(r, 160))
        assertTrue(TvMath.autoOffDeadlineSeconds(r, 160)!! <= 1000L + TvMath.STANDBY_AUTO_OFF_SECONDS + 20L)
        // A state observed long after its deadline: deadline stays fixed.
        val late = row()
        assertEquals(1120L, TvMath.autoOffDeadlineSeconds(late, 160))
        assertTrue(TvMath.autoOffDeadlineSeconds(late, 160)!! < 5000L)
    }

    @Test fun notStandingByWhenPositionBackUnderRuntime() {
        // Seek back: a fresh stamp under the runtime cancels standby.
        val seekedBack = row(pos = 10, stamped = 2000)
        assertFalse(TvMath.isStandingBy(seekedBack, 160, 2000))
        assertFalse(TvMath.isStandingBy(seekedBack, 160, 2050)) // live 60 < 160
        assertEquals(60L, TvMath.displayPositionSeconds(seekedBack, 160, 2050))
        assertEquals(2150L, TvMath.endTimeSeconds(seekedBack, 160)) // new end from the new stamp
        // Replay from the start behaves the same.
        val replay = row(pos = 0, stamped = 3000)
        assertFalse(TvMath.isStandingBy(replay, 160, 3000))
        // The same state one second before a seek-back stamp still stood by.
        assertTrue(TvMath.isStandingBy(row(), 160, 1999))
    }

    @Test fun tvStateOverloadsAgreeWithRow() {
        val s = TvState(
            itemId = ByteArray(16) { 1 }, status = "playing", positionSeconds = 100, stampedAt = 1000,
            sessionId = ByteArray(16) { 2 }, updatedAt = 1000,
        )
        assertFalse(TvMath.isStandingBy(s, 160, 1059))
        assertTrue(TvMath.isStandingBy(s, 160, 1060))
        assertEquals(160L, TvMath.displayPositionSeconds(s, 160, 5000))
        assertEquals(1060L, TvMath.endTimeSeconds(s, 160))
        assertEquals(1120L, TvMath.autoOffDeadlineSeconds(s, 160))
        assertFalse(TvMath.isStandingBy(s.copy(status = "paused"), 160, 5000))
    }
}
