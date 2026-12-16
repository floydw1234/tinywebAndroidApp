package win.tinyweb.wire

/**
 * Yahtzee (game_kind "yahtzee"), mirroring the bench
 * implementation in webui/src/utils/games.ts and the iPhone
 * TinyWeb/Protocol/Yahtzee.swift.
 *
 * Wire encoding (version 1): every move record payload
 * starts with a version byte 0x01, then an action byte.
 *   action 1 (roll):  [0x01, 1, holdMask, d1, d2, d3, d4, d5]
 *     holdMask bits 0..4 mark dice kept from the previous
 *     roll of this turn; the first roll of a turn must
 *     carry holdMask 0. Dice are the five values AFTER
 *     this roll, each 1..6; held positions must repeat
 *     the previous roll's values (the engine verifies,
 *     never generates).
 *   action 2 (score): [0x01, 2, categoryId] (0..12)
 *     Only the category is claimed; the score itself is
 *     always recomputed from the turn's final dice and
 *     the player's card.
 *
 * The engine is pure and deterministic: dice arrive in
 * the records; replay validates each action and derives
 * turn, dice, scorecards, bonus chips and winner from
 * the chain alone.
 */
object Yahtzee {
    const val GAME_KIND = "yahtzee"
    const val VERSION = 1
    const val ACTION_ROLL = 1
    const val ACTION_SCORE = 2
    const val DICE_COUNT = 5
    const val ROLLS_PER_TURN = 3
    const val CATEGORIES_PER_PLAYER = 13
    const val UPPER_BONUS_THRESHOLD = 63
    const val UPPER_BONUS_POINTS = 35
    const val BONUS_CHIP_POINTS = 100

    /** Category ids 0..12; upper ids 0..5 score face id+1. */
    object Category {
        const val ONES = 0
        const val TWOS = 1
        const val THREES = 2
        const val FOURS = 3
        const val FIVES = 4
        const val SIXES = 5
        const val THREE_OF_A_KIND = 6
        const val FOUR_OF_A_KIND = 7
        const val FULL_HOUSE = 8
        const val SMALL_STRAIGHT = 9
        const val LARGE_STRAIGHT = 10
        const val YAHTZEE = 11
        const val CHANCE = 12
    }

    val CATEGORY_NAMES = listOf(
        "Ones", "Twos", "Threes", "Fours", "Fives", "Sixes",
        "Three of a Kind", "Four of a Kind", "Full House",
        "Small Straight", "Large Straight", "Yahtzee", "Chance",
    )

    /** Lower section minus Yahtzee itself. */
    private val LOWER_CATEGORIES = listOf(6, 7, 8, 9, 10, 12)

    fun emptyScorecard(): List<Int?> = List(CATEGORIES_PER_PLAYER) { null }

    private fun diceCounts(dice: List<Int>): IntArray {
        val counts = IntArray(7)
        for (d in dice) if (d in 0 until counts.size) counts[d]++
        return counts
    }

    fun isYahtzeeDice(dice: List<Int>): Boolean =
        dice.size == DICE_COUNT && dice.all { it == dice[0] }

    private fun diceSum(dice: List<Int>): Int = dice.sum()

    /** Normal (non-joker) score of [dice] in [category]. */
    private fun normalScore(dice: List<Int>, category: Int): Int {
        val counts = diceCounts(dice)
        val sum = diceSum(dice)
        if (category in 0..5) return counts[category + 1] * (category + 1)
        return when (category) {
            Category.THREE_OF_A_KIND -> if (counts.any { it >= 3 }) sum else 0
            Category.FOUR_OF_A_KIND -> if (counts.any { it >= 4 }) sum else 0
            Category.FULL_HOUSE -> {
                // Five of a kind is NOT a full house here; it
                // counts only via joker.
                val sorted = counts.filter { it > 0 }.sorted()
                if (sorted.size == 2 && sorted[0] == 2 && sorted[1] == 3) 25 else 0
            }
            Category.SMALL_STRAIGHT -> {
                val faces = dice.toSet()
                val runs = listOf(
                    listOf(1, 2, 3, 4), listOf(2, 3, 4, 5), listOf(3, 4, 5, 6),
                )
                if (runs.any { run -> run.all { faces.contains(it) } }) 30 else 0
            }
            Category.LARGE_STRAIGHT -> {
                val faces = dice.toSet().sorted()
                if (faces.size != 5) {
                    0
                } else if (faces.indices.all { faces[it] == faces[0] + it }) {
                    40
                } else {
                    0
                }
            }
            Category.YAHTZEE -> if (isYahtzeeDice(dice)) 50 else 0
            Category.CHANCE -> sum
            else -> 0
        }
    }

    /**
     * Categories a Yahtzee (five equal dice) may legally
     * score into when the Yahtzee box already holds 50
     * (joker rule), or null when no joker constraint
     * applies (not a Yahtzee, or Yahtzee box open /
     * scratched to 0).
     */
    fun jokerAllowedCategories(dice: List<Int>, card: List<Int?>): List<Int>? {
        if (!isYahtzeeDice(dice)) return null
        if (card[Category.YAHTZEE] != 50) return null
        val matchingUpper = dice[0] - 1
        if (card[matchingUpper] == null) return listOf(matchingUpper)
        val openLower = LOWER_CATEGORIES.filter { card[it] == null }
        if (openLower.isNotEmpty()) return openLower
        return (0..5).filter { card[it] == null }
    }

    /**
     * Score [dice] in [category] against [card],
     * applying the joker rule.
     */
    fun scoreCategory(
        dice: List<Int>,
        category: Int,
        card: List<Int?> = emptyScorecard(),
    ): Int {
        if (isYahtzeeDice(dice) && card[Category.YAHTZEE] == 50) {
            val allowed = jokerAllowedCategories(dice, card) ?: emptyList()
            if (category == dice[0] - 1) return 5 * dice[0]
            if (LOWER_CATEGORIES.contains(category)) {
                if (category == Category.FULL_HOUSE) return 25
                if (category == Category.SMALL_STRAIGHT) return 30
                if (category == Category.LARGE_STRAIGHT) return 40
                return diceSum(dice)
            }
            // Remaining legal joker case: scratch 0 in an
            // unused upper box when the matching upper and
            // every lower box are already filled.
            if (category in 0..5 && allowed.contains(category)) return 0
        }
        return normalScore(dice, category)
    }

    /**
     * Whether scoring [dice] into [category] violates
     * the joker MUST rule.
     */
    fun violatesJokerRule(dice: List<Int>, category: Int, card: List<Int?>): Boolean {
        val allowed = jokerAllowedCategories(dice, card) ?: return false
        return !allowed.contains(category)
    }

    /** True when this score also earns a +100 bonus chip. */
    fun earnsBonusChip(dice: List<Int>, card: List<Int?>): Boolean =
        isYahtzeeDice(dice) && card[Category.YAHTZEE] == 50

    fun upperSubtotal(card: List<Int?>): Int = (0..5).sumOf { card[it] ?: 0 }

    fun upperBonus(card: List<Int?>): Int {
        val filled = (0..5).all { card[it] != null }
        return if (filled && upperSubtotal(card) >= UPPER_BONUS_THRESHOLD) {
            UPPER_BONUS_POINTS
        } else {
            0
        }
    }

    fun lowerSubtotal(card: List<Int?>): Int = (6..12).sumOf { card[it] ?: 0 }

    fun totals(card: List<Int?>, bonusChips: Int): YahtzeeTotals {
        val upper = upperSubtotal(card)
        val bonus = upperBonus(card)
        val lower = lowerSubtotal(card)
        val bonusPoints = bonusChips * BONUS_CHIP_POINTS
        return YahtzeeTotals(
            upper = upper, upperBonus = bonus, lower = lower,
            bonusChips = bonusChips, bonusPoints = bonusPoints,
            grand = upper + bonus + lower + bonusPoints,
        )
    }

    // MARK: - Wire encoding

    sealed interface Move {
        data class Roll(val dice: List<Int>, val holdMask: Int) : Move
        data class Score(val category: Int) : Move
    }

    /** [0x01, 1, holdMask, d1...d5]; null on invalid dice or hold mask (the bench encoder throws there). */
    fun encodeRoll(dice: List<Int>, holdMask: Int = 0): ByteArray? {
        if (dice.size != DICE_COUNT) return null
        if (!dice.all { it in 1..6 }) return null
        if (holdMask !in 0..0b11111) return null
        return byteArrayOf(
            VERSION.toByte(), ACTION_ROLL.toByte(), holdMask.toByte(),
            *dice.map { it.toByte() }.toByteArray(),
        )
    }

    /** [0x01, 2, categoryId]; null on an invalid category. */
    fun encodeScore(category: Int): ByteArray? {
        if (category !in 0..12) return null
        return byteArrayOf(VERSION.toByte(), ACTION_SCORE.toByte(), category.toByte())
    }

    fun decodeMove(bytes: ByteArray): Move? {
        if (bytes.size < 2) return null
        if ((bytes[0].toInt() and 0xFF) != VERSION) return null
        val action = bytes[1].toInt() and 0xFF
        if (action == ACTION_ROLL) {
            if (bytes.size != 8) return null
            val holdMask = bytes[2].toInt() and 0xFF
            if (holdMask > 0b11111) return null
            val dice = (3 until 8).map { bytes[it].toInt() and 0xFF }
            if (!dice.all { it in 1..6 }) return null
            return Move.Roll(dice, holdMask)
        }
        if (action == ACTION_SCORE) {
            if (bytes.size != 3) return null
            val category = bytes[2].toInt() and 0xFF
            return if (category <= 12) Move.Score(category) else null
        }
        return null
    }
}

/** One player's Yahtzee totals, bench `YahtzeeTotals`. */
data class YahtzeeTotals(
    val upper: Int,
    val upperBonus: Int,
    val lower: Int,
    val bonusChips: Int,
    val bonusPoints: Int,
    val grand: Int,
)

enum class YahtzeeStatus { PLAYING, FINISHED, RESIGNED }

/**
 * The folded state of one Yahtzee game: scorecards,
 * bonus chips, the current turn's dice and rolls, and
 * why each rejected action was rejected. Mirrors the
 * bench `foldYahtzee` replay, one record at a time.
 */
data class YahtzeeState(
    /** Per seat, 13 slots; null = unused. */
    val scorecards: List<List<Int?>>,
    /** Per seat. */
    val bonusChips: List<Int>,
    val scoresCompleted: Int = 0,
    val rollsUsed: Int = 0,
    val diceNow: List<Int>? = null,
    /** Member pubkey hex. */
    val resignedBy: String? = null,
    val invalidReasons: List<String> = emptyList(),
    val finishRecordSeen: Boolean = false,
) {
    constructor(playerCount: Int) : this(
        scorecards = List(maxOf(playerCount, 0)) { Yahtzee.emptyScorecard() },
        bonusChips = List(maxOf(playerCount, 0)) { 0 },
    )

    val playerCount: Int get() = scorecards.size

    private val allCardsFull: Boolean
        get() = playerCount > 0 &&
            scoresCompleted >= playerCount * Yahtzee.CATEGORIES_PER_PLAYER

    private val isOver: Boolean
        get() = resignedBy != null || finishRecordSeen || allCardsFull

    val status: YahtzeeStatus
        get() = when {
            resignedBy != null -> YahtzeeStatus.RESIGNED
            allCardsFull || finishRecordSeen -> YahtzeeStatus.FINISHED
            else -> YahtzeeStatus.PLAYING
        }

    /** Dice after the latest roll this turn; null between turns and once the game is over. */
    val currentDice: List<Int>? get() = if (status == YahtzeeStatus.PLAYING) diceNow else null

    /** Seat to act; null when the game is over. */
    val currentSeat: Int?
        get() {
            if (status != YahtzeeStatus.PLAYING || playerCount <= 0) return null
            return scoresCompleted % playerCount
        }

    val totals: List<YahtzeeTotals>
        get() = scorecards.mapIndexed { i, card -> Yahtzee.totals(card, bonusChips[i]) }

    /** All tied seats on a finish; empty mid-game. */
    val winnerSeats: List<Int>
        get() {
            if (status != YahtzeeStatus.FINISHED || playerCount <= 0) return emptyList()
            val all = totals
            val best = all.maxOf { it.grand }
            return all.indices.filter { all[it].grand == best }
        }

    /** Apply one resign record (ignored once over). */
    fun applyResign(actorHex: String): YahtzeeState {
        if (isOver) return this
        return copy(resignedBy = actorHex.lowercase())
    }

    /** Apply one finish record (ignored once over). */
    fun applyFinish(): YahtzeeState {
        if (isOver) return this
        return copy(finishRecordSeen = true)
    }

    /** The state after one move record, and whether the record counted. */
    data class MoveResult(val state: YahtzeeState, val counted: Boolean)

    /**
     * Apply one move record. [counted] is true when the
     * record counted (the fold then notes the actor).
     * Rejected actions append their bench reason and
     * change nothing.
     */
    fun applyMove(payload: ByteArray, seat: Int?, seq: Long): MoveResult {
        if (isOver) {
            return MoveResult(
                copy(invalidReasons = invalidReasons + "seq $seq: action after the game is finished"),
                false,
            )
        }
        if (seat == null || seat !in scorecards.indices) {
            return MoveResult(
                copy(invalidReasons = invalidReasons + "seq $seq: actor is not a player"),
                false,
            )
        }
        val expectedSeat = if (playerCount == 0) -1 else scoresCompleted % playerCount
        if (seat != expectedSeat) {
            return MoveResult(
                copy(invalidReasons = invalidReasons + "seq $seq: action out of turn"),
                false,
            )
        }
        val move = Yahtzee.decodeMove(payload)
            ?: return MoveResult(
                copy(invalidReasons = invalidReasons + "seq $seq: malformed Yahtzee payload"),
                false,
            )
        return when (move) {
            is Yahtzee.Move.Roll -> {
                val dice = move.dice
                val holdMask = move.holdMask
                when {
                    rollsUsed >= Yahtzee.ROLLS_PER_TURN -> MoveResult(
                        copy(invalidReasons = invalidReasons + "seq $seq: roll when the player already used 3 rolls"),
                        false,
                    )
                    rollsUsed == 0 && holdMask != 0 -> MoveResult(
                        copy(invalidReasons = invalidReasons + "seq $seq: first roll of a turn must have hold mask 0"),
                        false,
                    )
                    else -> {
                        var heldDiffer = false
                        val current = diceNow
                        if (rollsUsed > 0 && current != null) {
                            for (i in 0 until Yahtzee.DICE_COUNT) {
                                if (holdMask and (1 shl i) != 0 && dice[i] != current[i]) {
                                    heldDiffer = true
                                }
                            }
                        }
                        if (heldDiffer) {
                            MoveResult(
                                copy(invalidReasons = invalidReasons + "seq $seq: held dice differ from the previous roll"),
                                false,
                            )
                        } else {
                            MoveResult(copy(diceNow = dice, rollsUsed = rollsUsed + 1), true)
                        }
                    }
                }
            }
            is Yahtzee.Move.Score -> {
                val category = move.category
                val current = diceNow
                when {
                    rollsUsed <= 0 || current == null -> MoveResult(
                        copy(invalidReasons = invalidReasons + "seq $seq: score before any roll"),
                        false,
                    )
                    scorecards[seat][category] != null -> MoveResult(
                        copy(invalidReasons = invalidReasons + "seq $seq: score into a used category"),
                        false,
                    )
                    Yahtzee.violatesJokerRule(current, category, scorecards[seat]) -> MoveResult(
                        copy(invalidReasons = invalidReasons + "seq $seq: score violates the joker MUST-score-upper rule"),
                        false,
                    )
                    else -> {
                        val newChips = if (Yahtzee.earnsBonusChip(current, scorecards[seat])) {
                            bonusChips.mapIndexed { i, c -> if (i == seat) c + 1 else c }
                        } else {
                            bonusChips
                        }
                        val scored = Yahtzee.scoreCategory(current, category, scorecards[seat])
                        val newCards = scorecards.mapIndexed { i, card ->
                            if (i == seat) {
                                card.mapIndexed { j, v -> if (j == category) scored else v }
                            } else {
                                card
                            }
                        }
                        MoveResult(
                            copy(
                                scorecards = newCards,
                                bonusChips = newChips,
                                scoresCompleted = scoresCompleted + 1,
                                rollsUsed = 0,
                                diceNow = null,
                            ),
                            true,
                        )
                    }
                }
            }
        }
    }
}
