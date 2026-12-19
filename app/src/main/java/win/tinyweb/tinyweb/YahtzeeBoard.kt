package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

private val yahtzeeDieFaces = listOf("⚀", "⚁", "⚂", "⚃", "⚄", "⚅")

/**
 * Yahtzee at the table (iOS YahtzeeBoardView): every
 * player's scorecard, the current turn's dice with hold
 * toggles, and roll and score actions gated by turn. The
 * dice values posted in a roll are generated here; the
 * fold recomputes every score from the chain, so all
 * phones agree.
 */
@Composable
internal fun YahtzeeBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val y = g.yahtzee
    if (y == null) {
        Text("This game did not fold — the scorecards are lost, but the company is still good.")
        return
    }
    val meHex = s.identity?.memberHex()
    val mySeat = meHex?.let { hex -> g.players.indexOfFirst { it.equals(hex, ignoreCase = true) } }?.takeIf { it >= 0 }
    fun nameOfSeat(seat: Int): String =
        g.players.getOrNull(seat)?.let { hex ->
            s.members.firstOrNull { it.pubkeyHex.equals(hex, true) }?.username
        } ?: "Someone"
    var holds by remember(g.gameIdHex) { mutableStateOf<Set<Int>>(emptySet()) }
    // A new roll (or a score ending the turn) clears the hold selection.
    androidx.compose.runtime.LaunchedEffect(g.lastSeq) {
        if (y.rollsUsed == 0) holds = emptySet()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (y.status) {
            win.tinyweb.wire.YahtzeeStatus.FINISHED -> {
                if (y.winnerSeats.size == 1) {
                    Text("🏆 ${nameOfSeat(y.winnerSeats[0])} wins!", fontWeight = FontWeight.Bold)
                } else if (y.winnerSeats.isNotEmpty()) {
                    Text("A tie at the top — the glory is shared.", fontWeight = FontWeight.Bold)
                }
            }
            win.tinyweb.wire.YahtzeeStatus.RESIGNED -> {
                Text("This game was resigned.", fontWeight = FontWeight.Bold)
            }
            win.tinyweb.wire.YahtzeeStatus.PLAYING -> {
                val myTurn = mySeat != null && mySeat == y.currentSeat
                val seat = y.currentSeat
                if (seat != null) {
                    Text(
                        if (myTurn) {
                            "Your turn — ${y.rollsUsed} of ${win.tinyweb.wire.Yahtzee.ROLLS_PER_TURN} rolls used"
                        } else {
                            "${nameOfSeat(seat)} is rolling — ${y.rollsUsed} of ${win.tinyweb.wire.Yahtzee.ROLLS_PER_TURN} rolls used"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val dice = y.currentDice
                if (dice != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dice.indices.forEach { i ->
                            val held = holds.contains(i)
                            Column(
                                Modifier.weight(1f).glass(RoundedCornerShape(10.dp))
                                    .clickable(
                                        enabled = myTurn && y.rollsUsed > 0 &&
                                            y.rollsUsed < win.tinyweb.wire.Yahtzee.ROLLS_PER_TURN,
                                    ) {
                                        holds = if (held) holds - i else holds + i
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(yahtzeeDieFaces[dice[i] - 1], style = MaterialTheme.typography.headlineLarge)
                                Text(
                                    if (held) "Held" else " ",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    if (myTurn && y.rollsUsed > 0 && y.rollsUsed < win.tinyweb.wire.Yahtzee.ROLLS_PER_TURN) {
                        Text(
                            "Tap dice to hold them, then roll again.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (myTurn) {
                    Text("Roll the dice to start your turn.")
                }
                Button(
                    onClick = {
                        val cur = y.currentDice
                        val rollDice: List<Int>
                        val holdMask: Int
                        if (y.rollsUsed == 0 || cur == null) {
                            rollDice = (0 until win.tinyweb.wire.Yahtzee.DICE_COUNT).map { (1..6).random() }
                            holdMask = 0
                        } else {
                            var mask = 0
                            rollDice = cur.mapIndexed { i, value ->
                                if (holds.contains(i)) {
                                    mask = mask or (1 shl i)
                                    value
                                } else {
                                    (1..6).random()
                                }
                            }
                            holdMask = mask
                        }
                        holds = emptySet()
                        vm.games.rollYahtzee(g, rollDice, holdMask)
                    },
                    enabled = myTurn && y.rollsUsed < win.tinyweb.wire.Yahtzee.ROLLS_PER_TURN,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (y.rollsUsed == 0) "Roll dice" else "Roll again") }
                if (myTurn && y.rollsUsed > 0 && dice != null && mySeat != null) {
                    val card = y.scorecards[mySeat]
                    Text("Score this roll", fontWeight = FontWeight.SemiBold)
                    (0 until win.tinyweb.wire.Yahtzee.CATEGORIES_PER_PLAYER).forEach { category ->
                        val used = card[category] != null
                        val jokerBlocked = !used && win.tinyweb.wire.Yahtzee.violatesJokerRule(dice, category, card)
                        OutlinedButton(
                            onClick = { vm.games.scoreYahtzee(g, category) },
                            enabled = !used && !jokerBlocked,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(win.tinyweb.wire.Yahtzee.CATEGORY_NAMES[category], Modifier.weight(1f))
                            when {
                                used -> Text("${card[category] ?: 0}")
                                jokerBlocked -> Text(
                                    "Joker: score the matching upper box",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                else -> Text(
                                    "${win.tinyweb.wire.Yahtzee.scoreCategory(dice, category, card)}",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
        Text("Scorecards", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        g.players.indices.forEach { seatIdx ->
            val card = y.scorecards[seatIdx]
            val totals = y.totals[seatIdx]
            Column(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(nameOfSeat(seatIdx), fontWeight = FontWeight.SemiBold)
                    if (seatIdx == mySeat) {
                        Text(" (you)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (seatIdx == y.currentSeat && y.status == win.tinyweb.wire.YahtzeeStatus.PLAYING) {
                        Text(
                            " rolling…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("${totals.grand}", fontWeight = FontWeight.Bold)
                }
                (0 until win.tinyweb.wire.Yahtzee.CATEGORIES_PER_PLAYER).forEach { category ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(win.tinyweb.wire.Yahtzee.CATEGORY_NAMES[category], Modifier.weight(1f))
                        Text(card[category]?.toString() ?: "—")
                    }
                    if (category == 5) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                "Upper bonus", Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (totals.upperBonus > 0) "${totals.upperBonus}" else "—",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (totals.bonusChips > 0) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            "Yahtzee bonus chips", Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "${totals.bonusChips} × ${win.tinyweb.wire.Yahtzee.BONUS_CHIP_POINTS}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    Text("Total", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text("${totals.grand}", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
