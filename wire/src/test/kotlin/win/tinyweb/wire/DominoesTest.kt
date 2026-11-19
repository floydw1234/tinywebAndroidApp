package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dominoes on the game foundation: the derived deal, chain
 * play, draws and passes, blocked games, and the fold.
 * Mirrors the iOS wire tests.
 */
class DominoesTest {
    private val gameIdBytes = ByteArray(16) { it.toByte() }
    private val gameId = Hex.encode(gameIdBytes)
    private val alice = "aa".repeat(32)
    private val bob = "bb".repeat(32)

    @Test fun faces() {
        assertEquals(0 to 0, Dominoes.faces(0))
        assertEquals(1 to 1, Dominoes.faces(2))
        assertEquals(6 to 6, Dominoes.faces(27))
        assertEquals(12, Dominoes.pipTotal(27))
    }

    @Test fun dealIsDeterministicAndComplete() {
        val a = Dominoes.deal(gameIdBytes)
        val b = Dominoes.deal(gameIdBytes)
        assertEquals(a.hand0, b.hand0)
        assertEquals(a.hand1, b.hand1)
        assertEquals(a.boneyard, b.boneyard)
        // Pinned cross-platform vector (game id 0..15): the
        // iOS module must deal the identical hands.
        assertEquals(listOf(3, 18, 24, 4, 15, 19, 22), a.hand0)
        assertEquals(listOf(16, 20, 10, 0, 25, 6, 9), a.hand1)
        assertEquals(listOf(1, 14, 27, 8, 23, 26, 17, 11, 2, 13, 5, 7, 12, 21), a.boneyard)
        assertEquals(7, a.hand0.size)
        assertEquals(7, a.hand1.size)
        assertEquals(14, a.boneyard.size)
        assertEquals((0 until 28).toList(), (a.hand0 + a.hand1 + a.boneyard).sorted())
        val other = Dominoes.deal(ByteArray(16) { (it + 16).toByte() })
        assertFalse(a.hand0 + a.hand1 + a.boneyard == other.hand0 + other.hand1 + other.boneyard)
    }

    @Test fun moveEncoding() {
        assertTrue(Dominoes.encodeMove(Dominoes.Move(5, 1)).contentEquals(byteArrayOf(5, 1)))
        assertEquals(Dominoes.Move(5, 1), Dominoes.decodeMove(byteArrayOf(5, 1)))
        assertEquals(Dominoes.Move(28), Dominoes.decodeMove(byteArrayOf(28)))
        assertEquals(Dominoes.Move(29), Dominoes.decodeMove(byteArrayOf(29)))
        assertNull(Dominoes.decodeMove(byteArrayOf(28, 0)))
        assertNull(Dominoes.decodeMove(byteArrayOf(30)))
        assertNull(Dominoes.decodeMove(byteArrayOf(5, 2)))
        assertNull(Dominoes.decodeMove(ByteArray(0)))
    }

    // Tile ids used below: 0=(0,0) 3=(0,2) 6=(0,3) 15=(0,5)
    // 17=(2,5) 20=(5,5) 27=(6,6).
    private fun state(
        hand0: List<Int>, hand1: List<Int>,
        boneyard: List<Int> = emptyList(),
        chain: List<Pair<Int, Int>> = emptyList(),
        passes: Int = 0,
    ) = DominoState(listOf(hand0, hand1), boneyard, chain, passes)

    @Test fun leadAndMatchBothEnds() {
        var s = state(listOf(15, 0), listOf(17, 27))
        assertTrue(s.isLegal(Dominoes.Move(15), 0))
        s = s.applying(Dominoes.Move(15), 0)
        assertEquals(listOf(0 to 5), s.chain)
        assertEquals(0, s.leftOpen)
        assertEquals(5, s.rightOpen)
        assertTrue(s.isLegal(Dominoes.Move(17, 1), 1))
        s = s.applying(Dominoes.Move(17, 1), 1)
        assertEquals(listOf(0 to 5, 5 to 2), s.chain)
        assertEquals(2, s.rightOpen)
        assertFalse(s.isLegal(Dominoes.Move(27, 0), 1))
        assertFalse(s.isLegal(Dominoes.Move(27, 1), 1))
    }

    @Test fun leftEndOrientation() {
        var s = state(listOf(6), listOf(27), chain = listOf(0 to 5, 5 to 2))
        assertTrue(s.isLegal(Dominoes.Move(6, 0), 0))
        s = s.applying(Dominoes.Move(6, 0), 0)
        assertEquals(listOf(3 to 0, 0 to 5, 5 to 2), s.chain)
        assertEquals(3, s.leftOpen)
    }

    @Test fun drawOnlyWhenStuckAndKeepsTheTurn() {
        var s = state(listOf(27), listOf(0), boneyard = listOf(3, 8), chain = listOf(0 to 5, 5 to 2))
        assertTrue(s.isLegal(Dominoes.Move(Dominoes.DRAW_ACTION), 0))
        assertFalse(s.isLegal(Dominoes.Move(Dominoes.PASS_ACTION), 0))
        s = s.applying(Dominoes.Move(Dominoes.DRAW_ACTION), 0)
        assertEquals(listOf(27, 3), s.hands[0])
        assertEquals(listOf(8), s.boneyard)
        assertFalse(s.isLegal(Dominoes.Move(Dominoes.DRAW_ACTION), 0))
        assertTrue(s.isLegal(Dominoes.Move(3, 0), 0))
    }

    @Test fun passAndBlockedGame() {
        var s = state(listOf(27), listOf(20), chain = listOf(0 to 5, 5 to 2))
        assertTrue(s.isLegal(Dominoes.Move(Dominoes.PASS_ACTION), 0))
        s = s.applying(Dominoes.Move(Dominoes.PASS_ACTION), 0)
        assertEquals(1, s.passes)
        assertFalse(s.isDecided)
        assertTrue(s.isLegal(Dominoes.Move(Dominoes.PASS_ACTION), 1))
        s = s.applying(Dominoes.Move(Dominoes.PASS_ACTION), 1)
        assertTrue(s.isDecided)
        // (5,5) = 10 pips beats (6,6) = 12 pips: seat 1 wins.
        assertEquals(1, s.blockedWinner())
        assertFalse(s.isBlockedDraw)
    }

    @Test fun blockedDrawOnEqualPips() {
        val s = state(listOf(20), listOf(20), chain = listOf(0 to 5), passes = 2)
        assertNull(s.blockedWinner())
        assertTrue(s.isBlockedDraw)
    }

    @Test fun emptyingTheHandWins() {
        var s = state(listOf(15), listOf(17, 27))
        s = s.applying(Dominoes.Move(15), 0)
        assertEquals(0, s.emptiedWinner)
        assertTrue(s.isDecided)
        assertFalse(s.isLegal(Dominoes.Move(17, 1), 1))
    }

    // ---- Fold ----

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun domSetout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "dominoes")

    @Test fun foldSetoutDealsFromTheGameId() {
        val g = GameFold.fold(gameId, listOf(domSetout()))!!
        val deal = Dominoes.deal(gameIdBytes)
        assertEquals(deal.hand0, g.domino!!.hands[0])
        assertEquals(deal.hand1, g.domino!!.hands[1])
        assertEquals(deal.boneyard, g.domino!!.boneyard)
        assertEquals(0, g.seatToMove)
        assertNull(g.board)
        assertNull(g.chess)
    }

    @Test fun foldPlaysTheLeadersFirstTile() {
        val deal = Dominoes.deal(gameIdBytes)
        val first = deal.hand0[0]
        val g = GameFold.fold(
            gameId,
            listOf(
                domSetout(),
                row(1, "move", alice, Dominoes.encodeMove(Dominoes.Move(first))),
            ),
        )!!
        assertEquals(1, g.domino!!.chain.size)
        assertEquals(6, g.domino!!.hands[0].size)
        assertEquals(1, g.seatToMove)
        assertEquals(alice, g.lastMoveActorHex)
    }

    @Test fun foldSkipsATileNotInHand() {
        val deal = Dominoes.deal(gameIdBytes)
        val notMine = deal.hand1[0]
        val g = GameFold.fold(
            gameId,
            listOf(
                domSetout(),
                row(1, "move", alice, Dominoes.encodeMove(Dominoes.Move(notMine))),
            ),
        )!!
        assertEquals(0, g.domino!!.chain.size)
        assertEquals(0, g.seatToMove)
        assertEquals(1L, g.lastSeq)
    }
}
