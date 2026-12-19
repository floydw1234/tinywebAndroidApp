package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

/**
 * Battleship: commit a fleet, trade shots, reveal at the
 * end. The fleet itself never leaves this phone until the
 * reveal — the board works from the local copy, and the
 * phone answers incoming shots truthfully on its own
 * during the game poll.
 */
@Composable
internal fun BattleshipBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val bs = g.battleship ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    var draftSalt by remember(g.gameIdHex) {
        mutableStateOf(ByteArray(32) { kotlin.random.Random.nextInt(0, 256).toByte() })
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mySeat >= 0 && bs.commits[mySeat] == null) {
            val fleet = win.tinyweb.wire.Battleship.fleetFromSeed(draftSalt)
            BattleshipOceanGrid(fleet, emptyList())
            Text(
                "Carrier 5 · Battleship 4 · Cruiser 3 · Submarine 3 · Destroyer 2",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    draftSalt = ByteArray(32) { kotlin.random.Random.nextInt(0, 256).toByte() }
                }) { IconText(Icons.Filled.Shuffle, "Shuffle") }
                Button(onClick = { vm.games.commitBattleship(g, draftSalt, fleet) }) {
                    IconText(Icons.Filled.Lock, "Commit this fleet")
                }
            }
            Text(
                "Your fleet stays on this phone, sealed by a hash, until the game ends.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (bs.commits.indices.contains(1 - mySeat) && bs.commits[1 - mySeat] != null) {
                Text(
                    "They're ready when you are.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (!bs.bothCommitted) {
            Text(
                "Waiting for both captains to commit their fleets…",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val local = if (mySeat >= 0) vm.games.battleshipLocalFleet(g.gameIdHex) else null
            if (local != null) {
                BattleshipOceanGrid(local.second, emptyList())
            }
        } else {
            BattleshipTargetGrid(vm, s, g, bs, mySeat)
            val sunkShip = if (mySeat >= 0) {
                bs.shotsBy[mySeat].lastOrNull { it.result == 2 }?.shipId
            } else {
                null
            }
            if (sunkShip != null) {
                Text(
                    "You sank their ${win.tinyweb.wire.Battleship.SHIP_NAMES[sunkShip]}!",
                    fontWeight = FontWeight.SemiBold,
                )
            }
            val local = if (mySeat >= 0) vm.games.battleshipLocalFleet(g.gameIdHex) else null
            if (local != null && bs.shotsBy.indices.contains(1 - mySeat)) {
                Text("Your fleet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                BattleshipOceanGrid(local.second, bs.shotsBy[1 - mySeat])
            } else if (mySeat >= 0) {
                Text(
                    "Your fleet was kept on this phone only, and it's gone — this game can't be answered honestly anymore. Resigning is the clean exit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val pending = bs.pendingShot
            Text(
                when {
                    pending != null && pending.first == mySeat ->
                        "Shot away — waiting for their answer."
                    pending != null ->
                        "They fired — your phone answers on its own."
                    bs.shooterToMove == mySeat -> "Your shot — tap their waters."
                    else -> "Waiting for their shot."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val cheat = bs.cheatSeat
        if (cheat != null) {
            Text(
                if (cheat == mySeat) {
                    "Your reveal did not check out — the win goes to them."
                } else {
                    "Their reveal did not check out — the win is yours."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun BattleshipTargetGrid(
    vm: AppViewModel,
    s: UiState,
    g: win.tinyweb.wire.FoldedGame,
    bs: win.tinyweb.wire.BattleshipState,
    mySeat: Int,
) {
    val shooter = if (mySeat >= 0) mySeat else 0
    val shots = if (bs.shotsBy.indices.contains(shooter)) bs.shotsBy[shooter] else emptyList()
    val byCell = shots.associateBy { it.cell }
    BattleshipGrid { idx ->
        val shot = byCell[idx]
        val result = shot?.result
        val bg = when (result) {
            null -> Color(0xFFB8D4E8)
            0 -> Color(0xFFD9E6F2)
            2 -> Color(0xFF8C1414)
            else -> Color(0xFFD94033)
        }
        BattleshipCellData(bg, if (result == null) null else if (result == 0) "·" else "✕") {
            if (bs.shooterToMove == mySeat && byCell[idx] == null) {
                vm.games.shootBattleship(g, idx)
            }
        }
    }
}

@Composable
private fun BattleshipOceanGrid(
    fleet: List<win.tinyweb.wire.Battleship.Ship>,
    incoming: List<win.tinyweb.wire.BattleshipShot>,
) {
    val shipCells = win.tinyweb.wire.Battleship.allCells(fleet).toSet()
    val byCell = incoming.associateBy { it.cell }
    BattleshipGrid { idx ->
        val isShip = shipCells.contains(idx)
        var bg = if (isShip) Color(0xFF4D8079) else Color(0xFFB8D4E8)
        var mark: String? = null
        val shot = byCell[idx]
        if (shot != null && shot.result != null) {
            mark = if (shot.result == 0) "·" else "✕"
            if (shot.result!! > 0) bg = Color(0xFFD94033)
        }
        BattleshipCellData(bg, mark, null)
    }
}

private class BattleshipCellData(
    val bg: Color,
    val mark: String?,
    val onTap: (() -> Unit)?,
)

@Composable
private fun BattleshipGrid(cell: @Composable (Int) -> BattleshipCellData) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (row in 0 until 10) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (col in 0 until 10) {
                    val idx = row * 10 + col
                    val data = cell(idx)
                    Box(
                        Modifier.weight(1f).aspectRatio(1f)
                            .background(data.bg, RoundedCornerShape(2.dp))
                            .then(
                                if (data.onTap != null) {
                                    Modifier.clickable { data.onTap.invoke() }
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        if (data.mark != null) {
                            Text(
                                data.mark,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
