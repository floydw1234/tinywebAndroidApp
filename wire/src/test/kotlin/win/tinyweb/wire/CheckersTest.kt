package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checkers rules: geometry, the seven opening moves, forced
 * captures, multi-jumps, crowning (including the turn ending
 * when a man crowns mid-jump), king movement, and wins.
 * Boards are built with squareAt(row, col) so the geometry
 * under test is the geometry the tests describe.
 */
class CheckersTest {

    private fun sq(row: Int, col: Int): Int {
        val s = Checkers.squareAt(row, col)
        assertTrue("($row,$col) should be a dark square", s >= 0)
        return s
    }

    private fun boardOf(vararg pieces: Triple<Int, Int, Int>): IntArray {
        val board = IntArray(32) { Checkers.EMPTY }
        for ((row, col, piece) in pieces) board[sq(row, col)] = piece
        return board
    }

    @Test fun geometryRoundTrips() {
        for (s in 0..31) {
            assertEquals(s, Checkers.squareAt(Checkers.rowOf(s), Checkers.colOf(s)))
        }
        assertEquals(-1, Checkers.squareAt(0, 0))
        assertEquals(0, Checkers.squareAt(0, 1))
        assertEquals(4, Checkers.squareAt(1, 0))
        assertEquals(31, Checkers.squareAt(7, 6))
    }

    @Test fun openingHasSevenMovesPerSide() {
        val board = Checkers.initialBoard()
        assertEquals(12, board.count { it == Checkers.SEAT0_MAN })
        assertEquals(12, board.count { it == Checkers.SEAT1_MAN })
        assertEquals(7, Checkers.legalMoves(board, 0).size)
        assertEquals(7, Checkers.legalMoves(board, 1).size)
        assertNull(Checkers.winner(board, 0))
    }

    @Test fun capturesAreForced() {
        val board = boardOf(
            Triple(5, 2, Checkers.SEAT0_MAN),
            Triple(4, 3, Checkers.SEAT1_MAN),
            Triple(6, 7, Checkers.SEAT0_MAN),
        )
        val moves = Checkers.legalMoves(board, 0)
        assertEquals(listOf(listOf(sq(5, 2), sq(3, 4))), moves)
    }

    @Test fun multiJumpIsOneMove() {
        val board = boardOf(
            Triple(6, 1, Checkers.SEAT0_MAN),
            Triple(5, 2, Checkers.SEAT1_MAN),
            Triple(3, 4, Checkers.SEAT1_MAN),
        )
        val moves = Checkers.legalMoves(board, 0)
        assertEquals(listOf(listOf(sq(6, 1), sq(4, 3), sq(2, 5))), moves)
        val after = Checkers.applyMove(board, moves[0])
        assertEquals(Checkers.SEAT0_MAN, after[sq(2, 5)])
        assertEquals(Checkers.EMPTY, after[sq(5, 2)])
        assertEquals(Checkers.EMPTY, after[sq(3, 4)])
        assertEquals(0, Checkers.winner(after, 1))
    }

    @Test fun crowningEndsTheTurnMidJump() {
        val board = boardOf(
            Triple(2, 1, Checkers.SEAT0_MAN),
            Triple(1, 2, Checkers.SEAT1_MAN),
            Triple(1, 4, Checkers.SEAT1_MAN),
        )
        val moves = Checkers.legalMoves(board, 0)
        // The jump to the king row is the whole move, even
        // though the new king could jump back over (1,4).
        assertEquals(listOf(listOf(sq(2, 1), sq(0, 3))), moves)
        val after = Checkers.applyMove(board, moves[0])
        assertEquals(Checkers.SEAT0_KING, after[sq(0, 3)])
        assertEquals(Checkers.SEAT1_MAN, after[sq(1, 4)])
    }

    @Test fun quietCrowningAndKingFreedom() {
        val board = boardOf(Triple(1, 0, Checkers.SEAT0_MAN), Triple(6, 5, Checkers.SEAT1_MAN))
        val after = Checkers.applyMove(board, listOf(sq(1, 0), sq(0, 1)))
        assertEquals(Checkers.SEAT0_KING, after[sq(0, 1)])

        val kingBoard = boardOf(Triple(4, 3, Checkers.SEAT0_KING), Triple(0, 7, Checkers.SEAT1_MAN))
        val moves = Checkers.legalMoves(kingBoard, 0)
        assertEquals(4, moves.size)
        assertTrue(moves.contains(listOf(sq(4, 3), sq(5, 2))))
        assertTrue(moves.contains(listOf(sq(4, 3), sq(3, 4))))
    }

    @Test fun blockedSideLoses() {
        val board = boardOf(
            Triple(0, 1, Checkers.SEAT1_MAN),
            Triple(1, 0, Checkers.SEAT0_MAN),
            Triple(1, 2, Checkers.SEAT0_MAN),
            Triple(2, 3, Checkers.SEAT0_MAN),
        )
        assertEquals(0, Checkers.winner(board, 1))
        assertNull(Checkers.winner(board, 0))
    }

    @Test fun moveEncodingRoundTrips() {
        val path = listOf(25, 18, 11)
        assertEquals(path, Checkers.decodeMove(Checkers.encodeMove(path)))
    }
}
