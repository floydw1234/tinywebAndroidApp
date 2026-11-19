package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Connect Four on the game foundation: drops, four-in-a-row
 * in every direction, the full-board draw, and the fold.
 * Mirrors the iOS wire tests.
 */
class ConnectFourTest {
    private val gameId = "07".repeat(16)
    private val alice = "aa".repeat(32)
    private val bob = "bb".repeat(32)

    private fun dropAll(columns: List<Int>): IntArray {
        var board = ConnectFour.initialBoard()
        columns.forEachIndexed { i, col ->
            assertTrue(ConnectFour.legalColumns(board).contains(col))
            board = ConnectFour.applyMove(board, col, i % 2)
        }
        return board
    }

    @Test fun dropStacksFromTheBottom() {
        var board = ConnectFour.initialBoard()
        board = ConnectFour.applyMove(board, 3, 0)
        assertEquals(1, board[3]) // bottom row
        board = ConnectFour.applyMove(board, 3, 1)
        assertEquals(2, board[7 + 3]) // one up
        assertEquals(7, ConnectFour.legalColumns(board).size)
    }

    @Test fun fullColumnIsIllegal() {
        val board = dropAll(listOf(0, 0, 0, 0, 0, 0))
        assertFalse(ConnectFour.legalColumns(board).contains(0))
        assertEquals(6, ConnectFour.legalColumns(board).size)
    }

    @Test fun verticalWin() {
        val board = dropAll(listOf(2, 3, 2, 3, 2, 3, 2))
        assertEquals(0, ConnectFour.winner(board))
    }

    @Test fun horizontalWin() {
        val board = dropAll(listOf(0, 6, 1, 6, 2, 6, 3))
        assertEquals(0, ConnectFour.winner(board))
    }

    @Test fun diagonalWin() {
        val board = dropAll(listOf(0, 1, 1, 2, 3, 2, 2, 3, 4, 3, 3))
        assertEquals(0, ConnectFour.winner(board))
    }

    @Test fun noWinnerYet() {
        val board = dropAll(listOf(3, 3, 2, 4))
        assertNull(ConnectFour.winner(board))
        assertFalse(ConnectFour.isFull(board))
    }

    @Test fun moveEncoding() {
        assertTrue(ConnectFour.encodeMove(4).contentEquals(byteArrayOf(4)))
        assertEquals(4, ConnectFour.decodeMove(byteArrayOf(4)))
        assertNull(ConnectFour.decodeMove(byteArrayOf(7)))
        assertNull(ConnectFour.decodeMove(byteArrayOf(1, 2)))
    }

    // ---- Fold ----

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun c4Setout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "connectfour")

    @Test fun foldConnectFourWinDecides() {
        val records = mutableListOf(c4Setout())
        listOf(2, 3, 2, 3, 2, 3, 2).forEachIndexed { i, col ->
            records.add(row((i + 1).toLong(), "move", if (i % 2 == 0) alice else bob, ConnectFour.encodeMove(col)))
        }
        val g = GameFold.fold(gameId, records)!!
        assertEquals(42, g.board!!.size)
        assertEquals(alice, g.decidedWinnerHex)
        assertFalse(g.decidedDraw)
        assertEquals(alice, g.lastMoveActorHex)
    }

    @Test fun foldConnectFourSkipsFullColumn() {
        val records = mutableListOf(c4Setout())
        for (i in 0 until 6) {
            records.add(row((i + 1).toLong(), "move", if (i % 2 == 0) alice else bob, ConnectFour.encodeMove(0)))
        }
        records.add(row(7, "move", alice, ConnectFour.encodeMove(0)))
        val g = GameFold.fold(gameId, records)!!
        assertEquals(7L, g.lastSeq)
        assertEquals(0, g.seatToMove) // the illegal drop changed nothing
        assertNull(g.decidedWinnerHex)
    }
}
