package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * Trivia night at the table: ten questions, everyone
 * answers on their own phone, the round closes when the
 * last answer lands (or anyone closes it after thirty
 * seconds). Scores are the fold's — every phone agrees.
 */
@Composable
internal fun TriviaBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val t = g.trivia
    if (t == null) {
        Text(
            "This trivia game did not fold — the questions are lost, but the company is still good.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    fun nameOf(hex: String): String =
        s.members.firstOrNull { it.pubkeyHex.equals(hex, ignoreCase = true) }?.username ?: "Someone"
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    var closeEnabled by remember(g.gameIdHex, t.round) { mutableStateOf(false) }
    LaunchedEffect(g.gameIdHex, t.round) {
        closeEnabled = false
        kotlinx.coroutines.delay(30_000)
        closeEnabled = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Scores", fontWeight = FontWeight.SemiBold)
            g.players.forEachIndexed { seat, hex ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (seat == mySeat) "${nameOf(hex)} (you)" else nameOf(hex))
                    Text(t.scores[seat].toString(), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (t.isOver) {
            val winner = t.winnerSeat
            Text(
                if (winner != null) "🏆 ${nameOf(g.players[winner])} wins the night!"
                else "A tie at the top — the night is shared.",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        } else {
            val question = t.currentQuestion
            if (question != null) {
                Text(
                    "Question ${t.round + 1} of ${win.tinyweb.wire.Trivia.QUESTION_COUNT}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(question.q, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val myAnswer = if (mySeat >= 0) t.answers[t.round][mySeat] else -1
                question.choices.forEachIndexed { i, choice ->
                    OutlinedButton(
                        onClick = { vm.games.postTriviaAnswer(g, i) },
                        enabled = myAnswer < 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (myAnswer == i) "✓ $choice" else choice)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${t.answeredCount} of ${g.players.size} answered",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconPillButton(Icons.Filled.Done, "Close the round", onClick = { vm.games.postTriviaClose(g) }, enabled = closeEnabled)
                }
                if (!closeEnabled) {
                    Text(
                        "The round can be closed once thirty seconds are up — or as soon as everyone has answered.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
