package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import win.tinyweb.wire.CallPhase

/**
 * Talking while you play: a standing voice lobby (177/178, which
 * never rings anyone) under the games in TV & games.
 *
 * While you are in the lobby (iOS `LobbyBarView`): the room
 * stays on screen — quick mute and leave, no call UI, and no
 * button that reopens a call surface.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun LobbyBar(vm: AppViewModel, s: UiState) {
    var routeMenuOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Who is in, named, even while you are in (iOS `occupantLine`).
        if (s.lobbyOccupants.isNotEmpty()) {
            val names = s.lobbyOccupants.map { occupant ->
                s.members.firstOrNull { it.pubkeyHex.equals(occupant.memberPubkey, true) }?.username ?: "Someone"
            }
            Text("Here now: ${names.joinToString(", ")}")
        }
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.People, contentDescription = null, tint = Color(0xFF2E7D32))
                Text("You're talking", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.lobby.setLobbyMuted(!s.lobbyMuted) }) { Text(if (s.lobbyMuted) "Unmute" else "Mute") }
                Box {
                    TextButton(onClick = { routeMenuOpen = true }) {
                        Text(CallAudioPolicy.lobbyRouteLabel(s.lobbyAudioRoute))
                    }
                    DropdownMenu(expanded = routeMenuOpen, onDismissRequest = { routeMenuOpen = false }) {
                        CallAudioPolicy.LobbyAudioRoute.entries.forEach { route ->
                            DropdownMenuItem(
                                text = { Text(CallAudioPolicy.lobbyRouteLabel(route)) },
                                onClick = { vm.lobby.setLobbyAudioRoute(route); routeMenuOpen = false },
                            )
                        }
                    }
                }
                Button(
                    onClick = { vm.lobby.leaveLobby() },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Leave") }
            }
        }
    }
}

/**
 * The slim voice-lobby bar (iOS `GameRoomVoiceLobbySection`):
 * who's in, or that nobody is, plus Join. Joining posts the
 * 177 presence record and starts the 178 mesh, mic included.
 */
@Composable
internal fun GameRoomLobbyBar(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingAction by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingAction; pendingAction = null
        if (action != null && results.values.all { it }) {
            vm.lobby.joinLobby()
        }
    }
    fun request(action: String) {
        // Voice-only lobby (William, Nov 20, 2026): the
        // mic is all the lobby ever asks for.
        val needed = arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            vm.lobby.joinLobby()
        } else { pendingAction = action; launcher.launch(missing.toTypedArray()) }
    }
    val live = s.lobbyOccupants.takeIf { it.isNotEmpty() }
    val inThisLobby = s.inLobby
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Who is in, named — above the card (iOS `occupantLine`).
        if (live != null) {
            val names = live.map { occupant ->
                s.members.firstOrNull { it.pubkeyHex.equals(occupant.memberPubkey, true) }?.username ?: "Someone"
            }
            Text("Here now: ${names.joinToString(", ")}")
        }
        Row(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.People, contentDescription = null,
                tint = if (live != null) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(if (live != null) "Someone is here" else "Nobody is here right now", fontWeight = FontWeight.Bold)
                if ((live?.size ?: 0) >= win.tinyweb.wire.Lobby.MAX_OCCUPANTS && !inThisLobby) {
                    Text("Full — ${win.tinyweb.wire.Lobby.MAX_OCCUPANTS} people max", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!inThisLobby) {
                if ((live?.size ?: 0) >= win.tinyweb.wire.Lobby.MAX_OCCUPANTS) {
                    Text("Full", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Button(onClick = { request("join") }, enabled = s.call.phase == win.tinyweb.wire.CallPhase.IDLE && !s.inGroupCall) { Text("Join") }
                }
            }
        }
        s.lobbyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
