package win.tinyweb.wire

/**
 * Dominoes rules (draw game, double-six), mirroring the iOS
 * wire module. The deal is derived from the game id so both
 * phones fold the same hands from the same records.
 */
object Dominoes {
    const val TILE_COUNT = 28
    const val DRAW_ACTION = 28
    const val PASS_ACTION = 29

    /** Canonical tile faces: id -> (low, high), for high
     *  0..6, for low 0..high. */
    fun faces(tileId: Int): Pair<Int, Int> {
        var id = 0
        for (high in 0..6) {
            for (low in 0..high) {
                if (id == tileId) return low to high
                id++
            }
        }
        return 0 to 0
    }

    fun pipTotal(tileId: Int): Int {
        val f = faces(tileId)
        return f.first + f.second
    }

    class Deal(val hand0: List<Int>, val hand1: List<Int>, val boneyard: List<Int>)

    /**
     * The deterministic deal: Fisher-Yates over the 28 tile
     * ids, driven by SHA256(gameId || counter) byte blocks.
     * Seat 0 takes the first 7, seat 1 the next 7, the rest
     * are the boneyard in order.
     */
    fun deal(gameId: ByteArray): Deal {
        val stream = ArrayDeque<Byte>()
        var counter = 0
        fun nextByte(): Int {
            if (stream.isEmpty()) {
                val input = gameId + byteArrayOf(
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
        val tiles = (0 until TILE_COUNT).toMutableList()
        for (i in TILE_COUNT - 1 downTo 1) {
            val j = nextByte() % (i + 1)
            val tmp = tiles[i]
            tiles[i] = tiles[j]
            tiles[j] = tmp
        }
        return Deal(
            tiles.subList(0, 7).toList(),
            tiles.subList(7, 14).toList(),
            tiles.subList(14, TILE_COUNT).toList(),
        )
    }

    /** One move: play a tile on an end, draw, or pass. */
    data class Move(val action: Int, val end: Int = 0) {
        val isPlay: Boolean get() = action < TILE_COUNT
    }

    fun encodeMove(move: Move): ByteArray =
        if (move.isPlay) {
            byteArrayOf(move.action.toByte(), move.end.toByte())
        } else {
            byteArrayOf(move.action.toByte())
        }

    fun decodeMove(bytes: ByteArray): Move? {
        if (bytes.isEmpty()) return null
        val action = bytes[0].toInt() and 0xFF
        if (action == DRAW_ACTION || action == PASS_ACTION) {
            return if (bytes.size == 1) Move(action) else null
        }
        if (action >= TILE_COUNT || bytes.size != 2) return null
        val end = bytes[1].toInt() and 0xFF
        return if (end <= 1) Move(action, end) else null
    }
}

/** The folded state of one dominoes game. */
data class DominoState(
    /** Tile ids in each seat's hand. */
    val hands: List<List<Int>>,
    /** Remaining boneyard tile ids, front = next draw. */
    val boneyard: List<Int>,
    /** The chain as displayed (leftPip, rightPip) pairs,
     *  left to right. */
    val chain: List<Pair<Int, Int>>,
    /** Passes in a row; two block the game. */
    val passes: Int,
) {
    val leftOpen: Int? get() = chain.firstOrNull()?.first
    val rightOpen: Int? get() = chain.lastOrNull()?.second

    /** True once a hand is empty or the game is blocked. */
    val isDecided: Boolean get() = hands.any { it.isEmpty() } || passes >= 2

    /** The tiles in [seat]'s hand that can be played now. */
    fun playableTiles(seat: Int): List<Int> {
        if (seat >= hands.size) return emptyList()
        val left = leftOpen
        val right = rightOpen
        if (left == null || right == null) return hands[seat] // empty chain: anything leads
        return hands[seat].filter { tile ->
            val f = Dominoes.faces(tile)
            f.first == left || f.second == left || f.first == right || f.second == right
        }
    }

    fun canPlay(seat: Int, tile: Int, end: Int): Boolean {
        if (seat !in hands.indices || !hands[seat].contains(tile)) return false
        val left = leftOpen
        val right = rightOpen
        if (left == null || right == null) return true
        val f = Dominoes.faces(tile)
        val open = if (end == 0) left else right
        return f.first == open || f.second == open
    }

    /**
     * Apply a legal move by [seat]. Play flips the turn,
     * draw keeps it, pass flips it (the fold owns the turn;
     * this only moves tiles). Callers validate first.
     */
    fun applying(move: Dominoes.Move, seat: Int): DominoState {
        if (move.action == Dominoes.DRAW_ACTION) {
            if (boneyard.isEmpty()) return this
            val drawn = boneyard.first()
            return copy(
                hands = hands.mapIndexed { idx, h -> if (idx == seat) h + drawn else h },
                boneyard = boneyard.drop(1),
            )
        }
        if (move.action == Dominoes.PASS_ACTION) {
            return copy(passes = passes + 1)
        }
        val tile = move.action
        val f = Dominoes.faces(tile)
        val newChain = when {
            chain.isEmpty() -> listOf(f)
            move.end == 0 -> {
                val open = leftOpen!!
                listOf(if (f.first == open) Pair(f.second, f.first) else f) + chain
            }
            else -> {
                val open = rightOpen!!
                chain + if (f.first == open) f else Pair(f.second, f.first)
            }
        }
        return copy(
            hands = hands.mapIndexed { idx, h -> if (idx == seat) h - tile else h },
            chain = newChain,
            passes = 0,
        )
    }

    /** Whether [move] by [seat] is legal in this state. */
    fun isLegal(move: Dominoes.Move, seat: Int): Boolean {
        if (isDecided) return false
        return when (move.action) {
            Dominoes.DRAW_ACTION ->
                boneyard.isNotEmpty() && playableTiles(seat).isEmpty() && chain.isNotEmpty()
            Dominoes.PASS_ACTION ->
                boneyard.isEmpty() && playableTiles(seat).isEmpty() && chain.isNotEmpty()
            else -> canPlay(seat, move.action, move.end)
        }
    }

    /** The seat that won by emptying their hand, if any. */
    val emptiedWinner: Int?
        get() = hands.indexOfFirst { it.isEmpty() }.takeIf { it >= 0 }

    /**
     * Blocked-game winner: lower pip total in hand; null on
     * a tie (a draw) or when the game is not blocked.
     */
    fun blockedWinner(): Int? {
        if (passes < 2 || emptiedWinner != null) return null
        val totals = hands.map { hand -> hand.sumOf { Dominoes.pipTotal(it) } }
        if (totals[0] == totals[1]) return null
        return if (totals[0] < totals[1]) 0 else 1
    }

    val isBlockedDraw: Boolean
        get() = passes >= 2 && emptiedWinner == null && blockedWinner() == null
}
