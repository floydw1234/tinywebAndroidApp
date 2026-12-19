package win.tinyweb.tinyweb

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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

@Composable
private fun DominoTileFace(
    a: Int,
    b: Int,
    small: Boolean,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .size(
                width = if (small) 40.dp else 52.dp,
                height = if (small) 26.dp else 36.dp,
            )
            .background(Color.White, RoundedCornerShape(6.dp))
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                } else {
                    Modifier.border(1.dp, Color.Black.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
                }
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(
            "$a", Modifier.weight(1f), color = Color.Black,
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold,
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(Color.Gray.copy(alpha = 0.4f)))
        Text(
            "$b", Modifier.weight(1f), color = Color.Black,
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold,
            style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
        )
    }
}

/**
 * The dominoes table: the chain across the middle, the other
 * player's tiles face down, and your hand below. Tap one of
 * your tiles, then tap the end it should land on. When
 * nothing matches, the draw and pass buttons appear on their
 * own.
 */
@Composable
internal fun DominoesBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val d = g.domino ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val myTurn = !g.finished && mySeat >= 0 && g.seatToMove == mySeat
    var selectedTile by remember(g.gameIdHex, g.lastSeq) { mutableStateOf<Int?>(null) }
    val otherSeat = if (mySeat == 0) 1 else 0
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (g.players.size == 2 && d.hands.indices.contains(otherSeat)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                d.hands[otherSeat].forEach { _ ->
                    Box(
                        Modifier.size(width = 12.dp, height = 20.dp)
                            .background(Color.Gray, RoundedCornerShape(3.dp)),
                    )
                }
                Text(
                    " ${d.hands[otherSeat].size} tiles",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (d.chain.isEmpty()) {
            Text(
                "No tiles down yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                d.chain.forEach { pair -> DominoTileFace(pair.first, pair.second, small = true) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Boneyard: ${d.boneyard.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val left = d.leftOpen
            val right = d.rightOpen
            if (left != null && right != null) {
                Text(
                    "Ends: $left · $right",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (mySeat >= 0 && d.hands.indices.contains(mySeat)) {
            Row(
                Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                d.hands[mySeat].forEach { tile ->
                    val f = win.tinyweb.wire.Dominoes.faces(tile)
                    DominoTileFace(
                        f.first, f.second, small = false,
                        selected = selectedTile == tile,
                        onClick = {
                            if (myTurn) {
                                selectedTile = if (selectedTile == tile) null else tile
                            }
                        },
                    )
                }
            }
            if (myTurn) {
                val playable = d.playableTiles(mySeat)
                val sel = selectedTile
                if (sel != null && playable.contains(sel)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (d.chain.isEmpty()) {
                            Button(onClick = {
                                selectedTile = null
                                vm.games.makeDominoMove(g, win.tinyweb.wire.Dominoes.Move(sel, 0))
                            }) { IconText(Icons.Filled.PlayArrow, "Lead with it") }
                        } else {
                            if (d.canPlay(mySeat, sel, 0)) {
                                Button(onClick = {
                                    selectedTile = null
                                    vm.games.makeDominoMove(g, win.tinyweb.wire.Dominoes.Move(sel, 0))
                                }) { IconText(Icons.Filled.PlayArrow, "Play left") }
                            }
                            if (d.canPlay(mySeat, sel, 1)) {
                                Button(onClick = {
                                    selectedTile = null
                                    vm.games.makeDominoMove(g, win.tinyweb.wire.Dominoes.Move(sel, 1))
                                }) { IconText(Icons.Filled.PlayArrow, "Play right") }
                            }
                        }
                        IconButton(onClick = { selectedTile = null }) { Icon(Icons.Filled.Undo, contentDescription = "Put it back") }
                    }
                } else if (playable.isEmpty()) {
                    if (d.boneyard.isNotEmpty()) {
                        Button(onClick = {
                            vm.games.makeDominoMove(
                                g,
                                win.tinyweb.wire.Dominoes.Move(win.tinyweb.wire.Dominoes.DRAW_ACTION),
                            )
                        }) { IconText(Icons.Filled.Add, "Draw a tile") }
                    } else {
                        Button(onClick = {
                            vm.games.makeDominoMove(
                                g,
                                win.tinyweb.wire.Dominoes.Move(win.tinyweb.wire.Dominoes.PASS_ACTION),
                            )
                        }) { IconText(Icons.Filled.SkipNext, "Pass") }
                    }
                } else {
                    Text(
                        "Your move — tap one of your tiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
