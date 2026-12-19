package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color

/** Filled glyphs for Black, outline glyphs for White — the
 *  color and the outline together carry the side. */
private fun chessGlyph(piece: Int): String {
    val white = win.tinyweb.wire.Chess.seatOf(piece) == 0
    return when (win.tinyweb.wire.Chess.kindOf(piece)) {
        win.tinyweb.wire.Chess.PAWN -> if (white) "♙" else "♟"
        win.tinyweb.wire.Chess.KNIGHT -> if (white) "♘" else "♞"
        win.tinyweb.wire.Chess.BISHOP -> if (white) "♗" else "♝"
        win.tinyweb.wire.Chess.ROOK -> if (white) "♖" else "♜"
        win.tinyweb.wire.Chess.QUEEN -> if (white) "♕" else "♛"
        win.tinyweb.wire.Chess.KING -> if (white) "♔" else "♚"
        else -> ""
    }
}

/**
 * The chess board. My pieces sit at the bottom; spectators see
 * White at the bottom. Tap a piece and its legal targets light
 * up; tap a target to move. Promotion asks which piece, inline.
 * Castling is the king's two-square tap — simply one of his
 * legal moves.
 */
@Composable
internal fun ChessBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val state = g.chess ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    val myTurn = !g.finished && mySeat >= 0 && state.seatToMove == mySeat
    var selected by remember(g.gameIdHex, g.lastSeq) { mutableStateOf<Int?>(null) }
    var pendingPromo by remember(g.gameIdHex, g.lastSeq) { mutableStateOf<win.tinyweb.wire.Chess.Move?>(null) }
    val targets = remember(state, selected, myTurn) {
        val sel = selected
        if (myTurn && sel != null) win.tinyweb.wire.Chess.legalMoves(state, sel) else emptyList()
    }
    fun post(move: win.tinyweb.wire.Chess.Move) {
        selected = null
        pendingPromo = null
        vm.games.makeChessMove(g, move)
    }
    fun tap(sq: Int) {
        if (!myTurn) return
        if (sq == selected) { selected = null; pendingPromo = null; return }
        if (selected != null) {
            val hits = targets.filter { it.to == sq }
            if (hits.size == 1) { post(hits[0]); return }
            if (hits.size > 1) { pendingPromo = hits[0]; return }
        }
        if (win.tinyweb.wire.Chess.seatOf(state.board[sq]) == mySeat) {
            selected = sq
            pendingPromo = null
        }
    }
    // My pieces sit at the bottom; spectators see White at the bottom.
    val flip = mySeat == 1
    Column(Modifier.fillMaxWidth().border(2.dp, MaterialTheme.colorScheme.outline)) {
        for (displayRow in 0..7) {
            val row = if (flip) displayRow else 7 - displayRow
            Row(Modifier.fillMaxWidth()) {
                for (displayCol in 0..7) {
                    val col = if (flip) 7 - displayCol else displayCol
                    val sq = win.tinyweb.wire.Chess.squareAt(col, row)
                    val piece = state.board[sq]
                    val isSelected = selected == sq
                    val isTarget = targets.any { it.to == sq }
                    val isCapture = isTarget && piece != win.tinyweb.wire.Chess.EMPTY
                    val dark = (col + row) % 2 == 0
                    val bg = when {
                        isSelected -> Color(0xFF8BC34A)
                        dark -> Color(0xFF9C8B78)
                        else -> Color(0xFFF0E4CF)
                    }
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).background(bg)
                            .then(
                                if (isCapture) Modifier.border(3.dp, Color(0xFFBF4033))
                                else Modifier
                            )
                            .clickable(enabled = myTurn) { tap(sq) },
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        if (isTarget && !isCapture) {
                            Box(
                                Modifier.size(12.dp).background(
                                    Color(0xFF33691E).copy(alpha = 0.55f), CircleShape,
                                ),
                            )
                        }
                        if (piece != win.tinyweb.wire.Chess.EMPTY) {
                            Text(
                                chessGlyph(piece),
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color(0xFF212121),
                            )
                        }
                    }
                }
            }
        }
    }
    val pending = pendingPromo
    if (pending != null) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text("Promote to:", fontWeight = FontWeight.SemiBold)
            for (kind in listOf(
                win.tinyweb.wire.Chess.QUEEN, win.tinyweb.wire.Chess.ROOK,
                win.tinyweb.wire.Chess.BISHOP, win.tinyweb.wire.Chess.KNIGHT,
            )) {
                Button(onClick = { post(win.tinyweb.wire.Chess.Move(pending.from, pending.to, kind)) }) {
                    Text(
                        chessGlyph(win.tinyweb.wire.Chess.makePiece(mySeat, kind)),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
            IconButton(onClick = { pendingPromo = null }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
        }
    } else if (myTurn) {
        Text(
            if (selected == null) "Your move — tap one of your pieces."
            else "Tap a lit square to move.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
