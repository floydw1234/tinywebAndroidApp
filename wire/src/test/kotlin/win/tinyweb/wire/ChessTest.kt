package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chess on the game foundation: full legal move generation,
 * the special moves, the draw rules, and the fold deciding
 * games from their signed chains. Mirrors the iOS wire tests
 * move for move.
 */
class ChessTest {
    private val gameId = "07".repeat(16)
    private val alice = "aa".repeat(32)
    private val bob = "bb".repeat(32)

    private fun play(state: ChessState, from: Int, to: Int, promo: Int = 0): ChessState {
        val move = Chess.Move(from, to, promo)
        assertTrue("expected $from->$to promo $promo to be legal",
            Chess.legalMoves(state).contains(move))
        return Chess.apply(state, move)
    }

    private fun bareBoard(vararg pieces: Pair<Int, Int>): IntArray {
        val b = IntArray(64)
        for ((sq, piece) in pieces) b[sq] = piece
        return b
    }

    // ---- Opening ----

    @Test fun initialPosition() {
        val s = ChessState.initial()
        assertEquals(Chess.KING, s.board[4]) // e1
        assertEquals(Chess.KING + 8, s.board[60]) // e8
        assertEquals(Chess.ROOK, s.board[0]) // a1
        assertEquals(Chess.ROOK + 8, s.board[63]) // h8
        assertEquals(15, s.castling)
        assertEquals(20, Chess.legalMoves(s).size)
    }

    @Test fun doublePushSetsEnPassant() {
        val s = play(ChessState.initial(), 12, 28) // e2-e4
        assertEquals(20, s.enPassant) // e3
        assertEquals(1, s.seatToMove)
        assertEquals(0, s.halfmove)
        assertEquals(20, Chess.legalMoves(s).size)
    }

    @Test fun foolsMateIsCheckmate() {
        var s = ChessState.initial()
        s = play(s, 13, 21) // f3
        s = play(s, 52, 36) // e5
        s = play(s, 14, 30) // g4
        s = play(s, 59, 31) // Qh4#
        assertTrue(Chess.isInCheck(s.board, 0))
        assertEquals(Chess.Outcome.Checkmate(1), Chess.outcome(s, 1))
    }

    // ---- Special moves ----

    @Test fun castlingKingside() {
        val board = bareBoard(4 to 6, 7 to 4, 60 to 14)
        val s = ChessState(board, 0, 1, -1, 0)
        val after = play(s, 4, 6) // O-O
        assertEquals(6, after.board[6]) // king g1
        assertEquals(4, after.board[5]) // rook f1
        assertEquals(0, after.board[4])
        assertEquals(0, after.board[7])
        assertEquals(0, after.castling and 1)
    }

    @Test fun castlingThroughCheckIsIllegal() {
        // Black rook on f8 covers f1, so the king may not pass.
        val board = bareBoard(4 to 6, 7 to 4, 60 to 14, 61 to 12)
        val s = ChessState(board, 0, 1, -1, 0)
        assertFalse(Chess.legalMoves(s).contains(Chess.Move(4, 6)))
    }

    @Test fun enPassantCapture() {
        // White pawn e5, Black pawn d5 (just double-pushed).
        val board = bareBoard(36 to 1, 35 to 9, 4 to 6, 60 to 14)
        val s = ChessState(board, 0, 0, 43, 0)
        val after = play(s, 36, 43) // exd6 e.p.
        assertEquals(1, after.board[43])
        assertEquals(0, after.board[36])
        assertEquals(0, after.board[35]) // the captured pawn is gone
    }

    @Test fun promotionChoices() {
        val board = bareBoard(48 to 1, 4 to 6, 60 to 14)
        val s = ChessState(board, 0, 0, -1, 0)
        val promos = Chess.legalMoves(s, 48)
        assertEquals(setOf(2, 3, 4, 5), promos.map { it.promo }.toSet())
        val after = play(s, 48, 56, Chess.QUEEN)
        assertEquals(Chess.QUEEN, after.board[56])
    }

    // ---- Draws ----

    @Test fun stalemateIsADraw() {
        // Black king a8, White queen b6, White king h1: Black to
        // move is not in check and has no square.
        val board = bareBoard(56 to 14, 41 to 5, 7 to 6)
        val s = ChessState(board, 1, 0, -1, 0)
        assertFalse(Chess.isInCheck(s.board, 1))
        assertTrue(Chess.legalMoves(s).isEmpty())
        assertEquals(Chess.Outcome.Draw, Chess.outcome(s, 1))
    }

    @Test fun insufficientMaterial() {
        val bishopOnly = bareBoard(4 to 6, 60 to 14, 2 to 3)
        val s1 = ChessState(bishopOnly, 0, 0, -1, 0)
        assertEquals(Chess.Outcome.Draw, Chess.outcome(s1, 1))

        val withQueen = bareBoard(4 to 6, 60 to 14, 3 to 5)
        val s2 = ChessState(withQueen, 0, 0, -1, 0)
        assertEquals(Chess.Outcome.Ongoing, Chess.outcome(s2, 1))
    }

    @Test fun hundredHalfmovesIsADraw() {
        val board = bareBoard(4 to 6, 60 to 14, 6 to 2)
        val s = ChessState(board, 0, 0, -1, 99)
        val after = play(s, 6, 21) // Nf3, no pawn move or capture
        assertEquals(100, after.halfmove)
        assertEquals(Chess.Outcome.Draw, Chess.outcome(after, 1))
    }

    // ---- Encoding ----

    @Test fun moveEncoding() {
        assertTrue(Chess.encodeMove(Chess.Move(12, 28)).contentEquals(byteArrayOf(12, 28)))
        assertTrue(
            Chess.encodeMove(Chess.Move(48, 56, 5)).contentEquals(byteArrayOf(48, 56, 5))
        )
        assertEquals(Chess.Move(12, 28), Chess.decodeMove(byteArrayOf(12, 28)))
        assertEquals(Chess.Move(48, 56, 5), Chess.decodeMove(byteArrayOf(48, 56, 5)))
        assertNull(Chess.decodeMove(byteArrayOf(1)))
        assertNull(Chess.decodeMove(byteArrayOf(64, 0)))
    }

    // ---- Fold ----

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun chessSetout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "chess")

    @Test fun foldChessSetoutAndMove() {
        val records = listOf(
            chessSetout(),
            row(1, "move", alice, Chess.encodeMove(Chess.Move(12, 28))), // e2-e4
        )
        val g = GameFold.fold(gameId, records)!!
        assertEquals(Chess.PAWN, g.chess!!.board[28])
        assertEquals(0, g.chess!!.board[12])
        assertEquals(20, g.chess!!.enPassant)
        assertEquals(1, g.seatToMove)
        assertEquals(alice, g.lastMoveActorHex)
        assertFalse(g.decidedDraw)
        assertNull(g.decidedWinnerHex)
    }

    @Test fun foldChessSkipsIllegalMove() {
        // e2-e5 is not a legal first move; the chain consumes it.
        val records = listOf(
            chessSetout(),
            row(1, "move", alice, Chess.encodeMove(Chess.Move(12, 36))),
        )
        val g = GameFold.fold(gameId, records)!!
        assertEquals(Chess.PAWN, g.chess!!.board[12])
        assertEquals(0, g.seatToMove)
        assertEquals(1L, g.lastSeq)
    }

    @Test fun foldChessFoolsMateDecides() {
        val records = listOf(
            chessSetout(),
            row(1, "move", alice, Chess.encodeMove(Chess.Move(13, 21))), // f3
            row(2, "move", bob, Chess.encodeMove(Chess.Move(52, 36))), // e5
            row(3, "move", alice, Chess.encodeMove(Chess.Move(14, 30))), // g4
            row(4, "move", bob, Chess.encodeMove(Chess.Move(59, 31))), // Qh4#
        )
        val g = GameFold.fold(gameId, records)!!
        assertEquals(bob, g.decidedWinnerHex)
        assertFalse(g.decidedDraw)
        assertEquals(bob, g.lastMoveActorHex)
        assertFalse(g.finished)
    }

    @Test fun foldChessThreefoldRepetitionIsADraw() {
        // Knights shuffle out and back twice: the initial
        // position occurs three times.
        val plies = listOf(
            alice to Chess.Move(6, 21), bob to Chess.Move(62, 45),
            alice to Chess.Move(21, 6), bob to Chess.Move(45, 62),
            alice to Chess.Move(6, 21), bob to Chess.Move(62, 45),
            alice to Chess.Move(21, 6), bob to Chess.Move(45, 62),
        )
        val records = mutableListOf(chessSetout())
        plies.forEachIndexed { i, (actor, move) ->
            records.add(row((i + 1).toLong(), "move", actor, Chess.encodeMove(move)))
        }
        val g = GameFold.fold(gameId, records)!!
        assertTrue(g.decidedDraw)
        assertNull(g.decidedWinnerHex)
        assertEquals(bob, g.lastMoveActorHex)
    }
}
