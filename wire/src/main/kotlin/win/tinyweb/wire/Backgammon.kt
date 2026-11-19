package win.tinyweb.wire

/**
 * The folded state of one backgammon game. Points hold
 * signed counts: positive is seat 0, negative is seat 1.
 */
class BackgammonState(
    val gameId: ByteArray,
    val points: IntArray, // 24
    val bar: List<Int>, // per seat
    val off: List<Int>, // borne off, per seat
    /** Die values drawn so far (two per turn, random access
     *  into the derived stream). */
    val diceIndex: Int,
    /** Dice still to play this turn (four entries on doubles). */
    val remaining: List<Int>,
    val seatToMove: Int,
) {
    fun copy(
        points: IntArray = this.points,
        bar: List<Int> = this.bar,
        off: List<Int> = this.off,
        diceIndex: Int = this.diceIndex,
        remaining: List<Int> = this.remaining,
        seatToMove: Int = this.seatToMove,
    ): BackgammonState = BackgammonState(gameId, points, bar, off, diceIndex, remaining, seatToMove)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackgammonState) return false
        return gameId.contentEquals(other.gameId) &&
            points.contentEquals(other.points) &&
            bar == other.bar && off == other.off &&
            diceIndex == other.diceIndex &&
            remaining == other.remaining &&
            seatToMove == other.seatToMove
    }

    override fun hashCode(): Int {
        var r = gameId.contentHashCode()
        r = 31 * r + points.contentHashCode()
        r = 31 * r + bar.hashCode()
        r = 31 * r + off.hashCode()
        r = 31 * r + diceIndex
        r = 31 * r + remaining.hashCode()
        r = 31 * r + seatToMove
        return r
    }
}

/**
 * Backgammon rules, mirroring the iOS wire module. Dice are
 * derived from the game id (see [die]), so both phones fold
 * the same rolls from the same records.
 */
object Backgammon {
    const val BAR_FROM = 24
    const val OFF_TO = 25
    const val END_TURN_ACTION = 255

    data class Move(val from: Int, val to: Int)

    // ---- Dice ----

    /**
     * The index-th die of the game: a byte of
     * SHA256(gameId || block u32le) mod 6 + 1, where the
     * block is index / 32. Random access — no stream state.
     */
    fun die(gameId: ByteArray, index: Int): Int {
        val block = index / 32
        val input = gameId + byteArrayOf(
            (block and 0xff).toByte(),
            ((block shr 8) and 0xff).toByte(),
            ((block shr 16) and 0xff).toByte(),
            ((block shr 24) and 0xff).toByte(),
        )
        val digest = Digests.sha256(input)
        return (digest[index % 32].toInt() and 0xFF) % 6 + 1
    }

    // ---- Setup ----

    fun initialState(gameId: ByteArray): BackgammonState {
        val points = IntArray(24)
        // Seat 0 (positive): 2/5/3/5 on 23/12/7/5.
        points[23] = 2
        points[12] = 5
        points[7] = 3
        points[5] = 5
        // Seat 1 (negative), mirrored: 0/11/16/18.
        points[0] = -2
        points[11] = -5
        points[16] = -3
        points[18] = -5
        val s = BackgammonState(
            gameId, points, listOf(0, 0), listOf(0, 0),
            diceIndex = 0, remaining = emptyList(), seatToMove = 0,
        )
        return drawDice(s)
    }

    /** Draw the next pair for the seat to move (four of a
     *  kind on doubles) and advance the stream by two. */
    private fun drawDice(s: BackgammonState): BackgammonState {
        val d1 = die(s.gameId, s.diceIndex)
        val d2 = die(s.gameId, s.diceIndex + 1)
        return s.copy(
            diceIndex = s.diceIndex + 2,
            remaining = if (d1 == d2) listOf(d1, d1, d1, d1) else listOf(d1, d2),
        )
    }

    // ---- Geometry ----

    /** Checkers of [seat] on a point (0 if none or the
     *  opponent's). */
    fun count(state: BackgammonState, point: Int, seat: Int): Int {
        val v = state.points[point]
        return if (seat == 0) maxOf(v, 0) else maxOf(-v, 0)
    }

    private fun direction(seat: Int): Int = if (seat == 0) -1 else 1

    /** Distance travelled by a move for [seat], or null when
     *  the from/to pair is not a move in the seat's direction. */
    private fun distance(seat: Int, from: Int, to: Int): Int? {
        if (from == BAR_FROM) {
            // Entry: seat 0 lands on 24-d, seat 1 on d-1.
            return if (seat == 0) 24 - to else to + 1
        }
        if (to == OFF_TO) {
            return if (seat == 0) from + 1 else 24 - from
        }
        val d = (to - from) * direction(seat)
        return if (d > 0) d else null
    }

    private fun destination(seat: Int, from: Int, die: Int): Int {
        if (from == BAR_FROM) {
            return if (seat == 0) 24 - die else die - 1
        }
        val to = from + die * direction(seat)
        if (seat == 0 && to < 0) return OFF_TO
        if (seat == 1 && to > 23) return OFF_TO
        return to
    }

    /** Can [seat] land on a point? Empty, its own, or a blot. */
    private fun canLand(state: BackgammonState, point: Int, seat: Int): Boolean =
        count(state, point, 1 - seat) < 2

    /** Every checker of [seat] is in the home board and none
     *  is on the bar — the bearing-off precondition. */
    private fun allHome(state: BackgammonState, seat: Int): Boolean {
        if (state.bar[seat] > 0) return false
        val outside = if (seat == 0) 6..23 else 0..17
        return outside.all { count(state, it, seat) == 0 }
    }

    /** For an oversize bear-off: no checker of [seat] sits
     *  farther from the edge than [from] in the home board. */
    private fun noneFartherHome(state: BackgammonState, seat: Int, from: Int): Boolean {
        if (seat == 0) {
            // Farther = higher point index within 0..5.
            if (from >= 5) return true
            return (from + 1..5).all { count(state, it, seat) == 0 }
        }
        // Seat 1 home is 18..23; farther = lower index.
        if (from <= 18) return true
        return (18 until from).all { count(state, it, seat) == 0 }
    }

    // ---- Legal moves ----

    /** Every legal (from, to) for the seat to move with the
     *  remaining dice, one entry per pair — when two dice
     *  could make the same move (oversize bear-off), the
     *  smaller die is the one it spends. */
    fun legalMoves(state: BackgammonState): List<Move> =
        legalMovesWithDice(state).map { it.first }

    /** Legal moves with the die each one spends. */
    fun legalMovesWithDice(state: BackgammonState): List<Pair<Move, Int>> {
        val seat = state.seatToMove
        val byPair = LinkedHashMap<String, Pair<Move, Int>>()
        fun offer(move: Move, die: Int) {
            val key = "${move.from}-${move.to}"
            val existing = byPair[key]
            if (existing != null && existing.second <= die) return
            byPair[key] = move to die
        }
        val dice = state.remaining.toSet().sorted()
        if (state.bar[seat] > 0) {
            // Bar checkers enter first, and only those.
            for (d in dice) {
                val to = destination(seat, BAR_FROM, d)
                if (to in 0..23 && canLand(state, to, seat)) {
                    offer(Move(BAR_FROM, to), d)
                }
            }
            return byPair.values.sortedWith(compareBy({ it.first.from }, { it.first.to }))
        }
        for (from in 0..23) {
            if (count(state, from, seat) == 0) continue
            for (d in dice) {
                val to = destination(seat, from, d)
                if (to == OFF_TO) {
                    if (!allHome(state, seat)) continue
                    val dist = distance(seat, from, OFF_TO)!!
                    if (d == dist || (d > dist && noneFartherHome(state, seat, from))) {
                        offer(Move(from, OFF_TO), d)
                    }
                } else if (to in 0..23 && canLand(state, to, seat)) {
                    offer(Move(from, to), d)
                }
            }
        }
        return byPair.values.sortedWith(compareBy({ it.first.from }, { it.first.to }))
    }

    fun canMove(state: BackgammonState): Boolean = legalMoves(state).isNotEmpty()

    // ---- Applying ----

    /**
     * Apply one legal move; null when illegal. Spends the
     * die, hits a blot, and when the dice run out hands the
     * turn over with a fresh pair drawn.
     */
    fun apply(state: BackgammonState, move: Move): BackgammonState? {
        val found = legalMovesWithDice(state).firstOrNull { it.first == move } ?: return null
        val seat = state.seatToMove
        val points = state.points.copyOf()
        var bar = state.bar
        var off = state.off
        // Lift the checker.
        if (move.from == BAR_FROM) {
            bar = bar.mapIndexed { idx, n -> if (idx == seat) n - 1 else n }
        } else {
            points[move.from] += if (seat == 0) -1 else 1
        }
        // Set it down (hitting a blot on the way).
        if (move.to == OFF_TO) {
            off = off.mapIndexed { idx, n -> if (idx == seat) n + 1 else n }
        } else {
            if (count(state, move.to, 1 - seat) == 1) {
                points[move.to] = 0
                bar = bar.mapIndexed { idx, n -> if (idx == 1 - seat) n + 1 else n }
            }
            points[move.to] += if (seat == 0) 1 else -1
        }
        // Spend the die; an empty hand passes the turn.
        val remaining = state.remaining.toMutableList()
        remaining.remove(found.second)
        var s = state.copy(points = points, bar = bar, off = off, remaining = remaining)
        if (remaining.isEmpty() && winner(s) == null) {
            s = drawDice(s.copy(seatToMove = 1 - seat))
        }
        return s
    }

    /**
     * End the turn early — legal only when no remaining die
     * can move. Draws the next pair for the other seat.
     */
    fun endTurn(state: BackgammonState): BackgammonState? {
        if (canMove(state)) return null
        val flipped = state.copy(seatToMove = 1 - state.seatToMove, remaining = emptyList())
        return drawDice(flipped)
    }

    /** The seat that has borne off all 15, if any. */
    fun winner(state: BackgammonState): Int? {
        if (state.off[0] == 15) return 0
        if (state.off[1] == 15) return 1
        return null
    }

    // ---- Move encoding (record payload) ----

    fun encodeMove(move: Move): ByteArray =
        byteArrayOf(move.from.toByte(), move.to.toByte())

    fun decodeMove(bytes: ByteArray): Move? {
        if (bytes.size != 2) return null
        val from = bytes[0].toInt() and 0xFF
        val to = bytes[1].toInt() and 0xFF
        if (from > BAR_FROM || to > OFF_TO || from == OFF_TO || to == BAR_FROM) return null
        return Move(from, to)
    }

    fun encodeEndTurn(): ByteArray = byteArrayOf(END_TURN_ACTION.toByte())

    fun isEndTurn(bytes: ByteArray): Boolean =
        bytes.size == 1 && (bytes[0].toInt() and 0xFF) == END_TURN_ACTION
}
