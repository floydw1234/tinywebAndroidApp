package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

internal fun gameStatusText(s: UiState, g: win.tinyweb.wire.FoldedGame): String {
    val meHex = s.identity?.memberHex()
    fun nameOf(hex: String?): String =
        hex?.let { h -> s.members.firstOrNull { it.pubkeyHex.equals(h, true) }?.username } ?: "Someone"
    val winner = g.winnerHex ?: g.decidedWinnerHex
    return when {
        g.finished || winner != null ->
            if (winner == null) "A draw." else "${nameOf(winner)} won."
        g.decidedDraw -> "A draw."
        g.gap -> "Waiting for moves to arrive from the box…"
        else -> {
            // "Your move." exactly when the table's dot says so (Attention).
            val toMove = g.players.getOrNull(g.seatToMove)
            val base = when {
                Attention.needsMyMove(g, meHex, s.games) -> "Your move."
                toMove.equals(meHex, ignoreCase = true) -> "Waiting for the others…"
                else -> "Waiting for ${nameOf(toMove)}…"
            }
            val c = g.chess
            if (c != null && win.tinyweb.wire.Chess.isInCheck(c.board, c.seatToMove)) {
                "Check — $base"
            } else {
                base
            }
        }
    }
}

/** Simple text/emoji-free mark for a game kind, shared by the table cards and the shelf tiles (iOS `gameIcon`). */
@Composable
private fun GameKindMark(gameKind: String) {
    if (gameKind == "chess") {
        Text("♞", style = MaterialTheme.typography.headlineMedium)
        return
    }
    val icon = when (gameKind) {
        "connectfour" -> Icons.Filled.ViewModule
        "dominoes" -> Icons.Filled.ViewColumn
        "backgammon" -> Icons.Filled.Casino
        "battleship" -> Icons.Filled.GpsFixed
        "crazyeights" -> Icons.Filled.Layers
        "telephone" -> Icons.Filled.Draw
        "tournament" -> Icons.Filled.EmojiEvents
        "trivia" -> Icons.Filled.HelpOutline
        "pictionary" -> Icons.Filled.Brush
        "yahtzee" -> Icons.Filled.Casino
        else -> Icons.Filled.GridView
    }
    Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
}

@Composable
private fun GameTableRow(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame, yourTurn: Boolean) {
    val names = g.players.map { hex ->
        s.members.firstOrNull { it.pubkeyHex.equals(hex, true) }?.username ?: "Someone"
    }
    val meHex = s.identity?.memberHex()
    val iPlay = meHex != null && g.players.any { it.equals(meHex, ignoreCase = true) }
    Card(onClick = { vm.games.openGame(g.gameIdHex) }, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameKindMark(g.gameKind)
            Column(Modifier.weight(1f)) {
                TitleWithDot(gameKindTitle(g.gameKind), NeedsYou.YOUR_TURN.takeIf { yourTurn }, maxLines = 1)
                Text(names.joinToString(" vs "), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Text(gameStatusText(s, g), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The iOS Play/Watch capsule is a label on this same
            // open-match action; there is no separate watch path.
            Text(
                if (iPlay) "Play" else "Watch",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


private data class GameShelfTile(val kind: String, val name: String, val caption: String)

/** The game shelf catalog, exactly the iOS `shelfTiles` (GameViews.swift): kind, name, player count and typical length. */
private val gameShelfTiles = listOf(
    GameShelfTile("checkers", "Checkers", "2 players · 10 min"),
    GameShelfTile("chess", "Chess", "2 players · 20 min"),
    GameShelfTile("connectfour", "Connect Four", "2 players · 5 min"),
    GameShelfTile("dominoes", "Dominoes", "2–4 players · 15 min"),
    GameShelfTile("backgammon", "Backgammon", "2 players · 15 min"),
    GameShelfTile("battleship", "Battleship", "2 players · 10 min"),
    GameShelfTile("crazyeights", "Crazy Eights", "2–5 players · 10 min"),
    GameShelfTile("telephone", "Drawing Telephone", "4+ players · 15 min"),
    GameShelfTile("pictionary", "Pictionary", "4+ players · 15 min"),
    GameShelfTile("yahtzee", "Yahtzee", "2–6 players · 20 min"),
)

@Composable
internal fun GameRoomScreen(vm: AppViewModel, s: UiState) {
    var pickingFor by remember { mutableStateOf<String?>(null) }
    var telephonePicks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickingTournamentKind by remember { mutableStateOf(false) }
    var tournamentBracketKind by remember { mutableStateOf("chess") }
    var tournamentPicks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var triviaPicks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var promptPicks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var yahtzeePicks by remember { mutableStateOf<Set<String>>(emptySet()) }
    Column(
        Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.goHouse() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Game Room", style = MaterialTheme.typography.titleLarge)
        }
        Text("On the table", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        // Finished games put themselves away (William,
        // Nov 20, 2026): the table holds only live games;
        // finished ones live on the trophy shelf.
        val onTable = s.games.filter { !it.finished }
        if (onTable.isEmpty()) {
            Text("No games on the table right now. Set one out and someone will wander over.")
        }
        val attention = s.attention()
        onTable.forEach { g -> GameTableRow(vm, s, g, yourTurn = attention.isYourTurn(g)) }
        Text("Game shelf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Tap one to set it out",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        gameShelfTiles.chunked(3).forEach { rowTiles ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                rowTiles.forEach { tile ->
                    Column(
                        Modifier.weight(1f).glass(RoundedCornerShape(20.dp)).clickable { pickingFor = tile.kind }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GameKindMark(tile.kind)
                        Text(tile.name, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            tile.caption,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                if (rowTiles.size < 3) {
                    repeat(3 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        // Charades stays off the shelf while the lobby is
        // voice-only (William, Nov 20, 2026) — it needs
        // a camera. The game itself stays in the code.
        Text("Group events", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.weight(1f).glass(RoundedCornerShape(16.dp)).clickable { pickingTournamentKind = true }
                    .padding(vertical = 10.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.EmojiEvents, contentDescription = null)
                Column {
                    Text("Tournament", fontWeight = FontWeight.Bold)
                    Text("Family cup", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.weight(1f).glass(RoundedCornerShape(16.dp)).clickable { pickingFor = "trivia" }
                    .padding(vertical = 10.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.HelpOutline, contentDescription = null)
                Column {
                    Text("Trivia night", fontWeight = FontWeight.Bold)
                    Text("Group quiz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val kind = pickingFor
        if (pickingTournamentKind) {
            Text("What is the cup played at?", fontWeight = FontWeight.SemiBold)
            for (cupKind in listOf("checkers", "chess", "connectfour", "dominoes", "backgammon", "battleship", "crazyeights")) {
                OutlinedButton(
                    onClick = {
                        tournamentBracketKind = cupKind
                        pickingTournamentKind = false
                        pickingFor = "tournament"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(gameKindTitle(cupKind)) }
            }
            IconButton(onClick = { pickingTournamentKind = false }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind == "tournament") {
            Text("Who's in the cup? Pick at least one other player — seeds go in pick order.", fontWeight = FontWeight.SemiBold)
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    OutlinedButton(
                        onClick = {
                            tournamentPicks = if (tournamentPicks.contains(m.pubkeyHex)) {
                                tournamentPicks - m.pubkeyHex
                            } else if (tournamentPicks.size < 5) {
                                tournamentPicks + m.pubkeyHex
                            } else {
                                tournamentPicks
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (tournamentPicks.contains(m.pubkeyHex)) "✓ ${m.username}" else m.username)
                    }
                }
            Button(
                onClick = {
                    val chosen = s.members.filter { tournamentPicks.contains(it.pubkeyHex) }
                    pickingFor = null
                    tournamentPicks = emptySet()
                    vm.games.setOutTournament(tournamentBracketKind, chosen)
                },
                enabled = tournamentPicks.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { IconText(Icons.Filled.PlayArrow, "Start the cup") }
            IconButton(onClick = { pickingFor = null; tournamentPicks = emptySet() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind == "trivia") {
            Text("Who's playing trivia? Pick at least one other player.", fontWeight = FontWeight.SemiBold)
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    OutlinedButton(
                        onClick = {
                            triviaPicks = if (triviaPicks.contains(m.pubkeyHex)) {
                                triviaPicks - m.pubkeyHex
                            } else if (triviaPicks.size < 5) {
                                triviaPicks + m.pubkeyHex
                            } else {
                                triviaPicks
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (triviaPicks.contains(m.pubkeyHex)) "✓ ${m.username}" else m.username)
                    }
                }
            Button(
                onClick = {
                    val chosen = s.members.filter { triviaPicks.contains(it.pubkeyHex) }
                    pickingFor = null
                    triviaPicks = emptySet()
                    vm.games.setOutTrivia(chosen)
                },
                enabled = triviaPicks.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { IconText(Icons.Filled.PlayArrow, "Start trivia night") }
            IconButton(onClick = { pickingFor = null; triviaPicks = emptySet() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind == "pictionary" || kind == "charades") {
            Text(
                if (kind == "pictionary") "Who's drawing? The game needs at least three players."
                else "Who's acting? The game needs at least three players.",
                fontWeight = FontWeight.SemiBold,
            )
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    OutlinedButton(
                        onClick = {
                            promptPicks = if (promptPicks.contains(m.pubkeyHex)) {
                                promptPicks - m.pubkeyHex
                            } else if (promptPicks.size < 5) {
                                promptPicks + m.pubkeyHex
                            } else {
                                promptPicks
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (promptPicks.contains(m.pubkeyHex)) "✓ ${m.username}" else m.username)
                    }
                }
            Button(
                onClick = {
                    val chosen = s.members.filter { promptPicks.contains(it.pubkeyHex) }
                    val theKind = kind
                    pickingFor = null
                    promptPicks = emptySet()
                    vm.games.setOutPromptGame(theKind, chosen)
                },
                enabled = promptPicks.size >= 2,
                modifier = Modifier.fillMaxWidth(),
            ) { IconText(Icons.Filled.PlayArrow, if (kind == "pictionary") "Start pictionary" else "Start charades") }
            IconButton(onClick = { pickingFor = null; promptPicks = emptySet() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind == "telephone") {
            Text("Who's playing? The books need at least three pairs of hands — pick at least two.", fontWeight = FontWeight.SemiBold)
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    OutlinedButton(
                        onClick = {
                            telephonePicks = if (telephonePicks.contains(m.pubkeyHex)) {
                                telephonePicks - m.pubkeyHex
                            } else if (telephonePicks.size < win.tinyweb.wire.Telephone.MAX_PLAYERS - 1) {
                                telephonePicks + m.pubkeyHex
                            } else {
                                telephonePicks
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (telephonePicks.contains(m.pubkeyHex)) "✓ ${m.username}" else m.username)
                    }
                }
            Button(
                onClick = {
                    val chosen = s.members.filter { telephonePicks.contains(it.pubkeyHex) }
                    pickingFor = null
                    telephonePicks = emptySet()
                    vm.games.setOutTelephone(chosen)
                },
                enabled = telephonePicks.size >= win.tinyweb.wire.Telephone.MIN_PLAYERS - 1,
                modifier = Modifier.fillMaxWidth(),
            ) { IconText(Icons.Filled.PlayArrow, "Pass out the books") }
            IconButton(onClick = { pickingFor = null; telephonePicks = emptySet() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind == "yahtzee") {
            Text("Who's rolling? Pick at least one other player — up to six can sit at the table.", fontWeight = FontWeight.SemiBold)
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    OutlinedButton(
                        onClick = {
                            yahtzeePicks = if (yahtzeePicks.contains(m.pubkeyHex)) {
                                yahtzeePicks - m.pubkeyHex
                            } else if (yahtzeePicks.size < 5) {
                                yahtzeePicks + m.pubkeyHex
                            } else {
                                yahtzeePicks
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (yahtzeePicks.contains(m.pubkeyHex)) "✓ ${m.username}" else m.username)
                    }
                }
            Button(
                onClick = {
                    val chosen = s.members.filter { yahtzeePicks.contains(it.pubkeyHex) }
                    pickingFor = null
                    yahtzeePicks = emptySet()
                    vm.games.setOutYahtzee(chosen)
                },
                enabled = yahtzeePicks.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { IconText(Icons.Filled.PlayArrow, "Start Yahtzee") }
            IconButton(onClick = { pickingFor = null; yahtzeePicks = emptySet() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        } else if (kind != null) {
            Text("Who are you playing?", fontWeight = FontWeight.SemiBold)
            s.members
                .filter { !it.pubkeyHex.equals(s.identity?.memberHex(), ignoreCase = true) }
                .forEach { m ->
                    Button(
                        onClick = {
                            pickingFor = null
                            when (kind) {
                                "chess" -> vm.games.setOutChess(m)
                                "connectfour" -> vm.games.setOutConnectFour(m)
                                "dominoes" -> vm.games.setOutDominoes(m)
                                "backgammon" -> vm.games.setOutBackgammon(m)
                                "battleship" -> vm.games.setOutBattleship(m)
                                "crazyeights" -> vm.games.setOutCrazyEights(m)
                                else -> vm.games.setOutCheckers(m)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(m.username)
                    }
                }
            IconButton(onClick = { pickingFor = null }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        }
        TrophyShelf(vm, s)
        s.gameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("Voice lobby", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val hasJoinedLobbyOnce = s.families.getOrNull(s.activeFamily)?.hasJoinedLobbyOnce == true
        if (!hasJoinedLobbyOnce) {
            Text(
                "Step in and talk while you play — a standing room, not a call. It never rings anyone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (s.inLobby) LobbyBar(vm, s) else GameRoomLobbyBar(vm, s)
    }
}

internal fun gameKindTitle(gameKind: String): String = when (gameKind) {
    "chess" -> "Chess"
    "checkers" -> "Checkers"
    "connectfour" -> "Connect Four"
    "dominoes" -> "Dominoes"
    "backgammon" -> "Backgammon"
    "battleship" -> "Battleship"
    "crazyeights" -> "Crazy Eights"
    "telephone" -> "Drawing Telephone"
    "tournament" -> "Family Cup"
    "trivia" -> "Trivia Night"
    "pictionary" -> "Pictionary"
    "charades" -> "Charades"
    "yahtzee" -> "Yahtzee"
    else -> gameKind.replaceFirstChar { it.uppercase() }
}
