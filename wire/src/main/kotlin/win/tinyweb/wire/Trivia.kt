package win.tinyweb.wire

/**
 * Trivia night rules, mirroring the iOS wire module. Ten
 * questions from the built-in pack, picked by the derived
 * stream so every phone asks the same questions in the
 * same order. A round closes when everyone has answered,
 * or when anyone closes it at least 30 seconds after it
 * opened. Correct is 100; the first correct answer of the
 * round earns 50 more.
 */
object Trivia {
    const val QUESTION_COUNT = 10
    const val CLOSE_AFTER_SECONDS = 30L

    const val ACTION_ANSWER = 1
    const val ACTION_CLOSE = 3

    fun encodeAnswer(round: Int, choice: Int): ByteArray =
        byteArrayOf(ACTION_ANSWER.toByte(), round.toByte(), choice.toByte())

    fun encodeClose(round: Int): ByteArray =
        byteArrayOf(ACTION_CLOSE.toByte(), round.toByte())
}

/** The folded state of one trivia game. */
data class TriviaState(
    /** Pack indexes of this game's questions, in order. */
    val questionIndices: List<Int>,
    /** The round being played; == question count when over. */
    val round: Int = 0,
    /** Choices per round per seat; -1 = no answer yet. */
    val answers: List<List<Int>>,
    /** Running scores per seat. */
    val scores: List<Int>,
    /** When the current round opened (a record's time). */
    val roundOpenedAt: Long,
    /** Whether each round has seen its first correct answer. */
    val firstCorrectTaken: List<Boolean>,
) {
    constructor(playerCount: Int, questionIndices: List<Int>, openedAt: Long) : this(
        questionIndices = questionIndices,
        answers = List(questionIndices.size) { List(playerCount) { -1 } },
        scores = List(playerCount) { 0 },
        roundOpenedAt = openedAt,
        firstCorrectTaken = List(questionIndices.size) { false },
    )

    val isOver: Boolean get() = round >= questionIndices.size

    val currentQuestion: TriviaQuestion?
        get() = if (isOver) null else LivePack.trivia[questionIndices[round]]

    val answeredCount: Int
        get() = if (isOver) 0 else answers[round].count { it >= 0 }

    /** The winning seat when the game is over and the top
     *  score is unique; null for a tie (a draw) or mid-game. */
    val winnerSeat: Int?
        get() {
            if (!isOver) return null
            val top = scores.maxOrNull() ?: return null
            val leaders = scores.indices.filter { scores[it] == top }
            return if (leaders.size == 1) leaders[0] else null
        }

    /** Apply one move record; null when it does not count. */
    fun applyAction(payload: ByteArray, seat: Int, createdAt: Long): TriviaState? {
        if (isOver || seat < 0 || seat >= scores.size || payload.isEmpty()) return null
        return when (payload[0].toInt()) {
            Trivia.ACTION_ANSWER -> {
                if (payload.size != 3 || payload[1].toInt() != round) return null
                val choice = payload[2].toInt()
                val question = currentQuestion ?: return null
                if (choice !in 0..3 || answers[round][seat] != -1) return null
                val newAnswers = answers.mapIndexed { r, row ->
                    if (r == round) row.mapIndexed { s, v -> if (s == seat) choice else v } else row
                }
                var newScores = scores
                var newFirst = firstCorrectTaken
                if (choice == question.answer) {
                    val gained = if (firstCorrectTaken[round]) 100 else 150
                    newScores = scores.mapIndexed { s, v -> if (s == seat) v + gained else v }
                    newFirst = firstCorrectTaken.mapIndexed { r, v -> if (r == round) true else v }
                }
                val closed = newAnswers[round].all { it >= 0 }
                copy(
                    answers = newAnswers,
                    scores = newScores,
                    firstCorrectTaken = newFirst,
                    round = if (closed) round + 1 else round,
                    roundOpenedAt = if (closed) createdAt else roundOpenedAt,
                )
            }
            Trivia.ACTION_CLOSE -> {
                if (payload.size != 2 || payload[1].toInt() != round) return null
                if (createdAt < roundOpenedAt + Trivia.CLOSE_AFTER_SECONDS) return null
                copy(round = round + 1, roundOpenedAt = createdAt)
            }
            else -> null
        }
    }
}
