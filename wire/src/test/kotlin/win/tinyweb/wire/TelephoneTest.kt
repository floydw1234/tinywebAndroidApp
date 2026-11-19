package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Drawing telephone: book rotation, entry kinds, and a
 * full three-player game through the fold. Mirrors the
 * iOS wire tests.
 */
class TelephoneTest {
    private val p0Hex = Hex.encode(ByteArray(32) { 0x11 })
    private val p1Hex = Hex.encode(ByteArray(32) { 0x33 })
    private val p2Hex = Hex.encode(ByteArray(32) { 0x55 })
    private val gameId = Hex.encode(ByteArray(16) { it.toByte() })
    private val blob = ByteArray(32) { 0x77 }

    @Test fun rotationAndKinds() {
        var s = TelephoneState(3)
        assertEquals(0, s.bookInHand(0))
        assertEquals(1, s.bookInHand(1))
        assertEquals(2, s.bookInHand(2))
        assertNull(s.applyAction(Telephone.encodeDrawing(blob), 0))
        assertNull(s.applyAction(Telephone.encodePhrase("   "), 0))
        s = s.applyAction(Telephone.encodePhrase("a cat in a hat"), 0)!!
        // Book 0 passes to seat 1 — who also still holds
        // their own book 1; the passed book comes first.
        assertEquals(0, s.bookInHand(1))
        assertNull(s.applyAction(Telephone.encodePhrase("a cat"), 1))
        s = s.applyAction(Telephone.encodeDrawing(blob), 1)!!
        assertEquals(2, s.books[0].size)
        assertEquals(1, s.books[0][1].seat)
        assertTrue(s.books[0][1].isDrawing)
        assertEquals(0, s.bookInHand(2))
    }

    @Test fun twoPlayersIsNotTelephone() {
        val s = TelephoneState(2)
        assertNull(s.bookInHand(0))
        assertNull(s.applyAction(Telephone.encodePhrase("hi"), 0))
        assertFalse(s.isComplete)
    }

    // ---- Fold ----

    private fun row(
        seq: Long, kind: String, actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String> = emptyList(), gameKind: String = "",
    ) = NodeClient.GameRecordRow(
        gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq,
    )

    @Test fun foldPlaysAFullGameToCompletion() {
        val players = listOf(p0Hex, p1Hex, p2Hex)
        val records = mutableListOf(
            row(0, "setout", p0Hex, players = players, gameKind = "telephone"),
        )
        var seq = 1L
        repeat(20) {
            val folded = GameFold.fold(gameId, records)!!
            val t = folded.telephone!!
            if (t.isComplete) return@repeat
            var progressed = false
            for (seat in 0..2) {
                val book = t.bookInHand(seat)
                if (book != null) {
                    val actor = players[seat]
                    val payload = if (t.expectedIsDrawing(book)) {
                        Telephone.encodeDrawing(blob)
                    } else {
                        Telephone.encodePhrase("phrase by seat $seat for book $book")
                    }
                    records.add(row(seq, "move", actor, payload))
                    seq++
                    progressed = true
                    break
                }
            }
            assertTrue("no seat held a book but the game is not complete", progressed)
        }
        val folded = GameFold.fold(gameId, records)!!
        val t = folded.telephone!!
        assertTrue(t.isComplete)
        assertEquals(3, t.books.size)
        for (book in t.books) {
            assertEquals(3, book.size)
            assertEquals(listOf(false, true, false), book.map { it.isDrawing })
        }
        assertTrue(folded.decidedDraw)
        assertNotNull(folded.lastMoveActorHex)
        records.add(row(seq, "finish", folded.lastMoveActorHex!!))
        val closed = GameFold.fold(gameId, records)!!
        assertTrue(closed.finished)
        assertNull(closed.winnerHex)
    }

    @Test fun foldSkipsEntriesFromTheWrongHands() {
        val players = listOf(p0Hex, p1Hex, p2Hex)
        val records = listOf(
            row(0, "setout", p0Hex, players = players, gameKind = "telephone"),
            row(1, "move", p0Hex, Telephone.encodePhrase("mine")),
            row(2, "move", p1Hex, Telephone.encodePhrase("sneaky")),
            row(3, "move", p1Hex, Telephone.encodeDrawing(blob)),
            row(4, "move", p1Hex, Telephone.encodePhrase("my own book")),
        )
        val g = GameFold.fold(gameId, records)!!
        val t = g.telephone!!
        assertEquals(2, t.books[0].size)
        assertTrue(t.books[0][1].isDrawing)
        assertEquals(1, t.books[1].size)
        assertEquals("my own book", t.books[1][0].text)
    }
}
