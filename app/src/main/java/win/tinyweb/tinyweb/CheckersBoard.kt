package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color

@Composable
internal fun CheckersBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val board = g.board ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val myTurn = !g.finished && mySeat >= 0 && g.seatToMove == mySeat
    val legal = remember(g.gameIdHex, g.lastSeq, myTurn) {
        if (myTurn) win.tinyweb.wire.Checkers.legalMoves(board, mySeat) else emptyList()
    }
    var path by remember(g.gameIdHex, g.lastSeq) { mutableStateOf<List<Int>>(emptyList()) }
    val nextSquares = remember(path, legal) {
        if (path.isEmpty()) legal.map { it.first() }.toSet()
        else legal.filter { it.size > path.size && it.subList(0, path.size) == path }
            .map { it[path.size] }.toSet()
    }
    fun tap(sq: Int) {
        if (!myTurn || sq < 0) return
        if (path.isNotEmpty() && sq == path.first()) { path = emptyList(); return }
        val candidate = path + sq
        val completions = legal.filter {
            it.size >= candidate.size && it.subList(0, candidate.size) == candidate
        }
        if (completions.isEmpty()) {
            if (legal.any { it.first() == sq }) path = listOf(sq)
            return
        }
        path = candidate
        val isComplete = legal.any { it == path } &&
            legal.none { it.size > path.size && it.subList(0, path.size) == path }
        if (isComplete) {
            vm.games.makeGameMove(g, path)
            path = emptyList()
        }
    }
    // My pieces sit at the bottom; spectators see seat 0 at the bottom.
    val flip = mySeat == 1
    Column(Modifier.fillMaxWidth().border(2.dp, MaterialTheme.colorScheme.outline)) {
        for (displayRow in 0..7) {
            val row = if (flip) 7 - displayRow else displayRow
            Row(Modifier.fillMaxWidth()) {
                for (displayCol in 0..7) {
                    val col = if (flip) 7 - displayCol else displayCol
                    val sq = win.tinyweb.wire.Checkers.squareAt(row, col)
                    val inPath = sq >= 0 && path.contains(sq)
                    val isNext = sq >= 0 && nextSquares.contains(sq)
                    val bg = when {
                        inPath -> Color(0xFF8BC34A)
                        sq >= 0 -> Color(0xFFB58863)
                        else -> Color(0xFFF0D9B5)
                    }
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).background(bg)
                            .clickable(enabled = myTurn && sq >= 0) { tap(sq) },
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        if (isNext && !inPath) {
                            Box(
                                Modifier.size(10.dp).background(
                                    Color(0xFF33691E).copy(alpha = 0.55f), CircleShape,
                                ),
                            )
                        }
                        if (sq >= 0) {
                            val piece = board[sq]
                            if (piece != win.tinyweb.wire.Checkers.EMPTY) {
                                val seat = win.tinyweb.wire.Checkers.seatOf(piece)
                                val king = win.tinyweb.wire.Checkers.isKing(piece)
                                Box(
                                    Modifier.size(34.dp)
                                        .background(
                                            if (seat == 0) Color(0xFF3E2723) else Color(0xFFFFF8E1),
                                            CircleShape,
                                        )
                                        .border(
                                            2.dp,
                                            if (seat == 0) Color(0xFF1B100D) else Color(0xFFBCAAA4),
                                            CircleShape,
                                        ),
                                    contentAlignment = androidx.compose.ui.Alignment.Center,
                                ) {
                                    if (king) {
                                        Text(
                                            "K",
                                            color = if (seat == 0) Color(0xFFFFD54F) else Color(0xFF8D6E63),
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (myTurn) {
        Text(
            if (path.isEmpty()) "Your move — tap one of your pieces."
            else "Keep tapping the squares your piece lands on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
