package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The games in shared-games.txt, which the iPhone's tests carry byte for
 * byte: both phones must replay each one to the same state. The file's
 * own heading says how to read it and how to add a game.
 */
class SharedGamesTest {

    /** One "=" line: the state after every record above it in its game. */
    private class Expected(val after: Int, val state: String, val line: Int)
    private class Shared(val name: String, val id: String) {
        val records = mutableListOf<NodeClient.GameRecordRow>()
        val states = mutableListOf<Expected>()
    }

    private val games: List<Shared> by lazy { read(javaClass.getResource("/shared-games.txt")!!.readText()) }

    private fun read(text: String): List<Shared> {
        val out = mutableListOf<Shared>()
        var kind = ""
        var players = emptyList<String>()
        text.lines().forEachIndexed { index, line ->
            val words = line.split(" ")
            when {
                line.isEmpty() || line.startsWith("#") -> {}
                words[0] == "game" -> {
                    kind = words[1]
                    players = words[3].map { person(it) }
                    out += Shared(words.drop(4).joinToString(" "), words[2])
                }
                words[0] == "=" -> out.last().run { states += Expected(records.size, line.drop(2), index + 1) }
                else -> {
                    val setout = words[1] == "setout"
                    val actor = person(words[2].single())
                    out.last().records += NodeClient.GameRecordRow(
                        out.last().id, words[0].toLong(), words[1], if (setout) kind else "", actor, actor,
                        if (setout) players else emptyList(), words[4].removePrefix("-"), words[3].toLong(),
                    )
                }
            }
        }
        return out
    }

    /** Someone's key is their letter, 64 times. */
    private fun person(letter: Char) = letter.toString().repeat(64)

    @Test fun everySharedGameReplaysToTheStatesInTheFile() {
        val whole = games.map { GameFold.fold(it.id, it.records)!! }
        val wrong = games.flatMap { game ->
            game.states.mapNotNull { expected ->
                val folded = GameFold.fold(game.id, game.records.take(expected.after))!!
                val state = SharedGameState.of(folded, whole)
                if (state == expected.state) null
                else "line ${expected.line}, ${game.name}\n  file:  ${expected.state}\n  phone: $state"
            }
        }
        assertEquals("", wrong.take(5).joinToString("\n"))
    }

    @Test fun everyKindOfGameIsInTheFileAndEachHasStates() {
        assertEquals(
            setOf(
                "backgammon", "battleship", "charades", "checkers", "chess", "connectfour", "crazyeights",
                "dominoes", "pictionary", "telephone", "tournament", "trivia", "yahtzee",
            ),
            games.map { it.records.first().gameKind }.toSet(),
        )
        assertTrue(games.all { it.states.isNotEmpty() && it.states.last().after == it.records.size })
    }

    /** Changing the file here means changing the iPhone's copy too: both tests name this same number. */
    @Test fun theFileIsTheOneBothPhonesCarry() {
        val bytes = javaClass.getResource("/shared-games.txt")!!.readBytes()
        assertEquals(SHARED_GAMES_SHA256, Hex.encode(Digests.sha256(bytes)))
    }

    private companion object {
        const val SHARED_GAMES_SHA256 = "8bd44c40c0c3e57ed534f30209e183ac12609e3972b519ab3806ae610f3244dd"
    }
}

/** One game's state in the words shared-games.txt uses. The iPhone's tests write the same words. */
object SharedGameState {
    fun of(game: FoldedGame, all: List<FoldedGame>): String {
        fun who(hex: String?) = if (hex == null) "-" else game.players
            .indexOfFirst { it.equals(hex, ignoreCase = true) }.let { if (it >= 0) "$it" else hex.lowercase() }
        val decided = if (game.decidedDraw) "draw" else who(game.decidedWinnerHex)
        return "last=${game.lastSeq} gap=${flag(game.gap)} turn=${game.seatToMove} finished=${flag(game.finished)} " +
            "winner=${who(game.winnerHex)} decided=$decided moved=${who(game.lastMoveActorHex)} | ${table(game, all)}"
    }

    private fun flag(value: Boolean) = if (value) "1" else "0"
    private fun list(values: Iterable<Any?>) = values.joinToString(",") { it?.toString() ?: "-" }
    private fun lists(values: Iterable<Iterable<Any?>>) = values.joinToString(";") { list(it) }
    private fun seats(values: Iterable<String?>) = values.joinToString("") { flag(it != null) }
    private fun hexes(values: Iterable<ByteArray>) = values.map { Hex.encode(it) }.sorted().joinToString(",")
    private fun text(value: String) = Hex.encode(value.toByteArray(Charsets.UTF_8))

    private fun table(game: FoldedGame, all: List<FoldedGame>): String {
        val board = game.board
        val chess = game.chess
        val domino = game.domino
        val backgammon = game.backgammon
        val battleship = game.battleship
        val eights = game.crazyEights
        val telephone = game.telephone
        val trivia = game.trivia
        val prompts = game.promptGame
        val yahtzee = game.yahtzee
        return when {
            board != null && game.gameKind == "connectfour" ->
                "board=${board.joinToString("")} may=${list(ConnectFour.legalColumns(board).sorted())}"
            board != null ->
                "board=${board.joinToString("")} may=${hexes(Checkers.legalMoves(board, game.seatToMove).map { Checkers.encodeMove(it) })}"
            chess != null ->
                "board=${chess.board.joinToString("") { it.toString(16) }} side=${chess.seatToMove} castling=${chess.castling} " +
                    "passant=${chess.enPassant} quiet=${chess.halfmove} may=${hexes(Chess.legalMoves(chess).map { Chess.encodeMove(it) })}"
            domino != null ->
                "hands=${lists(domino.hands)} yard=${list(domino.boneyard)} chain=${domino.chain.joinToString(",") { "${it.first}:${it.second}" }} " +
                    "passes=${domino.passes} may=${list(domino.playableTiles(game.seatToMove).sorted())}"
            backgammon != null ->
                "points=${list(backgammon.points.toList())} bar=${list(backgammon.bar)} off=${list(backgammon.off)} " +
                    "dice=${backgammon.diceIndex} left=${list(backgammon.remaining)} side=${backgammon.seatToMove} " +
                    "may=${hexes(Backgammon.legalMoves(backgammon).map { Backgammon.encodeMove(it) })}"
            battleship != null ->
                "hidden=${seats(battleship.commits)} shots=${battleship.shotsBy.joinToString(";") { shots ->
                    shots.joinToString(",") { "${it.cell}:${it.result ?: "-"}:${it.shipId ?: "-"}" }
                }} shown=${battleship.reveals.joinToString(",") { fleet -> fleet?.let { Hex.encode(Battleship.fleetBytes(it)) } ?: "-" }} " +
                    "cheat=${battleship.cheatSeat ?: "-"} shooter=${battleship.shooterToMove ?: "-"} hits=${battleship.hitsScored(0)},${battleship.hitsScored(1)}"
            eights != null ->
                "hidden=${seats(eights.commits)} shown=${seats(eights.salts)} hands=${lists(eights.hands)} stock=${list(eights.stock)} " +
                    "pile=${list(eights.discard)} suit=${eights.currentSuit} passes=${eights.consecutivePasses} cheat=${eights.cheatSeat ?: "-"} " +
                    "side=${eights.turnSeat} may=${lists((0..1).map { eights.playableCards(it).sorted() })}"
            telephone != null ->
                "books=${telephone.books.joinToString(";") { book ->
                    book.joinToString(",") { "${it.seat}${if (it.isDrawing) "d" + it.blobIdHex else "p" + text(it.text!!)}" }
                }} holding=${list(game.players.indices.map { telephone.bookInHand(it) })}"
            trivia != null ->
                "round=${trivia.round} scores=${list(trivia.scores)} answers=${lists(trivia.answers)} opened=${trivia.roundOpenedAt} " +
                    "first=${trivia.firstCorrectTaken.joinToString("") { flag(it) }} questions=${list(trivia.questionIndices)} " +
                    "asking=${trivia.currentQuestion?.let { (listOf(it.q) + it.choices + "${it.answer}").joinToString("/") } ?: "-"}"
            prompts != null ->
                "round=${prompts.turn} scores=${list(prompts.scores)} performer=${prompts.performerSeat} canvas=${prompts.drawingBlobIdHex ?: "-"} " +
                    "guesses=${prompts.turnGuesses.joinToString(",") { "${it.seat}${text(it.text)}" }} prompt=${prompts.currentPrompt ?: "-"}"
            yahtzee != null ->
                "cards=${lists(yahtzee.scorecards)} chips=${list(yahtzee.bonusChips)} totals=${list(yahtzee.totals.map { it.grand })} " +
                    "dice=${yahtzee.currentDice?.joinToString("") ?: "-"} rolls=${yahtzee.rollsUsed} scored=${yahtzee.scoresCompleted} " +
                    "status=${yahtzee.status.name.lowercase()} side=${yahtzee.currentSeat ?: "-"} best=${list(yahtzee.winnerSeats)} " +
                    "refused=${yahtzee.invalidReasons.size} ${yahtzee.invalidReasons.lastOrNull() ?: "-"}"
            else -> {
                val kind = game.tournamentKind ?: return "-"
                val rounds = Tournament.linkAndAdvance(game.players, kind, game.createdAt, all)
                "of=$kind rounds=${rounds.joinToString(";") { round ->
                    round.joinToString(",") {
                        "${it.seedA ?: "-"}v${it.seedB ?: "-"}:${it.winnerSeed ?: "-"}:${it.matchGameIdHex ?: "-"}:${flag(it.drew)}${flag(it.isBye)}"
                    }
                }} champion=${Tournament.champion(rounds) ?: "-"}"
            }
        }
    }
}
