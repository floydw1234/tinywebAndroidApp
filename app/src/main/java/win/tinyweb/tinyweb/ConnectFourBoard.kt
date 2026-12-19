package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

/**
 * The Connect Four grid: the classic blue frame, red for
 * seat 0 and yellow for seat 1. Both players see the same
 * board — it stands between them like the real thing, so it
 * never flips. Tap a column to drop.
 */
@Composable
internal fun ConnectFourBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val board = g.board ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val myTurn = !g.finished && mySeat >= 0 && g.seatToMove == mySeat
    val legal = win.tinyweb.wire.ConnectFour.legalColumns(board)
    Column(
        Modifier.fillMaxWidth()
            .background(Color(0xFF2657AD), RoundedCornerShape(10.dp))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (displayRow in 0 until win.tinyweb.wire.ConnectFour.ROWS) {
            val row = win.tinyweb.wire.ConnectFour.ROWS - 1 - displayRow
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (col in 0 until win.tinyweb.wire.ConnectFour.COLS) {
                    val piece = board[row * win.tinyweb.wire.ConnectFour.COLS + col]
                    Box(
                        Modifier.weight(1f).aspectRatio(1f)
                            .background(Color.White.copy(alpha = 0.92f), CircleShape)
                            .clickable(enabled = myTurn && legal.contains(col)) {
                                vm.games.makeConnectFourMove(g, col)
                            },
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        if (piece != win.tinyweb.wire.ConnectFour.EMPTY) {
                            Box(
                                Modifier.fillMaxSize(0.78f).background(
                                    if (win.tinyweb.wire.ConnectFour.seatOf(piece) == 0) {
                                        Color(0xFFD93333)
                                    } else {
                                        Color(0xFFFACC26)
                                    },
                                    CircleShape,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
    if (myTurn) {
        Text(
            "Your move — tap a column to drop.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
