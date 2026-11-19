package win.tinyweb.wire

/**
 * One pairing in a bracket. Seeds are indexes into the
 * tournament's players list; a null seed is a bye slot
 * (first round) or a feeder match not yet decided.
 */
data class BracketMatch(
    val seedA: Int?,
    val seedB: Int?,
    val winnerSeed: Int? = null,
    val matchGameIdHex: String? = null,
    /** The linked match finished without a winner — the
     *  pairing needs a rematch. */
    val drew: Boolean = false,
    /** A first-round walkover: one seed had no opponent.
     *  Only the first round makes byes — in later rounds a
     *  missing seed means "not decided yet", never a bye. */
    val isBye: Boolean = false,
) {
    /** Who comes out of this pairing: the bye's present
     *  seed, or the match winner once known. */
    val advancingSeed: Int? get() = if (isBye) (seedA ?: seedB) else winnerSeed
}

/**
 * The family cup: a single-elimination bracket over the
 * ordinary games, mirroring the iOS wire module. The
 * tournament chain itself carries only the setout (the
 * bracket's game kind in its payload, the seeds in its
 * players); the matches are regular games, and the
 * bracket is a view computed from them.
 */
object Tournament {
    /** Seed placement order for a bracket of [size]
     *  (a power of two): standard seeding. */
    fun seedOrder(size: Int): List<Int> = when (size) {
        2 -> listOf(0, 1)
        4 -> listOf(0, 3, 1, 2)
        else -> listOf(0, 7, 3, 4, 1, 6, 2, 5) // 8
    }

    fun bracketSize(playerCount: Int): Int {
        var size = 2
        while (size < playerCount) size *= 2
        return size
    }

    fun firstRound(playerCount: Int): List<BracketMatch> {
        val size = bracketSize(playerCount)
        val order = seedOrder(size)
        val matches = mutableListOf<BracketMatch>()
        var i = 0
        while (i < size) {
            val seedA = order[i].takeIf { it < playerCount }
            val seedB = order[i + 1].takeIf { it < playerCount }
            matches.add(
                BracketMatch(
                    seedA = seedA,
                    seedB = seedB,
                    isBye = (seedA == null) != (seedB == null),
                ),
            )
            i += 2
        }
        return matches
    }

    /** Pair the advancing seeds of one round into the next. */
    fun nextRound(matches: List<BracketMatch>): List<BracketMatch> {
        val out = mutableListOf<BracketMatch>()
        var i = 0
        while (i < matches.size) {
            val a = matches[i].advancingSeed
            val b = if (i + 1 < matches.size) matches[i + 1].advancingSeed else null
            out.add(BracketMatch(seedA = a, seedB = b))
            i += 2
        }
        return out
    }

    /**
     * The whole bracket, round by round, with each
     * pairing linked to its match game and winners
     * advanced. Linking rule (the same on every phone):
     * candidates are games of the bracket kind between
     * the paired players, set out at or after the
     * tournament; a pairing takes the first candidate
     * that finished with a winner, else the first
     * unfinished candidate, else the latest draw.
     */
    fun linkAndAdvance(
        players: List<String>,
        bracketKind: String,
        createdAt: Long,
        games: List<FoldedGame>,
    ): List<List<BracketMatch>> {
        val rounds = mutableListOf<List<BracketMatch>>()
        var current = firstRound(players.size)
        repeat(4) {
            val linked = current.map { match ->
                if (match.isBye) return@map match
                val a = match.seedA ?: return@map match
                val b = match.seedB ?: return@map match
                if (a !in players.indices || b !in players.indices) return@map match
                val pair = setOf(players[a], players[b])
                val candidates = games
                    .filter {
                        it.gameKind == bracketKind &&
                            it.players.toSet() == pair &&
                            it.createdAt >= createdAt
                    }
                    .sortedBy { it.createdAt }
                val chosen = candidates.firstOrNull { it.finished && it.winnerHex != null }
                    ?: candidates.firstOrNull { !it.finished }
                    ?: candidates.lastOrNull()
                    ?: return@map match
                if (!chosen.finished) {
                    match.copy(matchGameIdHex = chosen.gameIdHex)
                } else if (chosen.winnerHex != null) {
                    match.copy(
                        matchGameIdHex = chosen.gameIdHex,
                        winnerSeed = if (chosen.winnerHex.equals(players[a], ignoreCase = true)) a else b,
                    )
                } else {
                    match.copy(matchGameIdHex = chosen.gameIdHex, drew = true)
                }
            }
            rounds.add(linked)
            if (linked.size <= 1) return rounds
            current = nextRound(linked)
        }
        return rounds
    }

    /** The champion's seed, once the final is decided. */
    fun champion(rounds: List<List<BracketMatch>>): Int? {
        val final = rounds.lastOrNull() ?: return null
        if (final.size != 1) return null
        return final[0].advancingSeed
    }
}
