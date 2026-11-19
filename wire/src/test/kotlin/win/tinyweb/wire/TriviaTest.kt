package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Trivia night: the pack is pinned, questions come from
 * the derived stream, rounds close on answers or on the
 * 30-second rule, and the scores decide the game.
 * Mirrors the iOS wire tests.
 */
class TriviaTest {
    private val gameId = ByteArray(16) { it.toByte() }
    private val gameIdHex = Hex.encode(gameId)
    private val p0 = Hex.encode(ByteArray(32) { 0x11 })
    private val p1 = Hex.encode(ByteArray(32) { 0x33 })
    private val p2 = Hex.encode(ByteArray(32) { 0x55 })

    private fun row(
        seq: Long, kind: String, actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String> = emptyList(), gameKind: String = "",
        at: Long,
    ) = NodeClient.GameRecordRow(
        gameIdHex, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), at,
    )

    @Test fun packPins() {
        assertEquals(60, LivePack.trivia.size)
        assertEquals(60, LivePack.pictionaryWords.size)
        assertEquals(60, LivePack.charadesPrompts.size)
        assertEquals(
            listOf(27, 21, 6, 46, 47, 37, 7, 36, 40, 53),
            LivePack.pickIndices(gameId, 60, 10),
        )
        assertEquals("How many strings does a standard guitar have?", LivePack.trivia[27].q)
        assertEquals(2, LivePack.trivia[27].answer)
        assertEquals("honeybee", LivePack.pictionaryWords[27])
        assertEquals("ironing a shirt", LivePack.charadesPrompts[27])
    }

    @Test fun scoringAndTheThirtySecondClose() {
        val players = listOf(p0, p1, p2)
        val rows = mutableListOf(
            row(0, "setout", p0, players = players, gameKind = "trivia", at = 1000),
            // Round 0 is pack question 27; its answer is 2.
            row(1, "move", p0, Trivia.encodeAnswer(0, 2), at = 1005),
            // A second answer from the same seat is ignored.
            row(2, "move", p0, Trivia.encodeAnswer(0, 1), at = 1006),
            row(3, "move", p1, Trivia.encodeAnswer(0, 0), at = 1007),
            // An answer for the wrong round is ignored.
            row(4, "move", p2, Trivia.encodeAnswer(1, 2), at = 1008),
            row(5, "move", p2, Trivia.encodeAnswer(0, 2), at = 1009),
        )
        var folded = GameFold.fold(gameIdHex, rows)!!
        var t = folded.trivia!!
        assertEquals(1, t.round) // everyone answered: round closed
        assertEquals(listOf(150, 0, 100), t.scores) // first correct earns 50 more
        assertEquals(listOf(2, 0, 2), t.answers[0])
        assertEquals("Which season comes after summer?", t.currentQuestion?.q)

        // Round 1 opened at 1009; a close at +29 is too early.
        rows.add(row(6, "move", p1, Trivia.encodeClose(1), at = 1038))
        folded = GameFold.fold(gameIdHex, rows)!!
        assertEquals(1, folded.trivia!!.round)
        // At +30 it lands.
        rows.add(row(7, "move", p1, Trivia.encodeClose(1), at = 1039))
        var at = 1039L
        for ((i, r) in (2..9).withIndex()) {
            at += 30
            rows.add(row(8L + i, "move", p0, Trivia.encodeClose(r), at = at))
        }
        folded = GameFold.fold(gameIdHex, rows)!!
        t = folded.trivia!!
        assertTrue(t.isOver)
        assertEquals(listOf(150, 0, 100), t.scores)
        assertEquals(0, t.winnerSeat)
        assertEquals(p0, folded.decidedWinnerHex)
        assertEquals(false, folded.decidedDraw)
    }

    @Test fun aTiedGameIsADraw() {
        val players = listOf(p0, p1)
        val rows = mutableListOf(
            row(0, "setout", p0, players = players, gameKind = "trivia", at = 2000),
            row(1, "move", p0, Trivia.encodeAnswer(0, 2), at = 2001),
            row(2, "move", p1, Trivia.encodeAnswer(0, 2), at = 2002),
            row(3, "move", p1, Trivia.encodeAnswer(1, 2), at = 2003),
            row(4, "move", p0, Trivia.encodeAnswer(1, 2), at = 2004),
        )
        var at = 2004L
        for ((i, r) in (2..9).withIndex()) {
            at += 30
            rows.add(row(5L + i, "move", p0, Trivia.encodeClose(r), at = at))
        }
        val folded = GameFold.fold(gameIdHex, rows)!!
        assertEquals(listOf(250, 250), folded.trivia!!.scores)
        assertNull(folded.trivia!!.winnerSeat)
        assertNull(folded.decidedWinnerHex)
        assertEquals(true, folded.decidedDraw)
    }
}
