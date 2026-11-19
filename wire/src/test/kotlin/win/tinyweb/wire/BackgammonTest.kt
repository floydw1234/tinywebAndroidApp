package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backgammon on the game foundation: derived dice, the
 * opening, blocked points, hits, the bar, bearing off, and
 * the fold. Mirrors the iOS wire tests.
 */
class BackgammonTest {
    private val gameIdBytes = ByteArray(16) { it.toByte() }
    private val gameId = Hex.encode(gameIdBytes)
    private val alice = "aa".repeat(32)
    private val bob = "bb".repeat(32)

    private fun custom(
        points: IntArray, bar: List<Int> = listOf(0, 0), off: List<Int> = listOf(0, 0),
        diceIndex: Int = 40, remaining: List<Int>, seatToMove: Int = 0,
    ) = BackgammonState(gameIdBytes, points, bar, off, diceIndex, remaining, seatToMove)

    private fun emptyPoints() = IntArray(24)

    @Test fun diceArePinnedAcrossPlatforms() {
        // Reference vector for game id 0..15 — iOS must roll
        // the identical stream.
        assertEquals(
            listOf(2, 4, 6, 5, 2, 5, 4, 6, 1, 2),
            (0 until 10).map { Backgammon.die(gameIdBytes, it) },
        )
    }

    @Test fun initialState() {
        val s = Backgammon.initialState(gameIdBytes)
        assertEquals(2, s.points[23])
        assertEquals(5, s.points[12])
        assertEquals(3, s.points[7])
        assertEquals(5, s.points[5])
        assertEquals(-2, s.points[0])
        assertEquals(-5, s.points[11])
        assertEquals(-3, s.points[16])
        assertEquals(-5, s.points[18])
        assertEquals(15, s.points.sumOf { maxOf(it, 0) })
        assertEquals(15, s.points.sumOf { maxOf(-it, 0) })
        assertEquals(0, s.seatToMove)
        assertEquals(listOf(2, 4), s.remaining) // pinned dice 0,1
        assertEquals(2, s.diceIndex)
    }

    @Test fun openingMovesAndTurnHandover() {
        var s = Backgammon.initialState(gameIdBytes)
        val legal = Backgammon.legalMoves(s)
        assertTrue(legal.contains(Backgammon.Move(23, 21)))
        assertTrue(legal.contains(Backgammon.Move(5, 1)))
        assertFalse(legal.contains(Backgammon.Move(0, 2))) // seat 1's checkers
        s = Backgammon.apply(s, Backgammon.Move(23, 21))!!
        assertEquals(1, s.points[23])
        assertEquals(1, s.points[21])
        assertEquals(listOf(4), s.remaining)
        assertEquals(0, s.seatToMove)
        s = Backgammon.apply(s, Backgammon.Move(12, 8))!!
        assertEquals(1, s.seatToMove)
        // Handover draws the next pair at once: pinned
        // dice 2,3 are 6 and 5.
        assertEquals(listOf(6, 5), s.remaining)
        assertEquals(4, s.diceIndex)
    }

    @Test fun blockedPointIsIllegal() {
        val points = emptyPoints()
        points[10] = 1 // seat 0
        points[8] = -2 // seat 1 block
        val s = custom(points, remaining = listOf(2))
        assertFalse(Backgammon.legalMoves(s).contains(Backgammon.Move(10, 8)))
        assertNull(Backgammon.apply(s, Backgammon.Move(10, 8)))
    }

    @Test fun hittingABlotSendsItToTheBar() {
        val points = emptyPoints()
        points[10] = 1
        points[8] = -1 // a blot
        var s = custom(points, remaining = listOf(2))
        s = Backgammon.apply(s, Backgammon.Move(10, 8))!!
        assertEquals(1, s.points[8])
        assertEquals(1, s.bar[1])
    }

    @Test fun barCheckersEnterFirst() {
        val points = emptyPoints()
        points[10] = 3 // seat 0 checkers elsewhere
        points[21] = -2 // entry point for a 3 is blocked
        var s = custom(points, bar = listOf(1, 0), remaining = listOf(3, 5))
        // Only bar moves, and only the 5 (to 19) can land.
        assertEquals(listOf(Backgammon.Move(24, 19)), Backgammon.legalMoves(s))
        s = Backgammon.apply(s, Backgammon.Move(24, 19))!!
        assertEquals(0, s.bar[0])
        assertEquals(1, s.points[19])
        assertEquals(listOf(3), s.remaining)
        assertTrue(Backgammon.canMove(s))
    }

    @Test fun bearingOffExactAndOversize() {
        val points = emptyPoints()
        points[2] = 1
        points[0] = 1
        // Exact: the 3 bears off the checker on 2.
        var s = custom(points, off = listOf(13, 0), remaining = listOf(3))
        assertTrue(Backgammon.legalMoves(s).contains(Backgammon.Move(2, 25)))
        // Oversize may not skip the farther checker on 2.
        assertFalse(Backgammon.legalMoves(s).contains(Backgammon.Move(0, 25)))
        // Once 2 is empty, the 3 bears off from 0.
        val points2 = emptyPoints()
        points2[0] = 1
        s = custom(points2, off = listOf(14, 0), remaining = listOf(3))
        assertTrue(Backgammon.legalMoves(s).contains(Backgammon.Move(0, 25)))
        val after = Backgammon.apply(s, Backgammon.Move(0, 25))!!
        assertEquals(15, after.off[0])
        assertEquals(0, Backgammon.winner(after))
    }

    @Test fun bearingOffNeedsEveryoneHome() {
        val points = emptyPoints()
        points[2] = 1
        points[9] = 1 // still outside the home board
        val s = custom(points, off = listOf(13, 0), remaining = listOf(3))
        assertFalse(Backgammon.legalMoves(s).contains(Backgammon.Move(2, 25)))
    }

    @Test fun endTurnOnlyWhenStuck() {
        val points = emptyPoints()
        points[10] = 1
        points[4] = -2 // 6 away, blocked
        var s = custom(points, diceIndex = 2, remaining = listOf(6))
        assertFalse(Backgammon.canMove(s))
        val next = Backgammon.endTurn(s)!!
        assertEquals(1, next.seatToMove)
        assertEquals(listOf(6, 5), next.remaining) // pinned dice 2,3
        // And while a move exists, ending is refused.
        s = Backgammon.initialState(gameIdBytes)
        assertNull(Backgammon.endTurn(s))
    }

    @Test fun doublesPlayFour() {
        val points = emptyPoints()
        points[10] = 2
        val s = custom(points, remaining = listOf(3, 3, 3, 3))
        assertEquals(listOf(Backgammon.Move(10, 7)), Backgammon.legalMoves(s))
        val after = Backgammon.apply(s, Backgammon.Move(10, 7))!!
        assertEquals(listOf(3, 3, 3), after.remaining)
    }

    @Test fun moveEncoding() {
        assertTrue(Backgammon.encodeMove(Backgammon.Move(24, 19)).contentEquals(byteArrayOf(24, 19)))
        assertEquals(Backgammon.Move(24, 19), Backgammon.decodeMove(byteArrayOf(24, 19)))
        assertEquals(Backgammon.Move(3, 25), Backgammon.decodeMove(byteArrayOf(3, 25)))
        assertNull(Backgammon.decodeMove(byteArrayOf(25, 3)))
        assertNull(Backgammon.decodeMove(byteArrayOf(3, 24)))
        assertNull(Backgammon.decodeMove(byteArrayOf(1, 2, 3)))
        assertTrue(Backgammon.isEndTurn(Backgammon.encodeEndTurn()))
        assertFalse(Backgammon.isEndTurn(byteArrayOf(255.toByte(), 0)))
    }

    // ---- Fold ----

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun bgSetout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "backgammon")

    @Test fun foldSetoutAndOpeningMove() {
        val g = GameFold.fold(
            gameId,
            listOf(
                bgSetout(),
                row(1, "move", alice, Backgammon.encodeMove(Backgammon.Move(23, 21))),
            ),
        )!!
        assertEquals(1, g.backgammon!!.points[21])
        assertEquals(listOf(4), g.backgammon!!.remaining)
        assertEquals(0, g.seatToMove)
        assertEquals(alice, g.lastMoveActorHex)
    }

    @Test fun foldRefusesEarlyEndTurn() {
        val g = GameFold.fold(
            gameId,
            listOf(
                bgSetout(),
                row(1, "move", alice, Backgammon.encodeEndTurn()),
            ),
        )!!
        assertEquals(0, g.seatToMove) // moves remained, so the turn stayed
        assertEquals(listOf(2, 4), g.backgammon!!.remaining)
    }
}
