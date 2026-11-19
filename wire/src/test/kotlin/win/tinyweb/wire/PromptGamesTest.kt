package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pictionary and charades: one engine. Prompts come from
 * the pack by the derived stream; the performer posts
 * drawings (pictionary) or passes, the others guess, and
 * the first right guess pays both sides. Mirrors iOS.
 */
class PromptGamesTest {
    private val gameId = ByteArray(16) { it.toByte() }
    private val gameIdHex = Hex.encode(gameId)
    private val p0 = Hex.encode(ByteArray(32) { 0x11 })
    private val p1 = Hex.encode(ByteArray(32) { 0x33 })
    private val p2 = Hex.encode(ByteArray(32) { 0x55 })

    private fun row(
        seq: Long, kind: String, actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String> = emptyList(), gameKind: String = "",
        at: Long = 3000,
    ) = NodeClient.GameRecordRow(
        gameIdHex, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), at + seq,
    )

    @Test fun pictionaryGame() {
        val players = listOf(p0, p1, p2)
        val blob = ByteArray(32) { 0x44 }
        val rows = mutableListOf(
            row(0, "setout", p0, players = players, gameKind = "pictionary"),
            // Turn 0: p0 performs "honeybee".
            row(1, "move", p1, PromptGame.encodeGuess(0, "bee")),
            // The performer cannot guess their own prompt.
            row(2, "move", p0, PromptGame.encodeGuess(0, "honeybee")),
            row(3, "move", p0, PromptGame.encodeDrawing(0, blob)),
            // Case and spacing do not matter.
            row(4, "move", p2, PromptGame.encodeGuess(0, " Honeybee ")),
        )
        var folded = GameFold.fold(gameIdHex, rows)!!
        var pg = folded.promptGame!!
        assertEquals(
            listOf("honeybee", "fireworks", "elephant", "dolphin", "sandcastle", "ice cream cone"),
            pg.prompts,
        )
        assertEquals(1, pg.turn)
        assertEquals(listOf(25, 0, 50), pg.scores)

        rows += listOf(
            row(5, "move", p1, PromptGame.encodeGiveUp(1)),
            // A drawing from anyone but the performer is ignored.
            row(6, "move", p0, PromptGame.encodeDrawing(2, blob)),
            row(7, "move", p0, PromptGame.encodeGuess(2, "elephant")),
            row(8, "move", p1, PromptGame.encodeGuess(3, "dolphin")),
            row(9, "move", p1, PromptGame.encodeGiveUp(4)),
            row(10, "move", p2, PromptGame.encodeGiveUp(5)),
        )
        folded = GameFold.fold(gameIdHex, rows)!!
        pg = folded.promptGame!!
        assertTrue(pg.isOver)
        assertEquals(listOf(100, 50, 75), pg.scores)
        assertEquals(0, pg.winnerSeat)
        assertEquals(p0, folded.decidedWinnerHex)
    }

    @Test fun charadesIgnoresDrawingsAndMatchesLoosely() {
        val players = listOf(p0, p1, p2)
        val blob = ByteArray(32) { 0x44 }
        val rows = listOf(
            row(0, "setout", p0, players = players, gameKind = "charades"),
            row(1, "move", p0, PromptGame.encodeDrawing(0, blob)),
            row(2, "move", p1, PromptGame.encodeGuess(0, "Ironing   a Shirt")),
        )
        val folded = GameFold.fold(gameIdHex, rows)!!
        val pg = folded.promptGame!!
        assertEquals("making a sandwich", pg.currentPrompt)
        assertEquals(listOf(25, 50, 0), pg.scores)
        assertNull(pg.drawingBlobIdHex)
    }
}
