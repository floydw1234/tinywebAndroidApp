package win.tinyweb.wire

/**
 * Checkers (K35): American/English rules on the 32 dark
 * squares. Squares are numbered 0-31, row-major over the dark
 * squares: row = sq / 4; on even rows the dark columns are
 * 1,3,5,7 and on odd rows 0,2,4,6. Seat 0 sits at the bottom
 * (rows 5-7, moves toward row 0) and moves first; seat 1 sits
 * at the top (rows 0-2, moves toward row 7).
 *
 * Rules: men move one diagonal step forward and capture by
 * jumping diagonally forward; kings move and capture one
 * diagonal step in any direction (no flying kings). Captures
 * are forced, a jump sequence must be completed in one move
 * (any maximal path may be chosen), and a man that reaches
 * the far rank is crowned and the turn ends at once — even
 * mid-jump. A move is the piece's whole path: from-square
 * first, then each landing square, which is exactly the
 * payload a "move" game record carries.
 */
object Checkers {
    const val EMPTY = 0
    const val SEAT0_MAN = 1
    const val SEAT0_KING = 2
    const val SEAT1_MAN = 3
    const val SEAT1_KING = 4

    fun seatOf(piece: Int): Int = when (piece) {
        SEAT0_MAN, SEAT0_KING -> 0
        SEAT1_MAN, SEAT1_KING -> 1
        else -> -1
    }

    fun isKing(piece: Int): Boolean = piece == SEAT0_KING || piece == SEAT1_KING

    fun rowOf(sq: Int): Int = sq / 4

    fun colOf(sq: Int): Int = (sq % 4) * 2 + if (rowOf(sq) % 2 == 0) 1 else 0

    /** The dark square at (row, col), or -1 for a light square or off the board. */
    fun squareAt(row: Int, col: Int): Int {
        if (row !in 0..7 || col !in 0..7) return -1
        if ((row + col) % 2 == 0) return -1
        return row * 4 + if (row % 2 == 0) (col - 1) / 2 else col / 2
    }

    fun initialBoard(): IntArray {
        val board = IntArray(32) { EMPTY }
        for (sq in 0..11) board[sq] = SEAT1_MAN
        for (sq in 20..31) board[sq] = SEAT0_MAN
        return board
    }

    private fun dirsFor(piece: Int): List<Pair<Int, Int>> = when {
        isKing(piece) -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        seatOf(piece) == 0 -> listOf(-1 to -1, -1 to 1)
        else -> listOf(1 to -1, 1 to 1)
    }

    private fun crownedPiece(piece: Int): Int = if (seatOf(piece) == 0) SEAT0_KING else SEAT1_KING

    /** Every maximal capture path for the piece on [sq] (empty when it has no capture). */
    private fun capturePaths(board: IntArray, sq: Int, piece: Int): List<List<Int>> {
        val seat = seatOf(piece)
        val out = mutableListOf<List<Int>>()
        for ((dr, dc) in dirsFor(piece)) {
            val mid = squareAt(rowOf(sq) + dr, colOf(sq) + dc)
            val land = squareAt(rowOf(sq) + 2 * dr, colOf(sq) + 2 * dc)
            if (mid < 0 || land < 0) continue
            if (seatOf(board[mid]) != 1 - seat || board[land] != EMPTY) continue
            val next = board.copyOf()
            next[sq] = EMPTY
            next[mid] = EMPTY
            val crowned = !isKing(piece) && (rowOf(land) == 0 || rowOf(land) == 7)
            next[land] = if (crowned) crownedPiece(piece) else piece
            if (crowned) {
                out += listOf(sq, land)
            } else {
                val rest = capturePaths(next, land, piece)
                if (rest.isEmpty()) out += listOf(sq, land)
                else for (r in rest) out += listOf(sq) + r
            }
        }
        return out
    }

    /** All legal moves for [seat]: captures only, when any capture exists (forced capture). Each move is a full path. */
    fun legalMoves(board: IntArray, seat: Int): List<List<Int>> {
        val captures = mutableListOf<List<Int>>()
        for (sq in 0..31) {
            val piece = board[sq]
            if (seatOf(piece) == seat) captures += capturePaths(board, sq, piece)
        }
        if (captures.isNotEmpty()) return captures
        val quiet = mutableListOf<List<Int>>()
        for (sq in 0..31) {
            val piece = board[sq]
            if (seatOf(piece) != seat) continue
            for ((dr, dc) in dirsFor(piece)) {
                val to = squareAt(rowOf(sq) + dr, colOf(sq) + dc)
                if (to >= 0 && board[to] == EMPTY) quiet += listOf(sq, to)
            }
        }
        return quiet
    }

    /** Apply a legal move path: jumped pieces are removed, a man reaching the far rank is crowned. */
    fun applyMove(board: IntArray, path: List<Int>): IntArray {
        require(path.size >= 2) { "a move path has at least a from and a to square" }
        val next = board.copyOf()
        var piece = next[path[0]]
        next[path[0]] = EMPTY
        for (i in 1 until path.size) {
            val from = path[i - 1]
            val to = path[i]
            if (kotlin.math.abs(rowOf(to) - rowOf(from)) == 2) {
                val mid = squareAt((rowOf(to) + rowOf(from)) / 2, (colOf(to) + colOf(from)) / 2)
                if (mid >= 0) next[mid] = EMPTY
            }
        }
        if (!isKing(piece) && (rowOf(path.last()) == 0 || rowOf(path.last()) == 7)) {
            piece = crownedPiece(piece)
        }
        next[path.last()] = piece
        return next
    }

    /** The seat that has won, given whose turn is next — or null while the game is live. A side with no pieces, or no legal move on its turn, loses. */
    fun winner(board: IntArray, seatToMove: Int): Int? {
        val has0 = board.any { seatOf(it) == 0 }
        val has1 = board.any { seatOf(it) == 1 }
        if (!has0) return 1
        if (!has1) return 0
        if (legalMoves(board, seatToMove).isEmpty()) return 1 - seatToMove
        return null
    }

    /** The move-record payload: the path as one byte per square. */
    fun encodeMove(path: List<Int>): ByteArray = ByteArray(path.size) { path[it].toByte() }

    fun decodeMove(bytes: ByteArray): List<Int> = bytes.map { it.toInt() and 0xFF }
}
