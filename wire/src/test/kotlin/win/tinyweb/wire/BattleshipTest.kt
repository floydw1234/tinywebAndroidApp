package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Battleship on the game foundation: fleets, commitments,
 * the shot/answer exchange, and reveal verification.
 * Mirrors the iOS wire tests.
 */
class BattleshipTest {
    private val aliceBytes = ByteArray(32) { 0xaa.toByte() }
    private val bobBytes = ByteArray(32) { 0xbb.toByte() }
    private val alice = Hex.encode(aliceBytes)
    private val bob = Hex.encode(bobBytes)
    private val gameIdBytes = ByteArray(16) { it.toByte() }
    private val gameId = Hex.encode(gameIdBytes)
    private val salt0 = ByteArray(32) { 0xcc.toByte() }
    private val salt1 = ByteArray(32) { 0xdd.toByte() }

    // Two fixed fleets, far apart on the grid.
    private val fleet0 = listOf(
        Battleship.Ship(0, true),   // 0-4
        Battleship.Ship(20, true),  // 20-23
        Battleship.Ship(40, true),  // 40-42
        Battleship.Ship(60, true),  // 60-62
        Battleship.Ship(80, true),  // 80-81
    )
    private val fleet1 = listOf(
        Battleship.Ship(5, false),  // 5,15,25,35,45
        Battleship.Ship(7, false),  // 7,17,27,37
        Battleship.Ship(52, true),  // 52-54
        Battleship.Ship(72, true),  // 72-74
        Battleship.Ship(95, true),  // 95-96
    )

    @Test fun fleetValidity() {
        assertTrue(Battleship.isValidFleet(fleet0))
        assertTrue(Battleship.isValidFleet(fleet1))
        val overlap = fleet0.toMutableList().also { it[1] = Battleship.Ship(2, true) }
        assertFalse(Battleship.isValidFleet(overlap))
        val offEdge = fleet0.toMutableList().also { it[0] = Battleship.Ship(8, true) }
        assertFalse(Battleship.isValidFleet(offEdge))
        val offBottom = fleet0.toMutableList().also { it[0] = Battleship.Ship(60, false) }
        assertFalse(Battleship.isValidFleet(offBottom))
    }

    @Test fun seedFleetIsPinnedAndValid() {
        val fleet = Battleship.fleetFromSeed(ByteArray(32) { it.toByte() })
        assertEquals(
            listOf(
                Battleship.Ship(12, true),
                Battleship.Ship(0, false),
                Battleship.Ship(82, true),
                Battleship.Ship(35, false),
                Battleship.Ship(18, false),
            ),
            fleet,
        )
        assertTrue(Battleship.isValidFleet(fleet))
    }

    @Test fun commitmentBindsFleetSaltAndMember() {
        val a = Battleship.commitment(gameIdBytes, aliceBytes, salt0, fleet0)
        val b = Battleship.commitment(gameIdBytes, aliceBytes, salt0, fleet0)
        assertTrue(a.contentEquals(b))
        assertFalse(a.contentEquals(Battleship.commitment(gameIdBytes, aliceBytes, salt1, fleet0)))
        assertFalse(a.contentEquals(Battleship.commitment(gameIdBytes, bobBytes, salt0, fleet0)))
        assertFalse(a.contentEquals(Battleship.commitment(gameIdBytes, aliceBytes, salt0, fleet1)))
        assertEquals(fleet1, Battleship.decodeFleet(Battleship.fleetBytes(fleet1)))
    }

    @Test fun trueResult() {
        assertEquals(1, Battleship.trueResult(fleet0, 2, emptySet()).first)
        assertEquals(0, Battleship.trueResult(fleet0, 50, emptySet()).first)
        val sunk = Battleship.trueResult(fleet0, 4, setOf(0, 1, 2, 3))
        assertEquals(2, sunk.first)
        assertEquals(0, sunk.second)
    }

    // ---- Fold ----

    private fun row(seq: Long, kind: String, actor: String, payload: ByteArray = ByteArray(0), players: List<String> = emptyList(), gameKind: String = "") =
        NodeClient.GameRecordRow(gameId, seq, kind, gameKind, actor, actor, players, Hex.encode(payload), 1_700_000_000L + seq)

    private fun commitRow(seq: Long, seat: Int): NodeClient.GameRecordRow {
        val hash = Battleship.commitment(
            gameIdBytes,
            if (seat == 0) aliceBytes else bobBytes,
            if (seat == 0) salt0 else salt1,
            if (seat == 0) fleet0 else fleet1,
        )
        return row(seq, "move", if (seat == 0) alice else bob, Battleship.encodeCommit(hash))
    }

    private fun setout() = row(0, "setout", alice, players = listOf(alice, bob), gameKind = "battleship")

    @Test fun foldCommitsThenShotsAlternate() {
        var records = listOf(
            setout(),
            // A shot before both commits is skipped.
            row(1, "move", alice, Battleship.encodeShot(5)),
            commitRow(2, 0),
            commitRow(3, 1),
        )
        var g = GameFold.fold(gameId, records)!!
        assertTrue(g.battleship!!.bothCommitted)
        assertEquals(0, g.battleship!!.shotsBy[0].size)
        assertEquals(0, g.battleship!!.shooterToMove)
        records = records + listOf(
            row(4, "move", alice, Battleship.encodeShot(5)),
            // Seat 1 cannot shoot back before answering.
            row(5, "move", bob, Battleship.encodeShot(0)),
            row(6, "move", bob, Battleship.encodeAnswer(5, 1)),
        )
        g = GameFold.fold(gameId, records)!!
        assertEquals(1, g.battleship!!.shotsBy[0].size)
        assertEquals(1, g.battleship!!.shotsBy[0][0].result)
        assertEquals(0, g.battleship!!.shotsBy[1].size)
        assertEquals(1, g.battleship!!.shooterToMove)
        records = records + listOf(
            row(7, "move", bob, Battleship.encodeShot(99)),
            row(8, "move", alice, Battleship.encodeAnswer(99, 0)),
            // A repeat target is skipped.
            row(9, "move", alice, Battleship.encodeShot(5)),
        )
        g = GameFold.fold(gameId, records)!!
        assertEquals(1, g.battleship!!.shotsBy[0].size)
    }

    /** Play a whole honest game: seat 0 sinks fleet1 while
     *  seat 1 splashes water, then both reveal. */
    private fun honestGameRecords(reveal: Boolean): List<NodeClient.GameRecordRow> {
        val records = mutableListOf(setout(), commitRow(1, 0), commitRow(2, 1))
        var seq = 3L
        val targets = Battleship.allCells(fleet1) // 17 cells
        val fleet0Cells = Battleship.allCells(fleet0)
        val water = (0 until 100).filter { !fleet0Cells.contains(it) }
        val hits0 = mutableSetOf<Int>()
        val hits1 = mutableSetOf<Int>()
        for ((i, cell) in targets.withIndex()) {
            records.add(row(seq++, "move", alice, Battleship.encodeShot(cell)))
            val truth = Battleship.trueResult(fleet1, cell, hits0)
            if (truth.first > 0) hits0.add(cell)
            records.add(row(seq++, "move", bob, Battleship.encodeAnswer(cell, truth.first, truth.second)))
            if (i < targets.size - 1) {
                val splash = water[i]
                records.add(row(seq++, "move", bob, Battleship.encodeShot(splash)))
                val t2 = Battleship.trueResult(fleet0, splash, hits1)
                if (t2.first > 0) hits1.add(splash)
                records.add(row(seq++, "move", alice, Battleship.encodeAnswer(splash, t2.first, t2.second)))
            }
        }
        if (reveal) {
            records.add(row(seq++, "move", bob, Battleship.encodeReveal(salt1, fleet1)))
            records.add(row(seq++, "move", alice, Battleship.encodeReveal(salt0, fleet0)))
        }
        return records
    }

    @Test fun foldHonestGameDecidesAndRevealsClean() {
        val g = GameFold.fold(gameId, honestGameRecords(true))!!
        assertEquals(17, g.battleship!!.hitsScored(0))
        assertEquals(alice, g.decidedWinnerHex)
        assertNull(g.battleship!!.cheatSeat)
        assertNotEquals(null, g.battleship!!.reveals[0])
        assertNotEquals(null, g.battleship!!.reveals[1])
    }

    @Test fun foldCaughtLieAtReveal() {
        val records = listOf(
            setout(),
            commitRow(1, 0),
            commitRow(2, 1),
            row(3, "move", alice, Battleship.encodeShot(5)),
            // 5 is a hit on fleet1, but seat 1 answers "miss".
            row(4, "move", bob, Battleship.encodeAnswer(5, 0)),
            row(5, "move", bob, Battleship.encodeReveal(salt1, fleet1)),
        )
        val g = GameFold.fold(gameId, records)!!
        assertEquals(1, g.battleship!!.cheatSeat)
        assertEquals(alice, g.decidedWinnerHex)
    }

    @Test fun foldRevealWithWrongFleetIsCheating() {
        val records = listOf(
            setout(),
            commitRow(1, 0),
            commitRow(2, 1),
            // Seat 1 reveals fleet0 — not the fleet it committed.
            row(3, "move", bob, Battleship.encodeReveal(salt1, fleet0)),
        )
        val g = GameFold.fold(gameId, records)!!
        assertEquals(1, g.battleship!!.cheatSeat)
        assertEquals(alice, g.decidedWinnerHex)
    }
}
