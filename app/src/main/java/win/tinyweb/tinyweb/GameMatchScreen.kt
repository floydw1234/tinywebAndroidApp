package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape

@Composable
internal fun GameMatchScreen(vm: AppViewModel, s: UiState) {
    val g = s.games.firstOrNull { it.gameIdHex == s.openGameIdHex }
    var chatText by remember { mutableStateOf("") }
    var confirmResign by remember { mutableStateOf(false) }
    Column(
        Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.games.backToRoom() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(gameKindTitle(g?.gameKind ?: "checkers"), style = MaterialTheme.typography.titleLarge)
        }
        if (g == null) {
            Text("This game is not on the box yet — head back to the Game Room and it will catch up.")
        } else {
            val meHex = s.identity?.memberHex()
            val names = g.players.map { hex ->
                s.members.firstOrNull { it.pubkeyHex.equals(hex, true) }?.username ?: "Someone"
            }
            Text(names.joinToString("  vs  "), fontWeight = FontWeight.SemiBold)
            Text(gameStatusText(s, g), color = MaterialTheme.colorScheme.primary)
            when (g.gameKind) {
                "chess" -> ChessBoard(vm, s, g)
                "connectfour" -> ConnectFourBoard(vm, s, g)
                "dominoes" -> DominoesBoard(vm, s, g)
                "backgammon" -> BackgammonBoard(vm, s, g)
                "battleship" -> BattleshipBoard(vm, s, g)
                "crazyeights" -> CrazyEightsBoard(vm, s, g)
                "telephone" -> TelephoneBoard(vm, s, g)
                "tournament" -> TournamentBoard(vm, s, g)
                "trivia" -> TriviaBoard(vm, s, g)
                "pictionary" -> PromptGameBoard(vm, s, g)
                "charades" -> PromptGameBoard(vm, s, g)
                "yahtzee" -> YahtzeeBoard(vm, s, g)
                else -> CheckersBoard(vm, s, g)
            }
            val iPlay = g.players.any { it.equals(meHex, ignoreCase = true) }
            if (iPlay && !g.finished) {
                if (confirmResign) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { confirmResign = false; vm.games.resignGame(g) }) { IconText(Icons.Filled.Flag, "Yes, resign") }
                        IconPillButton(Icons.Filled.PlayArrow, "Keep playing", onClick = { confirmResign = false })
                    }
                } else {
                    IconPillButton(Icons.Filled.Flag, "Resign", onClick = { confirmResign = true })
                }
            }
            s.gameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            // One-tap reactions for anyone watching — they
            // ride the game chat, like anything said at the
            // table.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (emoji in listOf("👏", "😮", "😂", "🔥")) {
                    OutlinedButton(
                        onClick = { vm.games.sendGameChat(g.gameIdHex, emoji) },
                        modifier = Modifier.weight(1f),
                    ) { Text(emoji) }
                }
            }
            Text("Talk at the table", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (s.gameChat.isEmpty()) {
                Text(
                    "Nothing yet — say good game.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            s.gameChat.forEach { line ->
                val who = s.members.firstOrNull { it.pubkeyHex.equals(line.memberPubkey, true) }?.username ?: "Someone"
                val mine = line.memberPubkey.equals(meHex, ignoreCase = true)
                Text("${if (mine) "You" else who}: ${line.text}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    chatText, { chatText = it },
                    label = { Text("Message") },
                    modifier = Modifier.weight(1f), singleLine = true,
                )
                FilledIconButton(
                    onClick = { val sent = chatText; vm.games.sendGameChat(g.gameIdHex, sent) { if (chatText == sent) chatText = "" } },
                    enabled = !s.isSendingGameChat && chatText.isNotBlank(),
                    shape = CircleShape,
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
            }
            Text("Voice lobby", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (s.inLobby) {
                LobbyBar(vm, s)
            } else {
                GameRoomLobbyBar(vm, s)
            }
        }
    }
}
