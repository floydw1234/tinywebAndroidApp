package win.tinyweb.wire

import java.util.Locale

/**
 * The prompt games — pictionary and charades share one
 * engine, mirroring the iOS wire module. Each turn one
 * player performs the prompt (draws it, or acts it on
 * the lobby video) and the others guess in writing. The
 * prompt comes from the built-in pack by the derived
 * stream; every phone can derive it (the family-box
 * trust model) and guessers' screens simply never show
 * it. First right guess: guesser 50, performer 25.
 */
object PromptGame {
    const val TURNS_PER_PLAYER = 2
    const val MIN_PLAYERS = 3
    const val MAX_PLAYERS = 6
    const val GUESSER_POINTS = 50
    const val PERFORMER_POINTS = 25

    const val ACTION_DRAWING = 1
    const val ACTION_GUESS = 2
    const val ACTION_GIVE_UP = 3

    fun encodeDrawing(turn: Int, blobId: ByteArray): ByteArray =
        byteArrayOf(ACTION_DRAWING.toByte(), turn.toByte()) + blobId

    fun encodeGuess(turn: Int, text: String): ByteArray =
        byteArrayOf(ACTION_GUESS.toByte(), turn.toByte()) + text.toByteArray(Charsets.UTF_8)

    fun encodeGiveUp(turn: Int): ByteArray =
        byteArrayOf(ACTION_GIVE_UP.toByte(), turn.toByte())

    /** Guess matching: case and spacing do not matter. */
    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
}

/** One wrong guess on the current turn. */
data class TurnGuess(val seat: Int, val text: String)

/** The folded state of one pictionary or charades game. */
data class PromptGameState(
    /** This game's prompts, in turn order. */
    val prompts: List<String>,
    /** The turn being played; == prompts.size when over. */
    val turn: Int = 0,
    /** Running scores per seat. */
    val scores: List<Int>,
    /** Pictionary: the current turn's latest canvas, a
     *  blob id hex. Null for charades. */
    val drawingBlobIdHex: String? = null,
    /** This turn's wrong guesses, in order. */
    val turnGuesses: List<TurnGuess> = emptyList(),
) {
    constructor(playerCount: Int, prompts: List<String>) : this(
        prompts = prompts,
        scores = List(playerCount) { 0 },
    )

    val isOver: Boolean get() = turn >= prompts.size

    val performerSeat: Int get() = if (scores.isEmpty()) 0 else turn % scores.size

    val currentPrompt: String? get() = if (isOver) null else prompts[turn]

    /** The winning seat when the game is over and the top
     *  score is unique; null for a tie (a draw) or mid-game. */
    val winnerSeat: Int?
        get() {
            if (!isOver) return null
            val top = scores.maxOrNull() ?: return null
            val leaders = scores.indices.filter { scores[it] == top }
            return if (leaders.size == 1) leaders[0] else null
        }

    private fun advanced(): PromptGameState =
        copy(turn = turn + 1, drawingBlobIdHex = null, turnGuesses = emptyList())

    /** Apply one move record; null when it does not count.
     *  [drawings] is true for pictionary, false for charades. */
    fun applyAction(payload: ByteArray, seat: Int, drawings: Boolean): PromptGameState? {
        if (isOver || seat < 0 || seat >= scores.size || payload.size < 2) return null
        if (payload[1].toInt() != turn) return null
        return when (payload[0].toInt()) {
            PromptGame.ACTION_DRAWING -> {
                if (!drawings || seat != performerSeat || payload.size != 34) return null
                copy(drawingBlobIdHex = Hex.encode(payload.copyOfRange(2, 34)))
            }
            PromptGame.ACTION_GUESS -> {
                if (seat == performerSeat || payload.size <= 2) return null
                val text = String(payload.copyOfRange(2, payload.size), Charsets.UTF_8)
                val prompt = currentPrompt ?: return null
                if (PromptGame.normalize(text).isEmpty()) return null
                if (PromptGame.normalize(text) == PromptGame.normalize(prompt)) {
                    val newScores = scores.mapIndexed { s, v ->
                        when (s) {
                            seat -> v + PromptGame.GUESSER_POINTS
                            performerSeat -> v + PromptGame.PERFORMER_POINTS
                            else -> v
                        }
                    }
                    copy(scores = newScores).advanced()
                } else {
                    copy(turnGuesses = turnGuesses + TurnGuess(seat, text))
                }
            }
            PromptGame.ACTION_GIVE_UP -> {
                if (seat != performerSeat || payload.size != 2) return null
                advanced()
            }
            else -> null
        }
    }
}
