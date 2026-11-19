package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The family cup: bracket shapes, linking, advancement.
 * Mirrors the iOS wire tests.
 */
class TournamentTest {
    private val p0 = Hex.encode(ByteArray(32) { 0x11 })
    private val p1 = Hex.encode(ByteArray(32) { 0x33 })
    private val p2 = Hex.encode(ByteArray(32) { 0x55 })
    private val p3 = Hex.encode(ByteArray(32) { 0x77 })
    private val gameId = Hex.encode(ByteArray(16) { it.toByte() })

    @Test fun bracketShapes() {
        assertEquals(
            listOf(BracketMatch(seedA = 0, seedB = 1)),
            Tournament.firstRound(2),
        )
        assertEquals(
            listOf(
                BracketMatch(seedA = 0, seedB = null, isBye = true),
                BracketMatch(seedA = 1, seedB = 2),
            ),
            Tournament.firstRound(3),
        )
        assertEquals(
            listOf(
                BracketMatch(seedA = 0, seedB = 3),
                BracketMatch(seedA = 1, seedB = 2),
            ),
            Tournament.firstRound(4),
        )
        assertEquals(
            listOf(
                BracketMatch(seedA = 0, seedB = null, isBye = true),
                BracketMatch(seedA = 3, seedB = 4),
                BracketMatch(seedA = 1, seedB = null, isBye = true),
                BracketMatch(seedA = 2, seedB = null, isBye = true),
            ),
            Tournament.firstRound(5),
        )
        assertEquals(
            listOf(
                BracketMatch(seedA = 0, seedB = null, isBye = true),
                BracketMatch(seedA = 3, seedB = 4),
                BracketMatch(seedA = 1, seedB = null, isBye = true),
                BracketMatch(seedA = 2, seedB = 5),
            ),
            Tournament.firstRound(6),
        )
    }

    private fun fakeGame(
        id: String, kind: String = "chess", players: List<String>,
        finished: Boolean, winner: String?, createdAt: Long,
    ) = FoldedGame(
        gameIdHex = id, gameKind = kind, players = players, lastSeq = 9,
        board = null, seatToMove = 0, finished = finished,
        winnerHex = winner, decidedWinnerHex = null, gap = false,
        createdAt = createdAt,
    )

    @Test fun linkAndAdvanceToAChampion() {
        val players = listOf(p0, p1, p2, p3)
        val games = listOf(
            fakeGame("aa", players = listOf(p0, p3), finished = true, winner = p0, createdAt = 200),
            fakeGame("bb", players = listOf(p2, p1), finished = true, winner = p2, createdAt = 210),
            fakeGame("cc", players = listOf(p0, p2), finished = true, winner = p2, createdAt = 300),
            fakeGame("zz", players = listOf(p0, p3), finished = true, winner = p3, createdAt = 50),
        )
        val rounds = Tournament.linkAndAdvance(players, "chess", 100, games)
        assertEquals(2, rounds.size)
        assertEquals(0, rounds[0][0].winnerSeed)
        assertEquals("aa", rounds[0][0].matchGameIdHex)
        assertEquals(2, rounds[0][1].winnerSeed)
        assertEquals(0, rounds[1][0].seedA)
        assertEquals(2, rounds[1][0].seedB)
        assertEquals(2, rounds[1][0].winnerSeed)
        assertEquals(2, Tournament.champion(rounds))
    }

    @Test fun byeAdvancesAndDrawNeedsARematch() {
        val players = listOf(p0, p1, p2)
        var games = listOf(
            fakeGame("dd", players = listOf(p1, p2), finished = true, winner = null, createdAt = 200),
        )
        var rounds = Tournament.linkAndAdvance(players, "chess", 100, games)
        assertEquals(0, rounds[0][0].advancingSeed)
        assertTrue(rounds[0][1].drew)
        assertNull(rounds[0][1].winnerSeed)
        assertNull(Tournament.champion(rounds))
        games = games + fakeGame("ee", players = listOf(p1, p2), finished = true, winner = p1, createdAt = 260)
        rounds = Tournament.linkAndAdvance(players, "chess", 100, games)
        assertEquals(1, rounds[0][1].winnerSeed)
        assertEquals("ee", rounds[0][1].matchGameIdHex)
        assertEquals(0, rounds[1][0].seedA)
        assertEquals(1, rounds[1][0].seedB)
    }

    @Test fun inProgressMatchLinksWithoutAWinner() {
        val players = listOf(p0, p1)
        val games = listOf(
            fakeGame("ff", players = listOf(p0, p1), finished = false, winner = null, createdAt = 200),
        )
        val rounds = Tournament.linkAndAdvance(players, "chess", 100, games)
        assertEquals("ff", rounds[0][0].matchGameIdHex)
        assertNull(rounds[0][0].winnerSeed)
        assertFalse(rounds[0][0].drew)
    }

    // ---- Fold ----

    private fun row(
        seq: Long, kind: String, actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String> = emptyList(), gameKind: String = "",
        createdAt: Long = 1_700_000_000L + seq,
    ) = NodeClient.GameRecordRow(
        gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), createdAt,
    )

    @Test fun foldReadsTheBracketKindAndStartTime() {
        val setout = row(
            0, "setout", p0,
            payload = "chess".toByteArray(Charsets.UTF_8),
            players = listOf(p0, p1, p2), gameKind = "tournament",
            createdAt = 1_700_000_123L,
        )
        val g = GameFold.fold(gameId, listOf(setout))!!
        assertEquals("chess", g.tournamentKind)
        assertEquals(1_700_000_123L, g.createdAt)
        assertEquals(listOf(p0, p1, p2), g.players)
    }
}
