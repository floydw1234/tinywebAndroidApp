package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun BedroomScreen(vm: AppViewModel, s: UiState) {
    val m = s.bedroomMember ?: return
    val mine = m.pubkeyHex.equals(s.identity?.memberHex(), true)
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingCallVideo by remember { mutableStateOf<Boolean?>(null) }
    val callPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val video = pendingCallVideo; pendingCallVideo = null
        if (video != null && results.values.all { it }) vm.calls.startCall(m, video)
    }
    fun requestCall(video: Boolean) {
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.calls.startCall(m, video) else { pendingCallVideo = video; callPermissionLauncher.launch(missing.toTypedArray()) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(m.username) { vm.goHouse() }
        // Missed-call note at the top of this person's bedroom.
        val missed = s.missedCalls[m.pubkeyHex.lowercase()]
        if (missed != null && !mine) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Missed ${if (missed.isVideo) "video" else "voice"} call from ${m.username}", fontWeight = FontWeight.SemiBold)
                Text(fmtTime(missed.atSeconds), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { requestCall(missed.isVideo) }) { IconText(Icons.Filled.Call, "Call back") }
                    IconButton(onClick = { vm.missed.dismissMissed(m.pubkeyHex) }) { Icon(Icons.Filled.Close, contentDescription = "Dismiss") }
                }
                val voiceNote = vm.missed.voiceNoteFor(m.pubkeyHex)
                if (voiceNote != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        IconButton(onClick = { vm.missed.toggleVoiceNotePlayback(voiceNote) }) { Icon(if (s.playingVoiceNoteCallId == voiceNote.callId) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = if (s.playingVoiceNoteCallId == voiceNote.callId) "Stop" else "Play voice note") }
                        Text("${voiceNote.voiceDurationSeconds}s", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } }
        }
        Text(if (mine) "This is your room." else "${m.username}'s room")
        // Location card: only when this person is currently sharing.
        val loc = s.locations.firstOrNull { it.memberHex.equals(m.pubkeyHex, ignoreCase = true) }
        if (loc != null) {
            val place = s.placeNames[m.pubkeyHex.lowercase()]
            Card(onClick = { vm.location.openFamilyMap(m.pubkeyHex) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text("📍 ${if (place != null) place else "%.4f, %.4f".format(loc.latitude, loc.longitude)}", fontWeight = FontWeight.SemiBold)
                Text("Updated ${freshnessText(loc.updatedAt, System.currentTimeMillis() / 1000)} · tap to see the family map", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
        Text(m.pubkeyHex.take(16) + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!mine) {
            val unread = s.badges[m.pubkeyHex.lowercase()] ?: 0
            Button(onClick = { vm.chats.openDirectChat(m) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Chat, if (unread > 0) "Message ${m.username} \u00b7 $unread new" else "Message ${m.username}") }
            // We use your microphone so they can hear you; camera too on a video call. Nothing is recorded.
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                LabeledIconButton(Icons.Filled.Call, "Voice call", onClick = { requestCall(false) })
                LabeledIconButton(Icons.Filled.Videocam, "Video call", onClick = { requestCall(true) })
            }
            s.callError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        else Text("Open the Living Room bulletin or message someone from their door.")
    }
}
