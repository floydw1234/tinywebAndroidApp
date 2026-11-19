package win.tinyweb.wire

import kotlin.math.abs

/**
 * A chess position: everything the fold needs to replay the
 * game and decide it. Squares 0–63 (rank*8 + file; rank 0 =
 * White's back rank, file 0 = a, so a1=0, e1=4, e8=60,
 * h8=63). Piece codes: 0 empty; White pawn 1, knight 2,
 * bishop 3, rook 4, queen 5, king 6; Black = kind + 8.
 * Mirrors the iOS wire module exactly.
 */
data class ChessState(
    val board: IntArray,
    val seatToMove: Int, // 0 = White, 1 = Black
    val castling: Int, // rights bitmask: 1 K, 2 Q, 4 k, 8 q
    val enPassant: Int, // square a pawn may capture onto, -1 = none
    val halfmove: Int, // plies since the last pawn move or capture
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChessState) return false
        return board.contentEquals(other.board) && seatToMove == other.seatToMove &&
            castling == other.castling && enPassant == other.enPassant &&
            halfmove == other.halfmove
    }

    override fun hashCode(): Int {
        var result = board.contentHashCode()
        result = 31 * result + seatToMove
        result = 31 * result + castling
        result = 31 * result + enPassant
        result = 31 * result + halfmove
        return result
    }

    /** Repetition key: pieces, turn, castling, en passant. */
    fun positionKey(): String =
        board.joinToString(",") + "|$seatToMove|$castling|$enPassant"

    companion object {
        fun initial(): ChessState {
            val b = IntArray(64)
            val back = intArrayOf(4, 2, 3, 5, 6, 3, 2, 4) // R N B Q K B N R
            for (f in 0 until 8) {
                b[f] = back[f] // White back rank
                b[8 + f] = Chess.PAWN // White pawns
                b[48 + f] = Chess.PAWN + 8 // Black pawns
                b[56 + f] = back[f] + 8 // Black back rank
            }
            return ChessState(b, 0, 15, -1, 0)
        }
    }
}

/**
 * Chess rules: full legal move generation (castling, en
 * passant, promotion), check/checkmate/stalemate,
 * insufficient material, and the draw counters the fold
 * tracks.
 */
object Chess {
    const val EMPTY = 0
    const val PAWN = 1
    const val KNIGHT = 2
    const val BISHOP = 3
    const val ROOK = 4
    const val QUEEN = 5
    const val KING = 6

    data class Move(val from: Int, val to: Int, val promo: Int = 0)

    sealed class Outcome {
        object Ongoing : Outcome()
        data class Checkmate(val winnerSeat: Int) : Outcome()
        object Draw : Outcome()
    }

    fun seatOf(piece: Int): Int = if (piece == 0) -1 else if (piece < 8) 0 else 1
    fun kindOf(piece: Int): Int = piece and 7
    fun makePiece(seat: Int, kind: Int): Int = if (seat == 0) kind else kind + 8
    fun fileOf(sq: Int): Int = sq and 7
    fun rankOf(sq: Int): Int = sq shr 3
    fun squareAt(file: Int, rank: Int): Int = rank * 8 + file

    // ---- Attack detection ----

    fun isAttacked(board: IntArray, square: Int, bySeat: Int): Boolean {
        val f = fileOf(square)
        val r = rankOf(square)
        // Pawns attack from one rank behind their target.
        val pawnPiece = makePiece(bySeat, PAWN)
        val pr = if (bySeat == 0) r - 1 else r + 1
        if (pr in 0..7) {
            for (df in listOf(-1, 1)) {
                val pf = f + df
                if (pf in 0..7 && board[squareAt(pf, pr)] == pawnPiece) return true
            }
        }
        val knightPiece = makePiece(bySeat, KNIGHT)
        for ((df, dr) in KNIGHT_STEPS) {
            val nf = f + df
            val nr = r + dr
            if (nf in 0..7 && nr in 0..7 && board[squareAt(nf, nr)] == knightPiece) return true
        }
        val kingPiece = makePiece(bySeat, KING)
        for (df in -1..1) {
            for (dr in -1..1) {
                if (df == 0 && dr == 0) continue
                val nf = f + df
                val nr = r + dr
                if (nf in 0..7 && nr in 0..7 && board[squareAt(nf, nr)] == kingPiece) return true
            }
        }
        val bishopPiece = makePiece(bySeat, BISHOP)
        val rookPiece = makePiece(bySeat, ROOK)
        val queenPiece = makePiece(bySeat, QUEEN)
        for ((df, dr) in DIAGONALS) {
            if (rayAttacks(board, square, df, dr, listOf(bishopPiece, queenPiece))) return true
        }
        for ((df, dr) in STRAIGHTS) {
            if (rayAttacks(board, square, df, dr, listOf(rookPiece, queenPiece))) return true
        }
        return false
    }

    private fun rayAttacks(
        board: IntArray, from: Int, df: Int, dr: Int, pieces: List<Int>
    ): Boolean {
        var f = fileOf(from) + df
        var r = rankOf(from) + dr
        while (f in 0..7 && r in 0..7) {
            val p = board[squareAt(f, r)]
            if (p != 0) return pieces.contains(p)
            f += df
            r += dr
        }
        return false
    }

    fun isInCheck(board: IntArray, seat: Int): Boolean {
        val ksq = board.indexOf(makePiece(seat, KING))
        if (ksq < 0) return false
        return isAttacked(board, ksq, 1 - seat)
    }

    // ---- Move generation ----

    private val KNIGHT_STEPS = listOf(
        1 to 2, 2 to 1, -1 to 2, -2 to 1, 1 to -2, 2 to -1, -1 to -2, -2 to -1
    )
    private val DIAGONALS = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
    private val STRAIGHTS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    private fun addStep(
        moves: MutableList<Move>, board: IntArray, seat: Int, from: Int, f: Int, r: Int
    ) {
        if (f !in 0..7 || r !in 0..7) return
        val to = squareAt(f, r)
        if (board[to] == 0 || seatOf(board[to]) == 1 - seat) {
            moves.add(Move(from, to))
        }
    }

    private fun addPawnMove(moves: MutableList<Move>, from: Int, to: Int, promoRank: Int) {
        if (rankOf(to) == promoRank) {
            for (kind in listOf(QUEEN, ROOK, BISHOP, KNIGHT)) {
                moves.add(Move(from, to, kind))
            }
        } else {
            moves.add(Move(from, to))
        }
    }

    private fun addCastling(moves: MutableList<Move>, state: ChessState, seat: Int, from: Int) {
        val board = state.board
        val home = if (seat == 0) 0 else 7
        if (from != squareAt(4, home)) return
        val enemy = 1 - seat
        if (isAttacked(board, from, enemy)) return
        val rookPiece = makePiece(seat, ROOK)
        val ksBit = if (seat == 0) 1 else 4
        val qsBit = if (seat == 0) 2 else 8
        if (state.castling and ksBit != 0 &&
            board[squareAt(5, home)] == 0 && board[squareAt(6, home)] == 0 &&
            board[squareAt(7, home)] == rookPiece &&
            !isAttacked(board, squareAt(5, home), enemy) &&
            !isAttacked(board, squareAt(6, home), enemy)
        ) {
            moves.add(Move(from, squareAt(6, home)))
        }
        if (state.castling and qsBit != 0 &&
            board[squareAt(3, home)] == 0 && board[squareAt(2, home)] == 0 &&
            board[squareAt(1, home)] == 0 &&
            board[squareAt(0, home)] == rookPiece &&
            !isAttacked(board, squareAt(3, home), enemy) &&
            !isAttacked(board, squareAt(2, home), enemy)
        ) {
            moves.add(Move(from, squareAt(2, home)))
        }
    }

    fun pseudoMoves(state: ChessState, seat: Int): List<Move> {
        val moves = mutableListOf<Move>()
        val board = state.board
        val dir = if (seat == 0) 1 else -1
        val startRank = if (seat == 0) 1 else 6
        val lastRank = if (seat == 0) 7 else 0
        for (sq in 0 until 64) {
            if (seatOf(board[sq]) != seat) continue
            val kind = kindOf(board[sq])
            val f = fileOf(sq)
            val r = rankOf(sq)
            when (kind) {
                PAWN -> {
                    val oneR = r + dir
                    if (oneR !in 0..7) continue
                    val one = squareAt(f, oneR)
                    if (board[one] == 0) {
                        addPawnMove(moves, sq, one, lastRank)
                        if (r == startRank) {
                            val two = squareAt(f, r + 2 * dir)
                            if (board[two] == 0) moves.add(Move(sq, two))
                        }
                    }
                    for (df in listOf(-1, 1)) {
                        val cf = f + df
                        if (cf !in 0..7) continue
                        val cap = squareAt(cf, oneR)
                        if (seatOf(board[cap]) == 1 - seat) {
                            addPawnMove(moves, sq, cap, lastRank)
                        } else if (cap == state.enPassant &&
                            board[squareAt(cf, r)] == makePiece(1 - seat, PAWN)
                        ) {
                            moves.add(Move(sq, cap))
                        }
                    }
                }
                KNIGHT -> for ((df, dr) in KNIGHT_STEPS) {
                    addStep(moves, board, seat, sq, f + df, r + dr)
                }
                KING -> {
                    for (df in -1..1) {
                        for (dr in -1..1) {
                            if (df == 0 && dr == 0) continue
                            addStep(moves, board, seat, sq, f + df, r + dr)
                        }
                    }
                    addCastling(moves, state, seat, sq)
                }
                BISHOP, ROOK, QUEEN -> {
                    val dirs = mutableListOf<Pair<Int, Int>>()
                    if (kind != ROOK) dirs += DIAGONALS
                    if (kind != BISHOP) dirs += STRAIGHTS
                    for ((df, dr) in dirs) {
                        var nf = f + df
                        var nr = r + dr
                        while (nf in 0..7 && nr in 0..7) {
                            val to = squareAt(nf, nr)
                            if (board[to] == 0) {
                                moves.add(Move(sq, to))
                            } else {
                                if (seatOf(board[to]) == 1 - seat) moves.add(Move(sq, to))
                                break
                            }
                            nf += df
                            nr += dr
                        }
                    }
                }
            }
        }
        return moves
    }

    /** Fully legal moves for the side to move. */
    fun legalMoves(state: ChessState): List<Move> {
        val seat = state.seatToMove
        return pseudoMoves(state, seat).filter {
            !isInCheck(apply(state, it).board, seat)
        }
    }

    /** Legal moves starting from one square (the board UI). */
    fun legalMoves(state: ChessState, from: Int): List<Move> =
        legalMoves(state).filter { it.from == from }

    // ---- Applying moves ----

    fun apply(state: ChessState, move: Move): ChessState {
        val board = state.board.copyOf()
        val piece = board[move.from]
        val seat = seatOf(piece)
        val kind = kindOf(piece)
        var isCapture = board[move.to] != EMPTY
        // En passant: the captured pawn stands beside the mover.
        if (kind == PAWN && move.to == state.enPassant && !isCapture &&
            fileOf(move.from) != fileOf(move.to)
        ) {
            board[squareAt(fileOf(move.to), rankOf(move.from))] = EMPTY
            isCapture = true
        }
        board[move.from] = EMPTY
        board[move.to] = if (move.promo != 0) makePiece(seat, move.promo) else piece
        // Castling: the rook hops over the king.
        if (kind == KING && abs(fileOf(move.to) - fileOf(move.from)) == 2) {
            val rank = rankOf(move.from)
            if (fileOf(move.to) == 6) {
                board[squareAt(5, rank)] = board[squareAt(7, rank)]
                board[squareAt(7, rank)] = EMPTY
            } else {
                board[squareAt(3, rank)] = board[squareAt(0, rank)]
                board[squareAt(0, rank)] = EMPTY
            }
        }
        // Castling rights: lost when the king moves, when a
        // rook leaves its home square, or when one is captured
        // on it (a set right implies the rook is really there).
        var rights = state.castling
        if (kind == KING) {
            rights = rights and (if (seat == 0) 3 else 12).inv()
        }
        for ((sq, bit) in listOf(0 to 2, 7 to 1, 56 to 8, 63 to 4)) {
            if (move.from == sq || move.to == sq) rights = rights and bit.inv()
        }
        val enPassant =
            if (kind == PAWN && abs(move.to - move.from) == 16) (move.from + move.to) / 2 else -1
        val halfmove = if (kind == PAWN || isCapture) 0 else state.halfmove + 1
        return ChessState(board, 1 - state.seatToMove, rights, enPassant, halfmove)
    }

    // ---- Deciding the game ----

    fun insufficientMaterial(board: IntArray): Boolean {
        // (seat, kind, square color) for each minor piece.
        val minors = mutableListOf<Triple<Int, Int, Int>>()
        for (sq in 0 until 64) {
            val p = board[sq]
            if (p == 0) continue
            val kind = kindOf(p)
            if (kind == PAWN || kind == ROOK || kind == QUEEN) return false
            if (kind == BISHOP || kind == KNIGHT) {
                minors.add(Triple(seatOf(p), kind, (fileOf(sq) + rankOf(sq)) and 1))
            }
        }
        if (minors.size <= 1) return true
        // K+B vs K+B with both bishops on the same color.
        if (minors.size == 2 && minors.all { it.second == BISHOP } &&
            minors[0].first != minors[1].first && minors[0].third == minors[1].third
        ) {
            return true
        }
        return false
    }

    /**
     * The position's verdict. [repetitions] is how many times
     * this exact position (per positionKey) has occurred,
     * including now — the fold counts as it replays.
     */
    fun outcome(state: ChessState, repetitions: Int): Outcome {
        if (state.halfmove >= 100) return Outcome.Draw
        if (repetitions >= 3) return Outcome.Draw
        if (insufficientMaterial(state.board)) return Outcome.Draw
        if (legalMoves(state).isNotEmpty()) return Outcome.Ongoing
        return if (isInCheck(state.board, state.seatToMove)) {
            Outcome.Checkmate(1 - state.seatToMove)
        } else {
            Outcome.Draw // stalemate
        }
    }

    // ---- Move encoding (record payload) ----

    fun encodeMove(move: Move): ByteArray {
        val bytes = mutableListOf(move.from.toByte(), move.to.toByte())
        if (move.promo != 0) bytes.add(move.promo.toByte())
        return bytes.toByteArray()
    }

    fun decodeMove(bytes: ByteArray): Move? {
        if (bytes.size != 2 && bytes.size != 3) return null
        val from = bytes[0].toInt() and 0xFF
        val to = bytes[1].toInt() and 0xFF
        val promo = if (bytes.size == 3) bytes[2].toInt() and 0xFF else 0
        if (from >= 64 || to >= 64 || promo !in listOf(0, KNIGHT, BISHOP, ROOK, QUEEN)) {
            return null
        }
        return Move(from, to, promo)
    }
}
