package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Crazy Eights: the commit-reveal deck, play rules, and a
 * full greedy game through the fold. Mirrors the iOS wire
 * tests, including the pinned deck for fixed salts.
 */
class CrazyEightsTest {
    private val p0 = ByteArray(32) { 0x11 }
    private val p1 = ByteArray(32) { 0x33 }
    private val p0Hex = Hex.encode(p0)
    private val p1Hex = Hex.encode(p1)
    private val gameIdBytes = ByteArray(16) { it.toByte() }
    private val gameId = Hex.encode(gameIdBytes)
    private val salt0 = ByteArray(32) { 0xaa.toByte() }
    private val salt1 = ByteArray(32) { 0xbb.toByte() }
    private val players = listOf(p0, p1)

    private fun dealtState(): CrazyEightsState {
        var s = CrazyEightsState()
        s = s.applyAction(
            CrazyEights.encodeCommit(CrazyEights.saltCommitment(gameIdBytes, p0, salt0)),
            0, gameIdBytes, players,
        )!!
        s = s.applyAction(
            CrazyEights.encodeCommit(CrazyEights.saltCommitment(gameIdBytes, p1, salt1)),
            1, gameIdBytes, players,
        )!!
        s = s.applyAction(CrazyEights.encodeReveal(salt0), 0, gameIdBytes, players)!!
        assertFalse(s.dealt)
        s = s.applyAction(CrazyEights.encodeReveal(salt1), 1, gameIdBytes, players)!!
        assertTrue(s.dealt)
        return s
    }

    @Test fun saltCommitmentPin() {
        assertEquals(
            "fe9aec6b6f56a72fb0e12d0b29acccaf53a394e172b9bcc4cf58bd8f3554ae3c",
            Hex.encode(CrazyEights.saltCommitment(gameIdBytes, p0, salt0)),
        )
    }

    @Test fun dealPin() {
        val s = dealtState()
        assertEquals(listOf(42, 14, 12, 19, 35, 43, 44), s.hands[0])
        assertEquals(listOf(25, 0, 34, 26, 48, 24, 1), s.hands[1])
        assertEquals(listOf(20), s.discard)
        assertEquals(37, s.stock.size)
        assertEquals(38, s.stock.first())
        assertEquals(1, s.currentSuit)
        val all = s.hands[0] + s.hands[1] + s.stock + s.discard
        assertEquals(52, all.toSet().size)
    }

    @Test fun wrongSaltIsACaughtCheat() {
        var s = CrazyEightsState()
        s = s.applyAction(
            CrazyEights.encodeCommit(CrazyEights.saltCommitment(gameIdBytes, p0, salt0)),
            0, gameIdBytes, players,
        )!!
        s = s.applyAction(
            CrazyEights.encodeReveal(ByteArray(32) { 0x99.toByte() }),
            0, gameIdBytes, players,
        )!!
        assertEquals(0, s.cheatSeat)
    }

    @Test fun playRules() {
        var s = dealtState()
        // Starter is card 20 (hearts, an 8 as printed suit).
        // Seat 0: 42 (♣4), 14 (♥2), 12 (♠K), 19 (♥7),
        // 35 (♦10), 43 (♣5), 44 (♣6). Playable: the hearts.
        assertEquals(setOf(14, 19), s.playableCards(0).toSet())
        assertNull(s.applyAction(CrazyEights.encodePlay(42, null), 0, gameIdBytes, players))
        assertNull(s.applyAction(CrazyEights.encodePlay(14, 0), 0, gameIdBytes, players))
        assertNull(s.applyAction(CrazyEights.encodeDraw(), 0, gameIdBytes, players))
        s = s.applyAction(CrazyEights.encodePlay(14, null), 0, gameIdBytes, players)!!
        assertEquals(1, s.turnSeat)
        assertEquals(1, s.currentSuit)
        assertEquals(14, s.topCard)
    }

    @Test fun eightNeedsADeclaredSuit() {
        var s = dealtState()
        s = s.copy(hands = listOf(listOf(7, 30), s.hands[1]), discard = listOf(0), currentSuit = 0, turnSeat = 0)
        assertNull(s.applyAction(CrazyEights.encodePlay(7, null), 0, gameIdBytes, players))
        s = s.applyAction(CrazyEights.encodePlay(7, 2), 0, gameIdBytes, players)!!
        assertEquals(2, s.currentSuit)
    }

    @Test fun drawKeepsTheTurnAndPassNeedsEmptyStock() {
        var s = dealtState()
        s = s.copy(hands = listOf(listOf(42), s.hands[1]), stock = listOf(22, 10), turnSeat = 0)
        assertTrue(s.playableCards(0).isEmpty())
        assertNull(s.applyAction(CrazyEights.encodePass(), 0, gameIdBytes, players))
        s = s.applyAction(CrazyEights.encodeDraw(), 0, gameIdBytes, players)!!
        assertEquals(0, s.turnSeat)
        assertEquals(listOf(42, 22), s.hands[0])
        // 22 is ♥10 — playable now, so another draw is refused.
        assertNull(s.applyAction(CrazyEights.encodeDraw(), 0, gameIdBytes, players))
    }

    @Test fun anEmptyStockIsRefilledFromThePileUnderTheTopCard() {
        var s = dealtState()
        // ♣4 in hand, nothing in the stock, ♥8 on top of three older cards.
        s = s.copy(hands = listOf(listOf(42), s.hands[1]), stock = emptyList(), discard = listOf(3, 16, 29, 20), turnSeat = 0)
        assertTrue(s.canDraw)
        s = s.applyAction(CrazyEights.encodeDraw(), 0, gameIdBytes, players)!!
        assertEquals(listOf(20), s.discard)
        assertEquals(1, s.currentSuit)
        assertEquals(0, s.turnSeat)
        assertEquals(2, s.stock.size)
        assertEquals(setOf(3, 16, 29), (s.stock + s.hands[0].drop(1)).toSet())
        val seed = CrazyEights.deckSeed(gameIdBytes, salt0, salt1)
        assertEquals(CrazyEights.reshuffled(seed, listOf(3, 16, 29)), listOf(s.hands[0][1]) + s.stock)
    }

    @Test fun withNothingLeftToShuffleTheDrawIsRefusedAndThePlayerPasses() {
        var s = dealtState()
        s = s.copy(hands = listOf(listOf(42), s.hands[1]), stock = emptyList(), discard = listOf(20), turnSeat = 0)
        assertFalse(s.canDraw)
        assertNull(s.applyAction(CrazyEights.encodeDraw(), 0, gameIdBytes, players))
        s = s.applyAction(CrazyEights.encodePass(), 0, gameIdBytes, players)!!
        assertEquals(1, s.turnSeat)
    }

    // ---- Fold ----

    private fun row(
        seq: Long, kind: String, actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String> = emptyList(), gameKind: String = "",
    ) = NodeClient.GameRecordRow(
        gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq,
    )

    private fun commitRevealRows(): MutableList<NodeClient.GameRecordRow> = mutableListOf(
        row(0, "setout", p0Hex, players = listOf(p0Hex, p1Hex), gameKind = "crazyeights"),
        row(1, "move", p0Hex, CrazyEights.encodeCommit(CrazyEights.saltCommitment(gameIdBytes, p0, salt0))),
        row(2, "move", p1Hex, CrazyEights.encodeCommit(CrazyEights.saltCommitment(gameIdBytes, p1, salt1))),
        row(3, "move", p0Hex, CrazyEights.encodeReveal(salt0)),
        row(4, "move", p1Hex, CrazyEights.encodeReveal(salt1)),
    )

    @Test fun foldDealsAfterBothReveals() {
        val g = GameFold.fold(gameId, commitRevealRows())!!
        val ce = g.crazyEights!!
        assertTrue(ce.dealt)
        assertEquals(listOf(42, 14, 12, 19, 35, 43, 44), ce.hands[0])
        assertEquals(0, g.seatToMove)
        assertNull(g.decidedWinnerHex)
    }

    @Test fun foldSkipsOutOfTurnPlay() {
        val records = commitRevealRows()
        records.add(row(5, "move", p1Hex, CrazyEights.encodePlay(0, null)))
        records.add(row(6, "move", p0Hex, CrazyEights.encodePlay(14, null)))
        val g = GameFold.fold(gameId, records)!!
        assertEquals(6, g.crazyEights!!.hands[0].size)
        assertEquals(14, g.crazyEights!!.topCard)
        assertEquals(1, g.seatToMove)
        assertEquals(p0Hex, g.lastMoveActorHex)
    }

    @Test fun foldPlaysAGreedyGameToADecision() {
        val records = commitRevealRows()
        var seq = 5L
        repeat(600) {
            val folded = GameFold.fold(gameId, records)!!
            if (folded.finished) return@repeat
            val winnerHex = folded.decidedWinnerHex
            if (winnerHex != null) {
                records.add(row(seq, "finish", winnerHex, Hex.decode(winnerHex)))
                seq++
                return@repeat
            }
            if (folded.decidedDraw) {
                records.add(row(seq, "finish", folded.lastMoveActorHex ?: p0Hex))
                seq++
                return@repeat
            }
            val ce = folded.crazyEights!!
            assertTrue(ce.dealt)
            val seat = ce.turnSeat
            val actorHex = if (seat == 0) p0Hex else p1Hex
            val playable = ce.playableCards(seat)
            val payload = when {
                playable.isNotEmpty() -> {
                    val card = playable.first()
                    CrazyEights.encodePlay(card, if (CrazyEights.isEight(card)) 0 else null)
                }
                ce.stock.isNotEmpty() -> CrazyEights.encodeDraw()
                else -> CrazyEights.encodePass()
            }
            records.add(row(seq, "move", actorHex, payload))
            seq++
        }
        val folded = GameFold.fold(gameId, records)!!
        assertTrue("the greedy game should reach a finish record", folded.finished)
    }
}
