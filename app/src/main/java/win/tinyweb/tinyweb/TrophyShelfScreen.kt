package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * The trophy shelf: wins counted from the folded history
 * — no records of its own, the games are the truth.
 * Telephone books crown nobody.
 */
private data class TrophyShelfData(
    val leaderLine: String?,
    val lines: List<Pair<String, String>>,
    val recentResults: List<String>,
)

private fun trophyShelfData(s: UiState): TrophyShelfData {
    val finished = s.games.filter { it.finished && it.gameKind != "telephone" }
    val totals = mutableMapOf<String, Int>()
    val byKind = mutableMapOf<String, MutableMap<String, Int>>()
    for (g in finished) {
        val w = g.winnerHex ?: continue
        totals[w] = (totals[w] ?: 0) + 1
        val board = byKind.getOrPut(g.gameKind) { mutableMapOf() }
        board[w] = (board[w] ?: 0) + 1
    }
    fun nameOf(hex: String): String =
        s.members.firstOrNull { it.pubkeyHex.equals(hex, ignoreCase = true) }?.username ?: "Someone"
    val leader = totals.maxByOrNull { it.value }
    val leaderLine = if (leader != null && leader.value > 0) {
        "🏆 ${nameOf(leader.key)} leads the family cup — ${leader.value} wins"
    } else null
    val lines = byKind.toSortedMap().map { (kind, board) ->
        kind to board.entries.sortedByDescending { it.value }
            .joinToString(" · ") { "${nameOf(it.key)} ${it.value}" }
    }
    val recentResults = finished.take(3).map { g ->
        val w = g.winnerHex
        if (w != null) {
            val loser = g.players.firstOrNull { !it.equals(w, ignoreCase = true) }
            "${gameKindTitle(g.gameKind)} — ${nameOf(w)} beat ${loser?.let { nameOf(it) } ?: "the table"}"
        } else {
            "${gameKindTitle(g.gameKind)} — a draw"
        }
    }
    return TrophyShelfData(leaderLine, lines, recentResults)
}

/** Compact trophy card in the Game Room: the leader line and See all only (iOS `trophySection`). */
@Composable
internal fun TrophyShelf(vm: AppViewModel, s: UiState) {
    val finished = s.games.filter { it.finished && it.gameKind != "telephone" }
    if (finished.isEmpty()) return
    val data = trophyShelfData(s)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Trophy shelf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            data.leaderLine?.let { Text(it, fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = { vm.games.openTrophyShelf() }) { Text("See all") }
        }
    }
}

/**
 * Full trophy shelf: standings and recent results, one tap
 * down from the compact card in the Game Room. Content is the
 * existing rendering, moved unchanged from the room
 * (iOS `TrophyShelfDetailView`).
 */
@Composable
internal fun TrophyShelfDetailScreen(vm: AppViewModel, s: UiState) {
    val data = trophyShelfData(s)
    Column(
        Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.games.backToRoom() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Trophy shelf", style = MaterialTheme.typography.titleLarge)
        }
        data.leaderLine?.let { Text(it, fontWeight = FontWeight.SemiBold) }
        for ((kind, text) in data.lines) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(gameKindTitle(kind))
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        for (result in data.recentResults) {
            Text(
                result,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
