package win.tinyweb.tinyweb

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

private val EIGHTS_RANKS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
private val EIGHTS_SUITS = listOf("♠", "♥", "♦", "♣")

@Composable
private fun EightsCardFace(card: Int, large: Boolean) {
    val suit = win.tinyweb.wire.CrazyEights.suit(card)
    val red = suit == 1 || suit == 2
    Box(
        Modifier
            .width(if (large) 64.dp else 46.dp)
            .height(if (large) 88.dp else 64.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Text(
                EIGHTS_RANKS[win.tinyweb.wire.CrazyEights.rank(card)],
                fontWeight = FontWeight.Bold,
                color = if (red) Color(0xFFC62828) else MaterialTheme.colorScheme.onSurface,
                style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            )
            Text(
                EIGHTS_SUITS[suit],
                color = if (red) Color(0xFFC62828) else MaterialTheme.colorScheme.onSurface,
                style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/**
 * Crazy Eights: the phones shuffle together on their own,
 * then you play your hand. Only
 * your own cards are shown — the other hand is a count.
 */
@Composable
internal fun CrazyEightsBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val ce = g.crazyEights ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    var pendingEight by remember(g.gameIdHex) { mutableStateOf<Int?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val cheat = ce.cheatSeat
        if (cheat != null) {
            Text(
                if (cheat == mySeat) {
                    "Your phone's shuffle didn't check out, so the win goes to them."
                } else {
                    "Their shuffle didn't check out, so the win is yours."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (!ce.dealt) {
            // The shuffle runs itself in the background (GamesController's
            // duties); nobody needs to know about salts.
            val lost = mySeat >= 0 && ce.commits[mySeat] != null && ce.salts[mySeat] == null &&
                vm.games.crazySalt(g.gameIdHex) == null
            Text(
                when {
                    lost -> "This phone lost its half of the shuffle, so these cards can't be dealt. Resigning is the clean exit."
                    mySeat >= 0 && ce.commits[1 - mySeat] == null -> "Waiting for them to open the game…"
                    else -> "Shuffling the deck…"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val seat = if (mySeat >= 0) mySeat else 0
            val other = 1 - seat
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    Text("Discard", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val top = ce.topCard
                    if (top != null) EightsCardFace(top, large = true)
                    val topNow = ce.topCard
                    if (topNow != null && ce.currentSuit != win.tinyweb.wire.CrazyEights.suit(topNow)) {
                        Text(
                            "Suit is ${EIGHTS_SUITS[ce.currentSuit]}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("They hold ${ce.hands[other].size} cards")
                    Text(
                        "Stock: ${ce.stock.size}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        when {
                            g.finished -> "Game over."
                            ce.turnSeat == seat && ce.playableCards(seat).isEmpty() -> "Nothing you can play."
                            ce.turnSeat == seat -> "Your play — tap a lit card."
                            else -> "Waiting for their play."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val eight = pendingEight
            if (eight != null) {
                Text("An 8 is wild — name the new suit:", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (suit in 0..3) {
                        OutlinedButton(
                            onClick = {
                                pendingEight = null
                                vm.games.playCrazyCard(g, eight, suit)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(EIGHTS_SUITS[suit]) }
                    }
                }
            }
            Text("Your hand", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (card in ce.hands[seat]) {
                    val playable = ce.turnSeat == seat && ce.playableCards(seat).contains(card)
                    Box(
                        Modifier
                            .clickable(enabled = playable) {
                                if (win.tinyweb.wire.CrazyEights.isEight(card)) {
                                    pendingEight = card
                                } else {
                                    vm.games.playCrazyCard(g, card, null)
                                }
                            }
                            .then(if (playable || ce.turnSeat != seat) Modifier else Modifier.alpha(0.45f)),
                    ) {
                        EightsCardFace(card, large = false)
                    }
                }
            }
            if (ce.turnSeat == seat && ce.playableCards(seat).isEmpty()) {
                // An empty stock is refilled from the pile as part of the
                // draw; passing is only for when nothing is left to shuffle.
                if (ce.canDraw) {
                    OutlinedButton(onClick = { vm.games.drawCrazyCard(g) }, modifier = Modifier.fillMaxWidth()) {
                        IconText(Icons.Filled.Add, "Draw a card")
                    }
                } else {
                    OutlinedButton(onClick = { vm.games.passCrazy(g) }, modifier = Modifier.fillMaxWidth()) {
                        IconText(Icons.Filled.SkipNext, "No play — pass")
                    }
                }
            }
        }
    }
}
