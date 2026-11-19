package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GameFold: a chain replays into board state; illegal or
 * out-of-turn moves are skipped, a seq gap stops the fold,
 * and resign/finish close the game.
 */
class GameFoldTest {
    private val gameId = "07".repeat(16)
    private val alice = "aa".repeat(32)
    private val bob = "bb".repeat(32)

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun setout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "checkers")

    @Test fun replaysMovesAndResign() {
        val records = listOf(
            setout(),
            row(1, "move", alice, Checkers.encodeMove(listOf(21, 17))),
            row(2, "move", bob, Checkers.encodeMove(listOf(10, 14))),
            row(3, "resign", alice),
        )
        val game = GameFold.fold(gameId, records)!!
        assertEquals("checkers", game.gameKind)
        assertEquals(listOf(alice, bob), game.players)
        assertEquals(3L, game.lastSeq)
        assertTrue(game.finished)
        assertEquals(bob, game.winnerHex)
        val board = game.board!!
        assertEquals(Checkers.SEAT0_MAN, board[17])
        assertEquals(Checkers.EMPTY, board[21])
        assertEquals(Checkers.SEAT1_MAN, board[14])
        assertEquals(Checkers.EMPTY, board[10])
    }

    @Test fun illegalAndOutOfTurnMovesAreSkipped() {
        val records = listOf(
            setout(),
            row(1, "move", bob, Checkers.encodeMove(listOf(10, 14))),   // bob moves on alice's turn
            row(2, "move", alice, Checkers.encodeMove(listOf(21, 13))), // not a legal checkers move
            row(3, "move", alice, Checkers.encodeMove(listOf(21, 17))), // legal
        )
        val game = GameFold.fold(gameId, records)!!
        assertFalse(game.finished)
        assertEquals(3L, game.lastSeq)
        assertEquals(1, game.seatToMove)
        assertEquals(Checkers.SEAT0_MAN, game.board!![17])
        assertEquals(Checkers.SEAT1_MAN, game.board!![10])
    }

    @Test fun gapStopsTheFold() {
        val records = listOf(
            setout(),
            row(1, "move", alice, Checkers.encodeMove(listOf(21, 17))),
            row(3, "move", alice, Checkers.encodeMove(listOf(21, 16))),
        )
        val game = GameFold.fold(gameId, records)!!
        assertTrue(game.gap)
        assertEquals(1L, game.lastSeq)
    }

    @Test fun finishCarriesTheWinnerOrADraw() {
        val winRecords = listOf(
            setout(),
            row(1, "finish", bob, Hex.decode(alice)),
        )
        val win = GameFold.fold(gameId, winRecords)!!
        assertTrue(win.finished)
        assertEquals(alice, win.winnerHex)

        val drawRecords = listOf(setout(), row(1, "finish", bob))
        val draw = GameFold.fold(gameId, drawRecords)!!
        assertTrue(draw.finished)
        assertNull(draw.winnerHex)
    }

    @Test fun noSetoutNoGame() {
        assertNull(GameFold.fold(gameId, listOf(row(1, "move", alice, Checkers.encodeMove(listOf(21, 17))))))
        assertEquals(1, GameFold.foldAll(listOf(setout(), row(1, "move", alice, Checkers.encodeMove(listOf(21, 17))))).size)
    }
}
