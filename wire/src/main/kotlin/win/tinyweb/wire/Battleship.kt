package win.tinyweb.wire

/**
 * Battleship rules and the commit-reveal protocol,
 * mirroring the iOS wire module. Fleets stay private
 * (committed by hash, revealed at the end); the fold
 * tracks shots and answers, and checks every answer when
 * a fleet is revealed.
 */
object Battleship {
    val SHIP_SIZES = listOf(5, 4, 3, 3, 2)
    val SHIP_NAMES = listOf("Carrier", "Battleship", "Cruiser", "Submarine", "Destroyer")
    const val TOTAL_HITS = 17
    const val GRID_SIDE = 10

    data class Ship(val start: Int, val horizontal: Boolean)

    fun cells(ship: Ship, size: Int): List<Int> =
        (0 until size).map { ship.start + if (ship.horizontal) it else it * GRID_SIDE }

    fun allCells(fleet: List<Ship>): List<Int> =
        fleet.flatMapIndexed { i, ship -> cells(ship, SHIP_SIZES[i]) }

    /** Five ships, in bounds, no overlap. */
    fun isValidFleet(fleet: List<Ship>): Boolean {
        if (fleet.size != SHIP_SIZES.size) return false
        val used = mutableSetOf<Int>()
        for ((i, ship) in fleet.withIndex()) {
            val size = SHIP_SIZES[i]
            val row = ship.start / GRID_SIDE
            val col = ship.start % GRID_SIDE
            if (ship.horizontal) {
                if (col + size > GRID_SIDE) return false
            } else if (row + size > GRID_SIDE) {
                return false
            }
            for (cell in cells(ship, size)) {
                if (!used.add(cell)) return false
            }
        }
        return true
    }

    /**
     * A deterministic fleet from a byte stream (the shuffle
     * button seeds it locally; tests pin it). Tries
     * placements in stream order until the fleet is valid.
     */
    fun fleetFromSeed(seed: ByteArray): List<Ship> {
        val stream = ArrayDeque<Byte>()
        var counter = 0
        fun nextByte(): Int {
            if (stream.isEmpty()) {
                val input = seed + byteArrayOf(
                    (counter and 0xff).toByte(),
                    ((counter shr 8) and 0xff).toByte(),
                    ((counter shr 16) and 0xff).toByte(),
                    ((counter shr 24) and 0xff).toByte(),
                )
                Digests.sha256(input).forEach { stream.addLast(it) }
                counter++
            }
            return stream.removeFirst().toInt() and 0xFF
        }
        val fleet = mutableListOf<Ship>()
        val used = mutableSetOf<Int>()
        for (size in SHIP_SIZES) {
            var placed: Ship? = null
            while (placed == null) {
                val start = nextByte() % 100
                val horizontal = nextByte() % 2 == 0
                val candidate = Ship(start, horizontal)
                val cs = cells(candidate, size)
                val row = start / GRID_SIDE
                val col = start % GRID_SIDE
                val inBounds = if (horizontal) col + size <= GRID_SIDE else row + size <= GRID_SIDE
                if (inBounds && cs.none { used.contains(it) }) {
                    placed = candidate
                    used.addAll(cs)
                }
            }
            fleet.add(placed)
        }
        return fleet
    }

    // ---- Commitment ----

    /** Fleet bytes: per ship [start, horizontal 1/0]. */
    fun fleetBytes(fleet: List<Ship>): ByteArray {
        val out = ByteArray(fleet.size * 2)
        fleet.forEachIndexed { i, ship ->
            out[i * 2] = ship.start.toByte()
            out[i * 2 + 1] = if (ship.horizontal) 1 else 0
        }
        return out
    }

    fun decodeFleet(bytes: ByteArray): List<Ship>? {
        if (bytes.size != SHIP_SIZES.size * 2) return null
        val fleet = mutableListOf<Ship>()
        for (i in SHIP_SIZES.indices) {
            val start = bytes[i * 2].toInt() and 0xFF
            val flag = bytes[i * 2 + 1].toInt() and 0xFF
            if (flag > 1) return null
            fleet.add(Ship(start, flag == 1))
        }
        return fleet
    }

    /** SHA256("TWSHIP\0" || gameId || member || salt || fleet). */
    fun commitment(gameId: ByteArray, member: ByteArray, salt: ByteArray, fleet: List<Ship>): ByteArray {
        val input = "TWSHIP\u0000".toByteArray(Charsets.UTF_8) + gameId + member + salt + fleetBytes(fleet)
        return Digests.sha256(input)
    }

    // ---- Shot results ----

    /**
     * The true result of a shot at [cell] against [fleet],
     * given the cells already hit: 0 miss, 1 hit, 2 sunk
     * (with the ship's id).
     */
    fun trueResult(fleet: List<Ship>, cell: Int, priorHits: Set<Int>): Pair<Int, Int?> {
        for ((i, ship) in fleet.withIndex()) {
            val cs = cells(ship, SHIP_SIZES[i])
            if (cs.contains(cell)) {
                val hits = priorHits + cell
                return if (cs.all { hits.contains(it) }) 2 to i else 1 to null
            }
        }
        return 0 to null
    }

    /**
     * Check every answer [defender] gave against the
     * revealed fleet, replaying the shots in order. This
     * is what makes the reveal binding: any lie in any
     * answer shows up here.
     */
    fun answersAreTrue(state: BattleshipState, defender: Int, fleet: List<Ship>): Boolean {
        val priorHits = mutableSetOf<Int>()
        for (shot in state.shotsBy[1 - defender]) {
            val claimed = shot.result ?: continue
            val (truthResult, truthShip) = trueResult(fleet, shot.cell, priorHits)
            if (claimed != truthResult) return false
            if (truthResult == 2 && shot.shipId != truthShip) return false
            if (truthResult > 0) priorHits.add(shot.cell)
        }
        return true
    }

    // ---- Payloads (move records; first byte is the action) ----

    const val ACTION_COMMIT = 1
    const val ACTION_SHOT = 2
    const val ACTION_ANSWER = 3
    const val ACTION_REVEAL = 4

    fun encodeCommit(hash: ByteArray): ByteArray = byteArrayOf(ACTION_COMMIT.toByte()) + hash

    fun encodeShot(cell: Int): ByteArray = byteArrayOf(ACTION_SHOT.toByte(), cell.toByte())

    fun encodeAnswer(cell: Int, result: Int, shipId: Int? = null): ByteArray {
        var out = byteArrayOf(ACTION_ANSWER.toByte(), cell.toByte(), result.toByte())
        if (result == 2 && shipId != null) {
            out += shipId.toByte()
        }
        return out
    }

    fun encodeReveal(salt: ByteArray, fleet: List<Ship>): ByteArray =
        byteArrayOf(ACTION_REVEAL.toByte()) + salt + fleetBytes(fleet)
}

/**
 * One shot and the answer it received (result null while
 * unanswered; shipId set when the answer sank a ship).
 */
data class BattleshipShot(
    val cell: Int,
    val result: Int? = null,
    val shipId: Int? = null,
)

/** The folded state of one battleship game. */
data class BattleshipState(
    /** Commitment hashes (hex) per seat (null until committed). */
    val commits: List<String?>,
    /** Shots by shooter seat, in order. */
    val shotsBy: List<List<BattleshipShot>>,
    /** Revealed fleets per seat (null until revealed). */
    val reveals: List<List<Battleship.Ship>?>,
    /**
     * A seat whose reveal contradicted its commitment or
     * its answers — the fold stops trusting it there.
     */
    val cheatSeat: Int? = null,
) {
    val bothCommitted: Boolean get() = commits.all { it != null }

    /** The shot waiting for an answer, and who fired it. */
    val pendingShot: Pair<Int, BattleshipShot>?
        get() {
            for (seat in 0..1) {
                val last = shotsBy[seat].lastOrNull()
                if (last != null && last.result == null) return seat to last
            }
            return null
        }

    /**
     * Whose turn to shoot: seat 0 first, alternating once
     * each shot is answered. Null before both commits or
     * while a shot waits for its answer.
     */
    val shooterToMove: Int?
        get() {
            if (!bothCommitted || pendingShot != null) return null
            val answered = shotsBy.map { it.size }
            return if (answered[0] <= answered[1]) 0 else 1
        }

    /** Answered hits scored by a seat. */
    fun hitsScored(by: Int): Int = shotsBy[by].count { (it.result ?: 0) > 0 }
}
