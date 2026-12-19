package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * The family cup bracket: rounds of pairings, each one
 * linked to its match game. Play a pairing right from
 * here — the match is an ordinary game, and the bracket
 * advances itself from the match's own finish.
 */
@Composable
internal fun TournamentBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val kind = g.tournamentKind
    if (kind == null) {
        Text(
            "This cup's bracket did not survive the trip — the games themselves are all still on the table.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    fun nameOf(seat: Int): String {
        val hex = g.players.getOrNull(seat) ?: return "Someone"
        return s.members.firstOrNull { it.pubkeyHex.equals(hex, ignoreCase = true) }?.username ?: "Someone"
    }
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val rounds = win.tinyweb.wire.Tournament.linkAndAdvance(g.players, kind, g.createdAt, s.games)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "A ${gameKindTitle(kind)} cup, single elimination.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val champ = win.tinyweb.wire.Tournament.champion(rounds)
        if (champ != null) {
            Text(
                "🏆 ${nameOf(champ)} takes the cup!",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        rounds.forEachIndexed { r, matches ->
            Text(
                when {
                    r == rounds.size - 1 -> "The final"
                    r == rounds.size - 2 -> "Semifinals"
                    else -> "Round ${r + 1}"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            for (match in matches) {
                TournamentMatchRow(vm, s, g, kind, match, mySeat) { seat -> nameOf(seat) }
            }
        }
    }
}

@Composable
private fun TournamentMatchRow(
    vm: AppViewModel,
    s: UiState,
    cup: win.tinyweb.wire.FoldedGame,
    kind: String,
    match: win.tinyweb.wire.BracketMatch,
    mySeat: Int,
    nameOf: (Int) -> String,
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val a = match.seedA
        val b = match.seedB
        if (match.isBye) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(nameOf(a ?: b ?: -1), fontWeight = FontWeight.SemiBold)
                Text(
                    "a bye into the next round",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (a != null && b != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${nameOf(a)} vs ${nameOf(b)}",
                    fontWeight = if (match.winnerSeed != null) FontWeight.SemiBold else FontWeight.Normal,
                )
                val w = match.winnerSeed
                Text(
                    when {
                        w != null -> "${nameOf(w)} won"
                        match.drew -> "drew"
                        match.matchGameIdHex != null -> "playing now"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val linkedId = match.matchGameIdHex
            if (linkedId != null && match.winnerSeed == null && !match.drew) {
                OutlinedButton(onClick = { vm.games.openGame(linkedId) }, modifier = Modifier.fillMaxWidth()) {
                    IconText(Icons.Filled.PlayArrow, "Go to the match")
                }
            }
            if (match.winnerSeed == null && (linkedId == null || match.drew) &&
                mySeat >= 0 && (mySeat == a || mySeat == b)
            ) {
                val otherSeat = if (mySeat == a) b else a
                val other = s.members.firstOrNull {
                    it.pubkeyHex.equals(cup.players.getOrNull(otherSeat), ignoreCase = true)
                }
                if (other != null) {
                    Button(
                        onClick = {
                            when (kind) {
                                "chess" -> vm.games.setOutChess(other)
                                "connectfour" -> vm.games.setOutConnectFour(other)
                                "dominoes" -> vm.games.setOutDominoes(other)
                                "backgammon" -> vm.games.setOutBackgammon(other)
                                "battleship" -> vm.games.setOutBattleship(other)
                                "crazyeights" -> vm.games.setOutCrazyEights(other)
                                else -> vm.games.setOutCheckers(other)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        IconText(Icons.Filled.PlayArrow, if (match.drew) "Set out the rematch" else "Play this match")
                    }
                }
            }
        } else {
            Text(
                "Waiting on the round before this one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
