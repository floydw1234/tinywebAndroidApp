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
    val chess: ChessState? = null,
    val decidedDraw: Boolean = false,
    val lastMoveActorHex: String? = null,
    val domino: DominoState? = null,
    val backgammon: BackgammonState? = null,
    val battleship: BattleshipState? = null,
    val crazyEights: CrazyEightsState? = null,
    val telephone: TelephoneState? = null,
    val trivia: TriviaState? = null,
    val promptGame: PromptGameState? = null,
    /** Yahtzee only; null for other kinds. */
    val yahtzee: YahtzeeState? = null,
    /** The setout's time; orders games across chains. */
    val createdAt: Long = 0,
    /** Tournament only: the bracket's game kind. */
    val tournamentKind: String? = null,
)

object GameFold {
    fun fold(gameIdHex: String, records: List<NodeClient.GameRecordRow>): FoldedGame? {
        val sorted = records
            .filter { it.gameId.equals(gameIdHex, ignoreCase = true) }
            .sortedBy { it.seq }
        val setout = sorted.firstOrNull { it.seq == 0L && it.kind == "setout" } ?: return null
        val players = setout.players
        var board: IntArray? = when (setout.gameKind) {
            "checkers" -> Checkers.initialBoard()
            "connectfour" -> ConnectFour.initialBoard()
            else -> null
        }
        var chess: ChessState? = if (setout.gameKind == "chess") ChessState.initial() else null
        var battleship: BattleshipState? =
            if (setout.gameKind == "battleship") {
                BattleshipState(
                    commits = listOf(null, null),
                    shotsBy = listOf(emptyList(), emptyList()),
                    reveals = listOf(null, null),
                )
            } else {
                null
            }
        var crazyEights: CrazyEightsState? =
            if (setout.gameKind == "crazyeights") CrazyEightsState() else null
        var telephone: TelephoneState? =
            if (setout.gameKind == "telephone") TelephoneState(players.size) else null
        var trivia: TriviaState? =
            if (setout.gameKind == "trivia") {
                TriviaState(
                    players.size,
                    LivePack.pickIndices(
                        Hex.decode(gameIdHex), LivePack.trivia.size, Trivia.QUESTION_COUNT,
                    ),
                    setout.createdAt,
                )
            } else {
                null
            }
        var promptGame: PromptGameState? =
            if (setout.gameKind == "pictionary" || setout.gameKind == "charades") {
                val pack = if (setout.gameKind == "pictionary") {
                    LivePack.pictionaryWords
                } else {
                    LivePack.charadesPrompts
                }
                val indices = LivePack.pickIndices(
                    Hex.decode(gameIdHex), pack.size,
                    PromptGame.TURNS_PER_PLAYER * players.size,
                )
                PromptGameState(players.size, indices.map { pack[it] })
            } else {
                null
            }
        var yahtzee: YahtzeeState? =
            if (setout.gameKind == Yahtzee.GAME_KIND) YahtzeeState(players.size) else null
        var backgammon: BackgammonState? =
            if (setout.gameKind == "backgammon") Backgammon.initialState(Hex.decode(gameIdHex)) else null
        var domino: DominoState? = null
        if (setout.gameKind == "dominoes") {
            val deal = Dominoes.deal(Hex.decode(gameIdHex))
            domino = DominoState(
                hands = listOf(deal.hand0, deal.hand1),
                boneyard = deal.boneyard, chain = emptyList(), passes = 0,
            )
        }
        val positionCounts = mutableMapOf<String, Int>()
        chess?.let { positionCounts[it.positionKey()] = 1 }
        var lastMoveActorHex: String? = null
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
            if (finished) {
                // The bench fold still notes a move after
                // the game is finished in its reasons.
                val y = yahtzee
                if (rec.kind == "move" && y != null) {
                    val actorSeat = players.indexOfFirst {
                        it.equals(rec.actorMemberPubkey, ignoreCase = true)
                    }
                    yahtzee = y.applyMove(
                        Hex.decode(rec.payload),
                        if (actorSeat >= 0) actorSeat else null,
                        rec.seq,
                    ).state
                }
                continue
            }
            when (rec.kind) {
                "move" -> {
                    val c = chess
                    if (c != null && players.size == 2) {
                        val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                        val mv = Chess.decodeMove(Hex.decode(rec.payload))
                        if (actorSeat == c.seatToMove && mv != null &&
                            Chess.legalMoves(c).contains(mv)
                        ) {
                            val next = Chess.apply(c, mv)
                            chess = next
                            seatToMove = next.seatToMove
                            lastMoveActorHex = rec.actorMemberPubkey
                            positionCounts[next.positionKey()] =
                                (positionCounts[next.positionKey()] ?: 0) + 1
                        }
                    } else {
                        val b = board
                        val d = domino
                        val bg = backgammon
                        if (bg != null && players.size == 2) {
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat == seatToMove && Backgammon.winner(bg) == null) {
                                if (Backgammon.isEndTurn(payloadBytes)) {
                                    val next = Backgammon.endTurn(bg)
                                    if (next != null) {
                                        backgammon = next
                                        seatToMove = next.seatToMove
                                        lastMoveActorHex = rec.actorMemberPubkey
                                    }
                                } else {
                                    val mv = Backgammon.decodeMove(payloadBytes)
                                    val next = if (mv != null) Backgammon.apply(bg, mv) else null
                                    if (next != null) {
                                        backgammon = next
                                        seatToMove = next.seatToMove
                                        lastMoveActorHex = rec.actorMemberPubkey
                                    }
                                }
                            }
                        } else if (battleship != null && players.size == 2) {
                            val bs = battleship!!
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat >= 0 && payloadBytes.isNotEmpty()) {
                                when (payloadBytes[0].toInt() and 0xFF) {
                                    Battleship.ACTION_COMMIT -> {
                                        if (payloadBytes.size == 33 && bs.commits[actorSeat] == null) {
                                            battleship = bs.copy(
                                                commits = bs.commits.mapIndexed { idx, c ->
                                                    if (idx == actorSeat) {
                                                        Hex.encode(payloadBytes.copyOfRange(1, 33))
                                                    } else {
                                                        c
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    Battleship.ACTION_SHOT -> {
                                        if (payloadBytes.size == 2 && bs.shooterToMove == actorSeat) {
                                            val cell = payloadBytes[1].toInt() and 0xFF
                                            if (cell < 100 && bs.shotsBy[actorSeat].none { it.cell == cell }) {
                                                battleship = bs.copy(
                                                    shotsBy = bs.shotsBy.mapIndexed { idx, shots ->
                                                        if (idx == actorSeat) shots + BattleshipShot(cell) else shots
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    Battleship.ACTION_ANSWER -> {
                                        val pending = bs.pendingShot
                                        if (pending != null && pending.first != actorSeat && payloadBytes.size >= 3) {
                                            val cell = payloadBytes[1].toInt() and 0xFF
                                            val result = payloadBytes[2].toInt() and 0xFF
                                            if (cell == pending.second.cell && result <= 2) {
                                                val shipId = if (result == 2 && payloadBytes.size == 4) {
                                                    payloadBytes[3].toInt() and 0xFF
                                                } else {
                                                    null
                                                }
                                                battleship = bs.copy(
                                                    shotsBy = bs.shotsBy.mapIndexed { idx, shots ->
                                                        if (idx == pending.first) {
                                                            shots.mapIndexed { j, shot ->
                                                                if (j == shots.size - 1) {
                                                                    shot.copy(result = result, shipId = shipId)
                                                                } else {
                                                                    shot
                                                                }
                                                            }
                                                        } else {
                                                            shots
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    Battleship.ACTION_REVEAL -> {
                                        if (payloadBytes.size == 43 && bs.reveals[actorSeat] == null) {
                                            val fleet = Battleship.decodeFleet(
                                                payloadBytes.copyOfRange(33, 43),
                                            )
                                            if (fleet != null && Battleship.isValidFleet(fleet)) {
                                                val salt = payloadBytes.copyOfRange(1, 33)
                                                var cheat: Int? = null
                                                val commit = bs.commits[actorSeat]
                                                if (commit == null) {
                                                    cheat = actorSeat // revealed without committing
                                                } else {
                                                    val computed = Battleship.commitment(
                                                        Hex.decode(gameIdHex),
                                                        Hex.decode(players[actorSeat]),
                                                        salt,
                                                        fleet,
                                                    )
                                                    if (!computed.contentEquals(Hex.decode(commit))) {
                                                        cheat = actorSeat
                                                    } else if (!Battleship.answersAreTrue(bs, actorSeat, fleet)) {
                                                        cheat = actorSeat
                                                    }
                                                }
                                                battleship = bs.copy(
                                                    reveals = bs.reveals.mapIndexed { idx, r ->
                                                        if (idx == actorSeat) fleet else r
                                                    },
                                                    cheatSeat = cheat ?: bs.cheatSeat,
                                                )
                                            }
                                        }
                                    }
                                    else -> {}
                                }
                                val now = battleship
                                if (now != null) {
                                    val pending = now.pendingShot
                                    if (pending != null) {
                                        seatToMove = 1 - pending.first
                                    } else if (now.shooterToMove != null) {
                                        seatToMove = now.shooterToMove!!
                                    }
                                }
                            }
                        } else if (crazyEights != null && players.size == 2) {
                            val ce = crazyEights!!
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat >= 0) {
                                // Before the deal either seat may
                                // commit or reveal; after it, only
                                // the seat whose turn the state
                                // carries.
                                val allowed = if (ce.dealt) actorSeat == ce.turnSeat else true
                                if (allowed) {
                                    val next = ce.applyAction(
                                        payloadBytes,
                                        actorSeat,
                                        Hex.decode(gameIdHex),
                                        players.map { Hex.decode(it) },
                                    )
                                    if (next != null) {
                                        crazyEights = next
                                        if (next.dealt) seatToMove = next.turnSeat
                                        val action = if (payloadBytes.isNotEmpty()) {
                                            payloadBytes[0].toInt() and 0xFF
                                        } else {
                                            -1
                                        }
                                        if (action == CrazyEights.ACTION_PLAY ||
                                            action == CrazyEights.ACTION_PASS
                                        ) {
                                            lastMoveActorHex = rec.actorMemberPubkey
                                        }
                                    }
                                }
                            }
                        } else if (b != null && players.size == 2) {
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            if (actorSeat == seatToMove) {
                                if (setout.gameKind == "connectfour") {
                                    val col = ConnectFour.decodeMove(Hex.decode(rec.payload))
                                    if (col != null && ConnectFour.legalColumns(b).contains(col)) {
                                        board = ConnectFour.applyMove(b, col, seatToMove)
                                        seatToMove = 1 - seatToMove
                                        lastMoveActorHex = rec.actorMemberPubkey
                                    }
                                } else {
                                    val path = Checkers.decodeMove(Hex.decode(rec.payload))
                                    if (Checkers.legalMoves(b, seatToMove).contains(path)) {
                                        board = Checkers.applyMove(b, path)
                                        seatToMove = 1 - seatToMove
                                        lastMoveActorHex = rec.actorMemberPubkey
                                    }
                                }
                            }
                        } else if (telephone != null) {
                            val t = telephone!!
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat >= 0) {
                                val next = t.applyAction(payloadBytes, actorSeat)
                                if (next != null) {
                                    telephone = next
                                    lastMoveActorHex = rec.actorMemberPubkey
                                }
                            }
                        } else if (promptGame != null) {
                            val pg = promptGame!!
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat >= 0) {
                                val next = pg.applyAction(
                                    payloadBytes, actorSeat,
                                    drawings = setout.gameKind == "pictionary",
                                )
                                if (next != null) {
                                    promptGame = next
                                    lastMoveActorHex = rec.actorMemberPubkey
                                }
                            }
                        } else if (trivia != null) {
                            val t = trivia!!
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val payloadBytes = Hex.decode(rec.payload)
                            if (actorSeat >= 0) {
                                val next = t.applyAction(payloadBytes, actorSeat, rec.createdAt)
                                if (next != null) {
                                    trivia = next
                                    lastMoveActorHex = rec.actorMemberPubkey
                                }
                            }
                        } else if (yahtzee != null) {
                            var y = yahtzee!!
                            val actorSeat = players.indexOfFirst {
                                it.equals(rec.actorMemberPubkey, ignoreCase = true)
                            }
                            val result = y.applyMove(
                                Hex.decode(rec.payload),
                                if (actorSeat >= 0) actorSeat else null,
                                rec.seq,
                            )
                            y = result.state
                            yahtzee = y
                            if (result.counted) {
                                lastMoveActorHex = rec.actorMemberPubkey
                            }
                            y.currentSeat?.let { seatToMove = it }
                        } else if (d != null && players.size == 2) {
                            val actorSeat = players.indexOfFirst { it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                            val mv = Dominoes.decodeMove(Hex.decode(rec.payload))
                            if (actorSeat == seatToMove && mv != null && d.isLegal(mv, seatToMove)) {
                                domino = d.applying(mv, seatToMove)
                                // A draw keeps the turn; a play or a
                                // pass hands it over. Only plays and
                                // passes can decide the game.
                                if (mv.isPlay || mv.action == Dominoes.PASS_ACTION) {
                                    seatToMove = 1 - seatToMove
                                    lastMoveActorHex = rec.actorMemberPubkey
                                }
                            }
                        } else if (players.size == 2) {
                            seatToMove = 1 - seatToMove
                        }
                    }
                }
                "resign" -> {
                    yahtzee = yahtzee?.applyResign(rec.actorMemberPubkey)
                    finished = true
                    winnerHex = if (players.size == 2) {
                        players.firstOrNull { !it.equals(rec.actorMemberPubkey, ignoreCase = true) }
                    } else null
                }
                "finish" -> {
                    yahtzee = yahtzee?.applyFinish()
                    finished = true
                    val payload = Hex.decode(rec.payload)
                    winnerHex = if (payload.size == 32) Hex.encode(payload) else null
                }
            }
        }
        var decided: String? = null
        var decidedDraw = false
        if (!finished && players.size >= 2) {
            val b = board
            val c = chess
            if (b != null) {
                if (setout.gameKind == "connectfour") {
                    val w = ConnectFour.winner(b)
                    if (w != null) {
                        decided = players[w]
                    } else if (ConnectFour.isFull(b)) {
                        decidedDraw = true
                    }
                } else {
                    decided = Checkers.winner(b, seatToMove)?.let { players[it] }
                }
            } else if (c != null) {
                when (val o = Chess.outcome(c, positionCounts[c.positionKey()] ?: 1)) {
                    is Chess.Outcome.Checkmate -> decided = players[o.winnerSeat]
                    is Chess.Outcome.Draw -> decidedDraw = true
                    is Chess.Outcome.Ongoing -> {}
                }
            } else if (domino != null) {
                val d = domino!!
                val ew = d.emptiedWinner
                val bw = d.blockedWinner()
                if (ew != null) {
                    decided = players[ew]
                } else if (bw != null) {
                    decided = players[bw]
                } else if (d.isBlockedDraw) {
                    decidedDraw = true
                }
            } else if (backgammon != null) {
                val w = Backgammon.winner(backgammon!!)
                if (w != null) {
                    decided = players[w]
                }
            } else if (battleship != null) {
                val bs = battleship!!
                val cheat = bs.cheatSeat
                if (cheat != null) {
                    decided = players[1 - cheat]
                } else if (bs.hitsScored(0) >= Battleship.TOTAL_HITS) {
                    decided = players[0]
                } else if (bs.hitsScored(1) >= Battleship.TOTAL_HITS) {
                    decided = players[1]
                }
            } else if (yahtzee != null) {
                val y = yahtzee!!
                if (y.status == YahtzeeStatus.FINISHED) {
                    if (y.winnerSeats.size == 1) {
                        decided = players[y.winnerSeats[0]]
                    } else {
                        decidedDraw = true
                    }
                }
            } else if (promptGame != null) {
                val pg = promptGame!!
                if (pg.isOver) {
                    val seat = pg.winnerSeat
                    if (seat != null) {
                        decided = players[seat]
                    } else {
                        decidedDraw = true
                    }
                }
            } else if (trivia != null) {
                val t = trivia!!
                if (t.isOver) {
                    val seat = t.winnerSeat
                    if (seat != null) {
                        decided = players[seat]
                    } else {
                        decidedDraw = true
                    }
                }
            } else if (telephone != null) {
                if (telephone!!.isComplete) {
                    // No winner — the books are full. The
                    // finish rule for a decided draw applies:
                    // the last entrant's phone closes the game
                    // with an empty finish payload.
                    decidedDraw = true
                }
            } else if (crazyEights != null) {
                val ce = crazyEights!!
                val cheat = ce.cheatSeat
                if (cheat != null) {
                    decided = players[1 - cheat]
                } else if (ce.dealt) {
                    if (ce.hands[0].isEmpty()) {
                        decided = players[0]
                    } else if (ce.hands[1].isEmpty()) {
                        decided = players[1]
                    } else if (ce.consecutivePasses >= 2) {
                        if (ce.hands[0].size < ce.hands[1].size) {
                            decided = players[0]
                        } else if (ce.hands[1].size < ce.hands[0].size) {
                            decided = players[1]
                        } else {
                            decidedDraw = true
                        }
                    }
                }
            }
        }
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
            chess = chess,
            decidedDraw = decidedDraw,
            lastMoveActorHex = lastMoveActorHex,
            domino = domino,
            backgammon = backgammon,
            battleship = battleship,
            crazyEights = crazyEights,
            telephone = telephone,
            trivia = trivia,
            promptGame = promptGame,
            yahtzee = yahtzee,
            createdAt = setout.createdAt,
            tournamentKind = if (setout.gameKind == "tournament") {
                String(Hex.decode(setout.payload), Charsets.UTF_8)
            } else {
                null
            },
        )
    }

    /** Fold every game in a /games response. */
    fun foldAll(records: List<NodeClient.GameRecordRow>): List<FoldedGame> {
        val ids = records.map { it.gameId.lowercase() }.distinct()
        return ids.mapNotNull { fold(it, records) }
            .sortedByDescending { it.lastSeq }
    }
}
