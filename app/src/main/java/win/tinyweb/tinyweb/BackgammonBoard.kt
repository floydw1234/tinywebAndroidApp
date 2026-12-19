package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

@Composable
private fun BackgammonCheckerDot(seat: Int) {
    Box(
        Modifier.size(20.dp)
            .background(
                if (seat == 0) Color(0xFF291C17) else Color(0xFFFCF7EB),
                CircleShape,
            )
            .border(1.dp, Color.Black.copy(alpha = 0.35f), CircleShape),
    )
}

@Composable
private fun BackgammonPointCell(
    modifier: Modifier,
    state: win.tinyweb.wire.BackgammonState,
    point: Int,
    top: Boolean,
    isFrom: Boolean,
    isTarget: Boolean,
    onTap: () -> Unit,
) {
    val v = state.points[point]
    val seat = if (v > 0) 0 else 1
    val n = kotlin.math.abs(v)
    Column(
        modifier.height(118.dp)
            .background(
                if (point % 2 == 0) Color(0xFFF0E4CF) else Color(0xFF9E8C78),
                RoundedCornerShape(4.dp),
            )
            .then(
                when {
                    isTarget -> Modifier.border(2.dp, Color(0xFF2E7D32), RoundedCornerShape(4.dp))
                    isFrom -> Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                    else -> Modifier
                }
            )
            .clickable { onTap() }
            .padding(vertical = 2.dp),
        verticalArrangement = if (top) Arrangement.Top else Arrangement.Bottom,
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        if (!top && n > 5) BackgammonCountBadge(n - 5)
        repeat(minOf(n, 5)) { BackgammonCheckerDot(seat) }
        if (top && n > 5) BackgammonCountBadge(n - 5)
    }
}

@Composable
private fun BackgammonCountBadge(extra: Int) {
    Text(
        "+$extra",
        color = Color.Black,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(50))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/**
 * The backgammon board, from your side of the table: your
 * home board is the bottom-right quadrant, and the board
 * turns around for the other seat. Tap one of your checkers
 * (or the bar), then tap a lit point. The dice left to play
 * sit under the board; when none of them can move, End turn
 * appears on its own.
 */
@Composable
internal fun BackgammonBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val state = g.backgammon ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val myTurn = !g.finished && mySeat >= 0 && g.seatToMove == mySeat &&
        win.tinyweb.wire.Backgammon.winner(state) == null
    val legal = win.tinyweb.wire.Backgammon.legalMoves(state)
    var selectedFrom by remember(g.gameIdHex, g.lastSeq) { mutableStateOf<Int?>(null) }
    val topRow = if (mySeat == 1) (0..11).toList() else (12..23).toList()
    val bottomRow = if (mySeat == 1) (23 downTo 12).toList() else (11 downTo 0).toList()
    fun post(move: win.tinyweb.wire.Backgammon.Move) {
        selectedFrom = null
        vm.games.makeBackgammonMove(g, move)
    }
    fun tap(point: Int) {
        if (!myTurn) return
        val from = selectedFrom
        if (from != null && legal.any { it.from == from && it.to == point }) {
            post(win.tinyweb.wire.Backgammon.Move(from, point))
            return
        }
        if (win.tinyweb.wire.Backgammon.count(state, point, mySeat) > 0) {
            selectedFrom = if (selectedFrom == point) null else point
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Bar: ● ${state.bar[0]} · ○ ${state.bar[1]}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Off: ● ${state.off[0]} · ○ ${state.off[1]}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                topRow.forEach { point ->
                    BackgammonPointCell(
                        Modifier.weight(1f), state, point, top = true,
                        isFrom = selectedFrom == point,
                        isTarget = selectedFrom != null &&
                            legal.any { it.from == selectedFrom && it.to == point },
                        onTap = { tap(point) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                bottomRow.forEach { point ->
                    BackgammonPointCell(
                        Modifier.weight(1f), state, point, top = false,
                        isFrom = selectedFrom == point,
                        isTarget = selectedFrom != null &&
                            legal.any { it.from == selectedFrom && it.to == point },
                        onTap = { tap(point) },
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            state.remaining.forEach { die ->
                Box(
                    Modifier.size(30.dp)
                        .background(Color.White, RoundedCornerShape(6.dp))
                        .border(1.dp, Color.Black.copy(alpha = 0.3f), RoundedCornerShape(6.dp)),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    Text("$die", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.weight(1f))
            if (myTurn) {
                val from = selectedFrom
                if (legal.any { it.from == win.tinyweb.wire.Backgammon.BAR_FROM }) {
                    OutlinedButton(onClick = {
                        selectedFrom =
                            if (selectedFrom == win.tinyweb.wire.Backgammon.BAR_FROM) null
                            else win.tinyweb.wire.Backgammon.BAR_FROM
                    }) {
                        IconText(Icons.Filled.PlayArrow, if (selectedFrom == win.tinyweb.wire.Backgammon.BAR_FROM) "Entering…" else "Enter from the bar")
                    }
                }
                if (from != null && legal.any {
                        it.from == from && it.to == win.tinyweb.wire.Backgammon.OFF_TO
                    }
                ) {
                    Button(onClick = {
                        post(win.tinyweb.wire.Backgammon.Move(from, win.tinyweb.wire.Backgammon.OFF_TO))
                    }) { IconText(Icons.Filled.Done, "Bear off") }
                }
                if (!win.tinyweb.wire.Backgammon.canMove(state)) {
                    Button(onClick = {
                        selectedFrom = null
                        vm.games.endBackgammonTurn(g)
                    }) { IconText(Icons.Filled.SkipNext, "End turn") }
                } else if (selectedFrom == null) {
                    Text(
                        "Tap one of your checkers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
