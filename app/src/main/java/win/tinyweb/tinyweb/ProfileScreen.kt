package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.automirrored.filled.Chat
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** One person: message and call them, and where they are. Reached by their name on top of the chat. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ProfileScreen(vm: AppViewModel, s: UiState) {
    val m = s.profileMember ?: return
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
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitleRow("", onBack = { vm.goBack() })
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatCircle(m.username, m.pubkeyHex.lowercase(), size = 96.dp)
            Text(m.username, style = screenTitle(), textAlign = TextAlign.Center)
        }
        val missed = s.missedCalls[m.pubkeyHex.lowercase()]
        if (missed != null) {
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
        val unread = s.badges[m.pubkeyHex.lowercase()] ?: 0
        // Beside one another while the words fit, else under one another.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.chats.openDirectChat(m) }) { IconText(Icons.AutoMirrored.Filled.Chat, if (unread > 0) "Message \u00b7 $unread new" else "Message") }
            // We use your microphone so they can hear you; camera too on a video call. Nothing is recorded.
            OutlinedButton(onClick = { requestCall(false) }) { IconText(Icons.Filled.Call, "Call") }
            OutlinedButton(onClick = { requestCall(true) }) { IconText(Icons.Filled.Videocam, "Video") }
        }
        s.callError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        // Location card: only when this person is currently sharing.
        val loc = s.locations.firstOrNull { it.memberHex.equals(m.pubkeyHex, ignoreCase = true) }?.takeIf { s.appOn("location") }
        if (loc != null) {
            val place = s.placeNames[m.pubkeyHex.lowercase()]
            Card(onClick = { vm.location.openFamilyMap(m.pubkeyHex) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text("${if (place != null) place else "%.4f, %.4f".format(loc.latitude, loc.longitude)}", fontWeight = FontWeight.SemiBold)
                Text("Updated ${freshnessText(loc.updatedAt, System.currentTimeMillis() / 1000)} · tap to see the map", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
    }
}
