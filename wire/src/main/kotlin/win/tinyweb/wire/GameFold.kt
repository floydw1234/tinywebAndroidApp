package win.tinyweb.wire

/**
 * GameFold (K35): replay one game's signed chain into the
 * state the table and the board show. Records fold in seq
 * order; a record whose move is illegal under the game's
 * rules, or that arrives out of turn, is skipped (the caller
 * logs it — never applied, never silent in the node log
 * either, since the chain itself stays on the box). A hole
 * in the chain stops the fold: later records wait until the
 * missing ones arrive.
 */
data class FoldedGame(
    val gameIdHex: String,
    val gameKind: String,
    val players: List<String>,
    val lastSeq: Long,
    val board: IntArray?,
    val seatToMove: Int,
    val finished: Boolean,
    val winnerHex: String?,
    val decidedWinnerHex: String?,
    val gap: Boolean,
)

object GameFold {
    fun fold(gameIdHex: String, records: List<NodeClient.GameRecordRow>): FoldedGame? {
        val sorted = records
            .filter { it.gameId.equals(gameIdHex, ignoreCase = true) }
            .sortedBy { it.seq }
        val setout = sorted.firstOrNull { it.seq == 0L && it.kind == "setout" } ?: return null
        val players = setout.players
        var board: IntArray? = if (setout.gameKind == "checkers") Checkers.initialBoard() else null
        var seatToMove = 0
        var finished = false
        var winnerHex: String? = null
        var lastSeq = 0L
        var gap = false
        var expected = 1L
        for (rec in sorted) {
            if (rec.seq == 0L) continue
            if (rec.seq != expected) { gap = true; break }
            expected++
            lastSeq = rec.seq
            if (finished) continue
            when (rec.kind) {
                "move" -> {
                    val b = board
                    if (b != null && players.size == 2) {
                        val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                        if (actorSeat == seatToMove) {
                            val path = Checkers.decodeMove(Hex.decode(rec.payload))
                            if (Checkers.legalMoves(b, seatToMove).contains(path)) {
                                board = Checkers.applyMove(b, path)
                                seatToMove = 1 - seatToMove
                            }
                        }
                    } else if (players.size == 2) {
                        seatToMove = 1 - seatToMove
                    }
                }
                "resign" -> {
                    finished = true
                    winnerHex = if (players.size == 2) {
                        players.firstOrNull { !it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                    } else null
                }
                "finish" -> {
                    finished = true
                    val payload = Hex.decode(rec.payload)
                    winnerHex = if (payload.size == 32) Hex.encode(payload) else null
                }
            }
        }
        val decided = if (!finished && board != null && players.size == 2) {
            Checkers.winner(board!!, seatToMove)?.let { players[it] }
        } else null
        return FoldedGame(
            gameIdHex = gameIdHex.lowercase(),
            gameKind = setout.gameKind,
            players = players,
            lastSeq = lastSeq,
            board = board,
            seatToMove = seatToMove,
            finished = finished,
            winnerHex = winnerHex,
            decidedWinnerHex = decided,
            gap = gap,
        )
    }

    /** Fold every game in a /games response. */
    fun foldAll(records: List<NodeClient.GameRecordRow>): List<FoldedGame> {
        val ids = records.map { it.gameId.lowercase() }.distinct()
        return ids.mapNotNull { fold(it, records) }
            .sortedByDescending { it.lastSeq }
    }
}
