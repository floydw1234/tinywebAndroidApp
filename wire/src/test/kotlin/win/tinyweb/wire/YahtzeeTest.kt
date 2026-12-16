package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Yahtzee: port of the iOS TinyWebTests/YahtzeeTests.swift
 * cases (themselves a port of the bench yahtzee.test.ts —
 * same scenarios, same expected results), folded through
 * GameFold from type-174 records exactly as the bench
 * folds them. The bench encoder throws on invalid dice;
 * the Kotlin encoder returns null there.
 */
class YahtzeeTest {
    private val alice = "11".repeat(32)
    private val bob = "33".repeat(32)
    private val gameIdHex = "aa".repeat(16)

    private fun rec(
        seq: Long,
        kind: String,
        actor: String,
        payload: ByteArray = ByteArray(0),
        players: List<String>? = null,
    ): NodeClient.GameRecordRow = NodeClient.GameRecordRow(
        gameIdHex, seq, kind,
        if (kind == "setout") "yahtzee" else "",
        actor, "22".repeat(32),
        players ?: if (kind == "setout") listOf(alice, bob) else emptyList(),
        Hex.encode(payload), 1_700_000_000L + seq,
    )

    private fun roll(seq: Long, actor: String, dice: List<Int>, holdMask: Int = 0) =
        rec(seq, "move", actor, Yahtzee.encodeRoll(dice, holdMask)!!)

    private fun score(seq: Long, actor: String, category: Int) =
        rec(seq, "move", actor, Yahtzee.encodeScore(category)!!)

    private fun setout(players: List<String>? = null) = rec(0, "setout", alice, players = players)

    private fun fold(records: List<NodeClient.GameRecordRow>): YahtzeeState {
        val y = GameFold.fold(gameIdHex, records)?.yahtzee
        assertTrue("yahtzee game did not fold", y != null)
        return y!!
    }

    private fun cardWith(entries: Map<Int, Int>): List<Int?> {
        val card = Yahtzee.emptyScorecard().toMutableList()
        for ((k, v) in entries) card[k] = v
        return card
    }

    // MARK: - Wire encoding v1 (bench: Yahtzee wire encoding v1)

    @Test fun wireEncoding() {
        assertTrue(
            Yahtzee.encodeRoll(listOf(1, 2, 3, 4, 5), 0b00101)!!
                .contentEquals(byteArrayOf(1, 1, 0b00101, 1, 2, 3, 4, 5)),
        )
        assertEquals(8, Yahtzee.encodeRoll(listOf(1, 2, 3, 4, 5))!!.size)
        assertTrue(Yahtzee.encodeScore(12)!!.contentEquals(byteArrayOf(1, 2, 12)))
        assertEquals(3, Yahtzee.encodeScore(12)!!.size)
        assertEquals(
            Yahtzee.Move.Roll(listOf(6, 6, 6, 6, 6), 31),
            Yahtzee.decodeMove(Yahtzee.encodeRoll(listOf(6, 6, 6, 6, 6), 31)!!),
        )
        assertEquals(
            Yahtzee.Move.Score(0),
            Yahtzee.decodeMove(Yahtzee.encodeScore(0)!!),
        )
        assertNull(Yahtzee.decodeMove(byteArrayOf(2, 1, 0, 1, 1, 1, 1, 1)))
        assertNull(Yahtzee.decodeMove(byteArrayOf(1, 1, 0, 1, 1, 1, 1, 7)))
        assertNull(Yahtzee.decodeMove(byteArrayOf(1, 2, 13)))
        // Bench: encodeYahtzeeRoll([0,1,1,1,1]) throws.
        assertNull(Yahtzee.encodeRoll(listOf(0, 1, 1, 1, 1)))
        assertNull(Yahtzee.encodeScore(13))
    }

    // MARK: - Category scoring (bench: Yahtzee category scoring)

    @Test fun upperSectionSumsMatchingFaces() {
        assertEquals(2, Yahtzee.scoreCategory(listOf(1, 1, 3, 4, 6), Yahtzee.Category.ONES))
        assertEquals(6, Yahtzee.scoreCategory(listOf(2, 2, 2, 4, 6), Yahtzee.Category.TWOS))
        assertEquals(12, Yahtzee.scoreCategory(listOf(3, 3, 3, 3, 6), Yahtzee.Category.THREES))
        assertEquals(8, Yahtzee.scoreCategory(listOf(4, 4, 1, 2, 6), Yahtzee.Category.FOURS))
        assertEquals(25, Yahtzee.scoreCategory(listOf(5, 5, 5, 5, 5), Yahtzee.Category.FIVES))
        assertEquals(12, Yahtzee.scoreCategory(listOf(6, 6, 1, 2, 3), Yahtzee.Category.SIXES))
        assertEquals(0, Yahtzee.scoreCategory(listOf(2, 3, 4, 5, 6), Yahtzee.Category.ONES))
        assertEquals(0, Yahtzee.scoreCategory(listOf(1, 1, 1, 1, 1), Yahtzee.Category.SIXES))
    }

    @Test fun threeAndFourOfAKind() {
        assertEquals(15, Yahtzee.scoreCategory(listOf(3, 3, 3, 1, 5), Yahtzee.Category.THREE_OF_A_KIND))
        assertEquals(0, Yahtzee.scoreCategory(listOf(3, 3, 1, 1, 5), Yahtzee.Category.THREE_OF_A_KIND))
        assertEquals(21, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 5), Yahtzee.Category.FOUR_OF_A_KIND))
        assertEquals(0, Yahtzee.scoreCategory(listOf(4, 4, 4, 1, 5), Yahtzee.Category.FOUR_OF_A_KIND))
        // Four of a kind also satisfies three of a kind.
        assertEquals(21, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 5), Yahtzee.Category.THREE_OF_A_KIND))
    }

    @Test fun fullHouseStraightsYahtzeeChance() {
        assertEquals(25, Yahtzee.scoreCategory(listOf(2, 2, 3, 3, 3), Yahtzee.Category.FULL_HOUSE))
        assertEquals(0, Yahtzee.scoreCategory(listOf(2, 2, 2, 3, 4), Yahtzee.Category.FULL_HOUSE))
        // No joker: 5-kind is not a full house.
        assertEquals(0, Yahtzee.scoreCategory(listOf(5, 5, 5, 5, 5), Yahtzee.Category.FULL_HOUSE))
        assertEquals(30, Yahtzee.scoreCategory(listOf(1, 2, 3, 4, 6), Yahtzee.Category.SMALL_STRAIGHT))
        assertEquals(0, Yahtzee.scoreCategory(listOf(1, 2, 3, 4, 6), Yahtzee.Category.LARGE_STRAIGHT))
        assertEquals(30, Yahtzee.scoreCategory(listOf(2, 3, 4, 5, 5), Yahtzee.Category.SMALL_STRAIGHT))
        assertEquals(0, Yahtzee.scoreCategory(listOf(1, 2, 3, 5, 6), Yahtzee.Category.SMALL_STRAIGHT))
        assertEquals(30, Yahtzee.scoreCategory(listOf(3, 4, 5, 6, 6), Yahtzee.Category.SMALL_STRAIGHT))
        assertEquals(40, Yahtzee.scoreCategory(listOf(1, 2, 3, 4, 5), Yahtzee.Category.LARGE_STRAIGHT))
        assertEquals(40, Yahtzee.scoreCategory(listOf(2, 3, 4, 5, 6), Yahtzee.Category.LARGE_STRAIGHT))
        assertEquals(30, Yahtzee.scoreCategory(listOf(1, 2, 3, 4, 5), Yahtzee.Category.SMALL_STRAIGHT))
        assertEquals(50, Yahtzee.scoreCategory(listOf(6, 6, 6, 6, 6), Yahtzee.Category.YAHTZEE))
        assertEquals(0, Yahtzee.scoreCategory(listOf(6, 6, 6, 6, 5), Yahtzee.Category.YAHTZEE))
        assertEquals(15, Yahtzee.scoreCategory(listOf(1, 2, 3, 4, 5), Yahtzee.Category.CHANCE))
        assertEquals(30, Yahtzee.scoreCategory(listOf(6, 6, 6, 6, 6), Yahtzee.Category.CHANCE))
    }

    @Test fun upperBonusAtExactly63() {
        val at63 = cardWith(mapOf(0 to 3, 1 to 6, 2 to 9, 3 to 12, 4 to 15, 5 to 18))
        assertEquals(35, Yahtzee.upperBonus(at63))
        val at62 = cardWith(mapOf(0 to 2, 1 to 6, 2 to 9, 3 to 12, 4 to 15, 5 to 18))
        assertEquals(0, Yahtzee.upperBonus(at62))
        val partial = cardWith(mapOf(0 to 3, 1 to 6, 2 to 9, 3 to 12, 4 to 15))
        assertEquals(0, Yahtzee.upperBonus(partial))
        assertEquals(63 + 35, Yahtzee.totals(at63, 0).grand)
    }

    // MARK: - Joker / bonus (bench: Yahtzee joker / bonus rules)

    @Test fun secondYahtzeeForcedIntoMatchingUpper() {
        val card = cardWith(mapOf(Yahtzee.Category.YAHTZEE to 50))
        assertEquals(
            listOf(Yahtzee.Category.FOURS),
            Yahtzee.jokerAllowedCategories(listOf(4, 4, 4, 4, 4), card),
        )
        assertTrue(Yahtzee.violatesJokerRule(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FULL_HOUSE, card))
        assertFalse(Yahtzee.violatesJokerRule(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FOURS, card))
        assertEquals(20, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FOURS, card))
    }

    @Test fun jokerFullHouseAndStraightsWhenUpperClosed() {
        val card = cardWith(mapOf(Yahtzee.Category.YAHTZEE to 50, Yahtzee.Category.FOURS to 20))
        assertEquals(25, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FULL_HOUSE, card))
        assertEquals(30, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.SMALL_STRAIGHT, card))
        assertEquals(40, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.LARGE_STRAIGHT, card))
        assertEquals(20, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.THREE_OF_A_KIND, card))
        assertEquals(20, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.CHANCE, card))
        assertTrue(Yahtzee.violatesJokerRule(listOf(4, 4, 4, 4, 4), Yahtzee.Category.ONES, card))
    }

    @Test fun jokerScratchZeroInUpper() {
        val card = cardWith(
            mapOf(
                Yahtzee.Category.YAHTZEE to 50, Yahtzee.Category.FOURS to 20,
                Yahtzee.Category.THREE_OF_A_KIND to 20, Yahtzee.Category.FOUR_OF_A_KIND to 20,
                Yahtzee.Category.FULL_HOUSE to 25, Yahtzee.Category.SMALL_STRAIGHT to 30,
                Yahtzee.Category.LARGE_STRAIGHT to 40, Yahtzee.Category.CHANCE to 20,
                Yahtzee.Category.ONES to 0,
            ),
        )
        assertEquals(
            listOf(Yahtzee.Category.TWOS, Yahtzee.Category.THREES, Yahtzee.Category.FIVES, Yahtzee.Category.SIXES),
            Yahtzee.jokerAllowedCategories(listOf(4, 4, 4, 4, 4), card),
        )
        assertEquals(0, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.TWOS, card))
    }

    @Test fun zeroedYahtzeeGivesNoJokerAndNoChip() {
        val card = cardWith(mapOf(Yahtzee.Category.YAHTZEE to 0))
        assertNull(Yahtzee.jokerAllowedCategories(listOf(4, 4, 4, 4, 4), card))
        assertFalse(Yahtzee.violatesJokerRule(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FULL_HOUSE, card))
        assertEquals(0, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FULL_HOUSE, card))
        assertEquals(20, Yahtzee.scoreCategory(listOf(4, 4, 4, 4, 4), Yahtzee.Category.FOURS, card))
        assertFalse(Yahtzee.earnsBonusChip(listOf(4, 4, 4, 4, 4), card))
    }

    @Test fun bonusChipsCount100Each() {
        val card = cardWith(mapOf(Yahtzee.Category.YAHTZEE to 50, Yahtzee.Category.SIXES to 30))
        val totals = Yahtzee.totals(card, 2)
        assertEquals(200, totals.bonusPoints)
        assertEquals(30 + 50 + 200, totals.grand)
    }

    // MARK: - Chain validation (bench: fold rejects illegal actions)

    @Test fun rejectsRollAfterThreeRolls() {
        val s = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
                roll(2, alice, listOf(1, 2, 3, 4, 6), 0b01111),
                roll(3, alice, listOf(1, 2, 3, 4, 5), 0b01111),
                roll(4, alice, listOf(1, 2, 3, 4, 5), 0b01111),
            ),
        )
        assertEquals(3, s.rollsUsed)
        assertTrue(s.invalidReasons.joinToString(" ").contains("already used 3 rolls"))
        assertEquals(listOf(1, 2, 3, 4, 5), s.currentDice)
    }

    @Test fun rejectsRerollWhoseHeldDiceDiffer() {
        val s = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
                roll(2, alice, listOf(6, 2, 3, 4, 5), 0b00001),
            ),
        )
        assertEquals(1, s.rollsUsed)
        assertTrue(s.invalidReasons.joinToString(" ").contains("held dice differ"))
        val ok = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
                roll(2, alice, listOf(1, 6, 6, 6, 6), 0b00001),
            ),
        )
        assertEquals(2, ok.rollsUsed)
        assertEquals(emptyList<String>(), ok.invalidReasons)
    }

    @Test fun rejectsFirstRollHoldMaskAndWrongSeat() {
        val s = fold(listOf(setout(), roll(1, alice, listOf(1, 1, 1, 1, 1), 1)))
        assertEquals(0, s.rollsUsed)
        assertTrue(s.invalidReasons.joinToString(" ").contains("hold mask 0"))
        val outOfTurn = fold(listOf(setout(), roll(1, bob, listOf(1, 1, 1, 1, 1))))
        assertEquals(0, outOfTurn.rollsUsed)
        assertTrue(outOfTurn.invalidReasons.joinToString(" ").contains("out of turn"))
    }

    @Test fun rejectsScoreBeforeRollAndUsedCategory() {
        val early = fold(listOf(setout(), score(1, alice, Yahtzee.Category.CHANCE)))
        assertEquals(0, early.scoresCompleted)
        assertTrue(early.invalidReasons.joinToString(" ").contains("score before any roll"))
        val used = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)), score(2, alice, Yahtzee.Category.CHANCE),
                roll(3, bob, listOf(1, 2, 3, 4, 5)), score(4, bob, Yahtzee.Category.CHANCE),
                roll(5, alice, listOf(6, 6, 6, 6, 6)), score(6, alice, Yahtzee.Category.CHANCE),
            ),
        )
        assertEquals(2, used.scoresCompleted)
        assertTrue(used.invalidReasons.joinToString(" ").contains("used category"))
    }

    @Test fun rejectsScoreViolatingJokerMustScoreUpper() {
        val s = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(4, 4, 4, 4, 4)), score(2, alice, Yahtzee.Category.YAHTZEE),
                roll(3, bob, listOf(1, 2, 3, 4, 5)), score(4, bob, Yahtzee.Category.CHANCE),
                roll(5, alice, listOf(4, 4, 4, 4, 4)), score(6, alice, Yahtzee.Category.FULL_HOUSE),
            ),
        )
        assertEquals(2, s.scoresCompleted)
        assertTrue(s.invalidReasons.joinToString(" ").contains("joker MUST-score-upper"))
        assertNull(s.scorecards[0][Yahtzee.Category.FULL_HOUSE])
        val ok = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(4, 4, 4, 4, 4)), score(2, alice, Yahtzee.Category.YAHTZEE),
                roll(3, bob, listOf(1, 2, 3, 4, 5)), score(4, bob, Yahtzee.Category.CHANCE),
                roll(5, alice, listOf(4, 4, 4, 4, 4)), score(6, alice, Yahtzee.Category.FOURS),
            ),
        )
        assertEquals(20, ok.scorecards[0][Yahtzee.Category.FOURS])
        assertEquals(1, ok.bonusChips[0])
        assertEquals(50 + 20 + 100, ok.totals[0].grand)
    }

    @Test fun rejectsActionAfterGameFinished() {
        val records = mutableListOf(setout())
        var seq = 1L
        for (cat in 0 until 13) {
            records.add(roll(seq, alice, listOf(1, 1, 1, 1, 1))); seq++
            records.add(score(seq, alice, cat)); seq++
            records.add(roll(seq, bob, listOf(6, 6, 6, 6, 6))); seq++
            records.add(score(seq, bob, cat)); seq++
        }
        val done = fold(records)
        assertEquals(YahtzeeStatus.FINISHED, done.status)
        val extra = fold(records + roll(seq, alice, listOf(1, 1, 1, 1, 1)))
        assertTrue(extra.invalidReasons.joinToString(" ").contains("after the game is finished"))
        assertEquals(26, extra.scoresCompleted)
    }

    @Test fun rejectsNonPlayerAndMalformedPayload() {
        val carol = "55".repeat(32)
        val s = fold(listOf(setout(), roll(1, carol, listOf(1, 1, 1, 1, 1))))
        assertTrue(s.invalidReasons.joinToString(" ").contains("actor is not a player"))
        val bad = fold(
            listOf(
                setout(),
                rec(1, "move", alice, byteArrayOf(9, 9)),
            ),
        )
        assertTrue(bad.invalidReasons.joinToString(" ").contains("malformed Yahtzee payload"))
    }

    // MARK: - Full scripted game (bench: Yahtzee full scripted 2-player game)

    private fun scriptedGame(
        aliceDice: List<Int>,
        bobDice: List<Int>,
    ): List<NodeClient.GameRecordRow> {
        val records = mutableListOf(setout())
        var seq = 1L
        for (cat in 0 until 13) {
            records.add(roll(seq, alice, aliceDice)); seq++
            records.add(score(seq, alice, cat)); seq++
            records.add(roll(seq, bob, bobDice)); seq++
            records.add(score(seq, bob, cat)); seq++
        }
        return records
    }

    @Test fun fullScriptedGameTotals() {
        val records = scriptedGame(listOf(1, 1, 1, 1, 1), listOf(6, 6, 6, 6, 6))
        val s = fold(records)
        assertEquals(YahtzeeStatus.FINISHED, s.status)
        assertEquals(26, s.scoresCompleted)
        assertNull(s.currentSeat)
        // Alice (all 1s): upper 5, lower 65, 1 bonus chip.
        assertEquals(5, s.totals[0].upper)
        assertEquals(0, s.totals[0].upperBonus)
        assertEquals(65, s.totals[0].lower)
        assertEquals(1, s.totals[0].bonusChips)
        assertEquals(170, s.totals[0].grand)
        // Bob (all 6s): upper 30, lower 140, 1 bonus chip.
        assertEquals(30, s.totals[1].upper)
        assertEquals(0, s.totals[1].upperBonus)
        assertEquals(140, s.totals[1].lower)
        assertEquals(1, s.totals[1].bonusChips)
        assertEquals(270, s.totals[1].grand)
        assertEquals(listOf(1, 1), s.bonusChips)
        assertEquals(listOf(1), s.winnerSeats)
        assertEquals(emptyList<String>(), s.invalidReasons)
        // Bench nextSeq is 53 for this 53-record chain.
        val g = GameFold.fold(gameIdHex, records)
        assertEquals(52L, g!!.lastSeq)
        assertEquals(53L, g.lastSeq + 1)
    }

    @Test fun fullScriptedGameTieReportsAllTiedSeats() {
        val s = fold(scriptedGame(listOf(1, 1, 1, 1, 1), listOf(1, 1, 1, 1, 1)))
        assertEquals(listOf(0, 1), s.winnerSeats)
    }

    @Test fun midGameTurnRollsAndDiceFromChain() {
        val s = fold(
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
                roll(2, alice, listOf(1, 2, 3, 4, 6), 0b01111),
            ),
        )
        assertEquals(0, s.currentSeat)
        assertEquals(2, s.rollsUsed)
        assertEquals(listOf(1, 2, 3, 4, 6), s.currentDice)
        assertEquals(YahtzeeStatus.PLAYING, s.status)
    }

    // MARK: - Fold parity through GameFold (wire shapes)

    @Test fun foldParityDecidedWinnerAndDraw() {
        val records = scriptedGame(listOf(1, 1, 1, 1, 1), listOf(6, 6, 6, 6, 6))
        val g = GameFold.fold(gameIdHex, records)
        assertEquals("yahtzee", g!!.gameKind)
        assertEquals(listOf(1), g.yahtzee!!.winnerSeats)
        assertEquals(bob, g.decidedWinnerHex)
        assertFalse(g.decidedDraw)
        assertFalse(g.finished)
        assertEquals(listOf(170, 270), g.yahtzee!!.totals.map { it.grand })

        val tied = scriptedGame(listOf(1, 1, 1, 1, 1), listOf(1, 1, 1, 1, 1))
        val tg = GameFold.fold(gameIdHex, tied)
        assertNull(tg!!.decidedWinnerHex)
        assertTrue(tg.decidedDraw)
        assertEquals(listOf(0, 1), tg.yahtzee!!.winnerSeats)
    }

    @Test fun foldParityRecordsSortBySeq() {
        // The bench fold sorts by seq; so does GameFold.
        val s = fold(
            listOf(
                roll(2, alice, listOf(1, 2, 3, 4, 6), 0b01111),
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
            ),
        )
        assertEquals(2, s.rollsUsed)
        assertEquals(listOf(1, 2, 3, 4, 6), s.currentDice)
        assertEquals(emptyList<String>(), s.invalidReasons)
    }

    @Test fun foldParityFinishAndResignRecords() {
        val finished = GameFold.fold(
            gameIdHex,
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)), score(2, alice, Yahtzee.Category.CHANCE),
                rec(3, "finish", alice, Hex.decode(bob)),
            ),
        )
        assertTrue(finished!!.finished)
        assertEquals(YahtzeeStatus.FINISHED, finished.yahtzee!!.status)
        assertEquals(bob, finished.winnerHex)

        val resigned = GameFold.fold(
            gameIdHex,
            listOf(
                setout(),
                roll(1, alice, listOf(1, 2, 3, 4, 5)),
                rec(2, "resign", alice),
            ),
        )
        assertEquals(YahtzeeStatus.RESIGNED, resigned!!.yahtzee!!.status)
        assertEquals(alice, resigned.yahtzee!!.resignedBy)
    }

    @Test fun turnRotationAcrossThreePlayers() {
        val carol = "55".repeat(32)
        val players = listOf(alice, bob, carol)
        val records = mutableListOf(setout(players = players))
        var seq = 1L
        for (actor in players) {
            records.add(roll(seq, actor, listOf(1, 2, 3, 4, 5))); seq++
            records.add(score(seq, actor, Yahtzee.Category.CHANCE)); seq++
        }
        val s = fold(records)
        assertEquals(3, s.scoresCompleted)
        assertEquals(0, s.currentSeat) // wrapped to seat 0
        assertEquals(listOf(15, 15, 15), s.totals.map { it.grand })
        assertEquals(emptyList<String>(), s.invalidReasons)
    }

    @Test fun upperBonusFoldedIntoGrandTotal() {
        var records: List<NodeClient.GameRecordRow> = listOf(setout())
        var seq = 1L
        val aliceDice = listOf(
            listOf(1, 1, 1, 2, 3), listOf(2, 2, 2, 1, 3), listOf(3, 3, 3, 1, 2),
            listOf(4, 4, 4, 1, 2), listOf(5, 5, 5, 1, 2), listOf(6, 6, 6, 1, 2),
        )
        val built = mutableListOf(setout())
        for ((turn, dice) in aliceDice.withIndex()) {
            built.add(roll(seq, alice, dice)); seq++
            built.add(score(seq, alice, turn)); seq++
            built.add(roll(seq, bob, listOf(1, 2, 3, 4, 6))); seq++
            built.add(score(seq, bob, turn)); seq++
        }
        records = built
        val s = fold(records)
        assertEquals(63, s.totals[0].upper)
        assertEquals(35, s.totals[0].upperBonus)
        assertEquals(63 + 35, s.totals[0].grand)
        assertEquals(emptyList<String>(), s.invalidReasons)
    }
}
