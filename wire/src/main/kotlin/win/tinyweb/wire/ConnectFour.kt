package win.tinyweb.wire

/**
 * Connect Four rules, mirroring the iOS wire module: drop a
 * piece in a column, first four in a row wins. Board = 42
 * cells, index row*7 + col, row 0 = the bottom row. Pieces:
 * 0 empty, 1 = seat 0, 2 = seat 1.
 */
object ConnectFour {
    const val EMPTY = 0
    const val COLS = 7
    const val ROWS = 6

    fun piece(seat: Int): Int = seat + 1
    fun seatOf(piece: Int): Int = piece - 1

    fun initialBoard(): IntArray = IntArray(COLS * ROWS)

    /** Columns that still have room, in order. */
    fun legalColumns(board: IntArray): List<Int> =
        (0 until COLS).filter { board[(ROWS - 1) * COLS + it] == EMPTY }

    /** The board after [seat] drops in [column] (assumed legal). */
    fun applyMove(board: IntArray, column: Int, seat: Int): IntArray {
        val b = board.copyOf()
        for (row in 0 until ROWS) {
            val idx = row * COLS + column
            if (b[idx] == EMPTY) {
                b[idx] = piece(seat)
                break
            }
        }
        return b
    }

    /**
     * The seat with four in a row, if any. In a legally played
     * game only the seat that just moved can have one.
     */
    fun winner(board: IntArray): Int? {
        // (dc, dr): across, up, both diagonals.
        for ((dc, dr) in listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)) {
            for (col in 0 until COLS) {
                for (row in 0 until ROWS) {
                    val p = board[row * COLS + col]
                    if (p == EMPTY) continue
                    val endCol = col + 3 * dc
                    val endRow = row + 3 * dr
                    if (endCol !in 0 until COLS || endRow !in 0 until ROWS) continue
                    var all = true
                    for (k in 1 until 4) {
                        if (board[(row + k * dr) * COLS + (col + k * dc)] != p) {
                            all = false
                            break
                        }
                    }
                    if (all) return seatOf(p)
                }
            }
        }
        return null
    }

    fun isFull(board: IntArray): Boolean = legalColumns(board).isEmpty()

    // ---- Move encoding (record payload) ----

    fun encodeMove(column: Int): ByteArray = byteArrayOf(column.toByte())

    fun decodeMove(bytes: ByteArray): Int? {
        if (bytes.size != 1) return null
        val col = bytes[0].toInt() and 0xFF
        return if (col < COLS) col else null
    }
}
