package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * Pictionary and charades at the table — one board, two
 * ways to perform. The performer sees the prompt (and,
 * for pictionary, the drawing pad); everyone else
 * guesses in writing. Charades is acted out on the lobby
 * video — this board carries the prompt and the guesses.
 */
@Composable
internal fun PromptGameBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val pg = g.promptGame
    if (pg == null) {
        Text(
            "This game did not fold — the prompts are lost, but the company is still good.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val isPictionary = g.gameKind == "pictionary"
    fun nameOf(seat: Int): String {
        val hex = g.players.getOrNull(seat) ?: return "Someone"
        return s.members.firstOrNull { it.pubkeyHex.equals(hex, ignoreCase = true) }?.username ?: "Someone"
    }
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    var guess by remember(g.gameIdHex, pg.turn) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Scores", fontWeight = FontWeight.SemiBold)
            g.players.forEachIndexed { seat, _ ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (seat == mySeat) "${nameOf(seat)} (you)" else nameOf(seat))
                    Text(pg.scores[seat].toString(), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (pg.isOver) {
            val winner = pg.winnerSeat
            Text(
                if (winner != null) "🏆 ${nameOf(winner)} wins!"
                else "A tie at the top — the glory is shared.",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        } else {
            val performer = pg.performerSeat
            val iPerform = mySeat == performer
            Text(
                "Turn ${pg.turn + 1} of ${pg.prompts.size} — " +
                    (if (iPerform) "you are " else "${nameOf(performer)} is ") +
                    (if (isPictionary) "drawing" else "acting"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (iPerform) {
                val prompt = pg.currentPrompt
                if (prompt != null) {
                    Text(
                        if (isPictionary) "Your word:" else "Your prompt — act it out on the lobby video:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(prompt, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                if (isPictionary) {
                    TelephoneDrawPad(
                        onDone = { png -> vm.games.postPromptDrawing(g, png) },
                        buttonText = "Show the drawing",
                    )
                    Text(
                        "Post the drawing as it grows — everyone watches it take shape.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconPillButton(Icons.Filled.Flag, "Give up this turn", onClick = { vm.games.postPromptGiveUp(g) })
            } else {
                if (isPictionary) {
                    val blobId = pg.drawingBlobIdHex
                    if (blobId != null) {
                        TelephoneDrawingImage(vm, blobId)
                    } else {
                        Text(
                            "The drawing will appear here as soon as it is posted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        "Watch ${nameOf(performer)} on the lobby video and guess what they're acting out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        guess, { guess = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Your guess…") },
                        singleLine = true,
                    )
                    FilledIconButton(
                        enabled = !s.busy && guess.isNotBlank(),
                        onClick = {
                            val sent = guess
                            vm.games.postPromptGuess(g, sent) { if (guess == sent) guess = "" }
                        },
                        shape = CircleShape,
                    ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Guess") }
                }
            }
            if (pg.turnGuesses.isNotEmpty()) {
                Text("Guesses so far", fontWeight = FontWeight.SemiBold)
                for (tg in pg.turnGuesses) {
                    Text("${nameOf(tg.seat)}: ${tg.text}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
