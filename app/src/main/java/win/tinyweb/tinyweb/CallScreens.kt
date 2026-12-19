package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import win.tinyweb.tinyweb.ui.theme.PlayerBackground
import win.tinyweb.tinyweb.ui.theme.PlayerOnBackground
import win.tinyweb.wire.CallPhase

@Composable
internal fun OffScreenCall(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    if (s.call.phase == CallPhase.IDLE) return
    // Back never hangs up a call.
    androidx.activity.compose.BackHandler { vm.onSystemBack() }
    CallOverlay(vm, s)
}

@Composable
internal fun GroupCallSection(vm: AppViewModel, s: UiState, group: win.tinyweb.wire.NodeGroup) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingAction by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingAction; pendingAction = null
        if (action != null && results.values.all { it }) {
            if (action == "join") vm.groupCalls.joinGroupCall(group) else vm.groupCalls.startGroupCall(group)
        }
    }
    fun request(action: String) {
        // Voice-only lobby (William, Nov 20, 2026): the
        // mic is all a group call ever asks for.
        val needed = arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            if (action == "join") vm.groupCalls.joinGroupCall(group) else vm.groupCalls.startGroupCall(group)
        } else { pendingAction = action; launcher.launch(missing.toTypedArray()) }
    }
    val live = s.groupCallLiveByGroup[group.groupIdHex.lowercase()]
    val summary = s.groupCallSummaries[group.groupIdHex.lowercase()]
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (s.inGroupCall && s.groupCallGroupIdHex.equals(group.groupIdHex, ignoreCase = true)) {
            Text("You're in the group call", fontWeight = FontWeight.SemiBold)
        } else if (live != null) {
            // Group calls do not ring phones: the room shows this instead.
            Text("Group call going on — Join", fontWeight = FontWeight.SemiBold)
            Text("${live.participantHexes.size} ${if (live.participantHexes.size == 1) "person" else "people"} in the call", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (live.isFull) {
                Text(win.tinyweb.wire.GroupCalls.FULL_MESSAGE, color = MaterialTheme.colorScheme.error)
            } else {
                // Icon, not a text pill (William, Nov 20,
                // 2026: the lobby card's buttons should be
                // icons).
                FilledIconButton(onClick = { request("join") }, modifier = Modifier.size(52.dp), shape = CircleShape) { Icon(Icons.Filled.Call, contentDescription = "Join") }
            }
        } else {
            // One door: Join. If the room is empty this starts
            // the call behind the scenes (startGroupCall joins
            // a standing call instead) - the user never picks
            // between creating and joining. Icon only, no
            // text on the button (William, Nov 20, 2026).
            FilledIconButton(onClick = { request("start") }, modifier = Modifier.size(52.dp), shape = CircleShape) { Icon(Icons.Filled.Call, contentDescription = "Join") }
        }
        summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        s.groupCallError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/**
 * The group call's dedicated screen — the same shape
 * as the 1-to-1 call screen: a full-size dark surface,
 * the group's name and headcount at the top, tiles
 * filling the middle, and one control row plus Leave
 * at the bottom. (Before this, the tiles sat in a
 * scrolling column with bare text over the video and
 * a header that always claimed a video call.)
 */
@Composable
internal fun GroupCallOverlay(vm: AppViewModel, s: UiState) {
    val live = s.groupCallLiveByGroup[s.groupCallGroupIdHex.lowercase()]
    val meHex = s.identity?.memberHex()?.lowercase()
    val iAmStarter = live != null && meHex != null && live.starterHex.equals(meHex, ignoreCase = true)
    val groupName = s.groups.firstOrNull { it.groupIdHex.equals(s.groupCallGroupIdHex, ignoreCase = true) }?.name ?: "Group call"
    Surface(Modifier.fillMaxSize(), color = PlayerBackground, contentColor = PlayerOnBackground) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(groupName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("${s.groupCallTiles.size} in the call", style = MaterialTheme.typography.titleMedium)
                s.groupCallError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            // Tiles fill the space between the header and the controls.
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.groupCallTiles.chunked(2).forEach { rowTiles ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                        rowTiles.forEach { tile ->
                            Card(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                Box(Modifier.fillMaxSize()) {
                                    // Voice-only group mesh: no local preview or remote video sinks.
                                    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        Icon(
                                            Icons.Filled.Person,
                                            contentDescription = null,
                                            modifier = Modifier.size(48.dp),
                                            tint = PlayerOnBackground.copy(alpha = 0.55f),
                                        )
                                    }
                                    Box(
                                        Modifier.align(androidx.compose.ui.Alignment.BottomStart).padding(8.dp)
                                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), androidx.compose.foundation.shape.RoundedCornerShape(50))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            if (tile.isMe) "You" else tile.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = androidx.compose.ui.graphics.Color.White,
                                        )
                                    }
                                    val tileStatus = when {
                                        tile.reconnecting -> "Reconnecting\u2026"
                                        tile.phase != "IN_CALL" && !tile.isMe -> "Connecting\u2026"
                                        else -> null
                                    }
                                    if (tileStatus != null) {
                                        Box(
                                            Modifier.align(androidx.compose.ui.Alignment.Center)
                                                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), androidx.compose.foundation.shape.RoundedCornerShape(50))
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text(tileStatus, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color.White)
                                        }
                                    }
                                }
                            }
                        }
                        if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (s.groupCallTiles.size <= 1) Text("Waiting for others to join\u2026", color = PlayerOnBackground.copy(alpha = 0.7f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                LabeledIconButton(
                    if (s.callMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    if (s.callMuted) "Unmute" else "Mute",
                    onClick = { vm.groupCalls.setGroupCallMuted(!s.callMuted) },
                )
                LabeledIconButton(
                    Icons.Filled.KeyboardArrowDown, "Hide",
                    onClick = { vm.groupCalls.setGroupCallMinimized(true) },
                )
                LabeledIconButton(
                    Icons.Filled.CallEnd,
                    if (iAmStarter) "End for everyone" else "Leave",
                    onClick = { vm.groupCalls.leaveGroupCall() },
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            }
        }
    }
}

/**
 * K34: "leave a voice note" — shown after an outgoing call does
 * not connect. Record, stop, send or skip. Sending uploads the
 * .m4a as a blob and posts the signed note that carries it.
 */
@Composable
internal fun VoiceNoteOfferDialog(vm: AppViewModel, s: UiState, offer: VoiceNoteOffer) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var recorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recordedFile by remember { mutableStateOf<java.io.File?>(null) }
    var durationSec by remember { mutableStateOf(0L) }
    var startedAt by remember { mutableStateOf(0L) }
    val name = s.members.firstOrNull { it.pubkeyHex.equals(offer.partnerHex, true) }?.username ?: "them"

    fun cleanup() {
        try { recorder?.stop() } catch (e: Exception) { }
        recorder?.release(); recorder = null; recording = false
    }
    fun startRecording() {
        try {
            val file = java.io.File(context.cacheDir, "voice-note-offer.m4a")
            val rec = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(context) else @Suppress("DEPRECATION") android.media.MediaRecorder()
            rec.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setAudioChannels(1)
            rec.setOutputFile(file.absolutePath)
            rec.prepare(); rec.start()
            recorder = rec; recordedFile = null; startedAt = System.currentTimeMillis(); recording = true
        } catch (e: Exception) { recording = false }
    }
    fun stopRecording() {
        val rec = recorder ?: return
        durationSec = (System.currentTimeMillis() - startedAt) / 1000
        try { rec.stop() } catch (e: Exception) { }
        rec.release(); recorder = null; recording = false
        recordedFile = java.io.File(context.cacheDir, "voice-note-offer.m4a")
    }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) startRecording() }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!recording) { cleanup(); vm.missed.dismissVoiceNoteOffer() } },
        title = { Text("They didn't pick up") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Leave a voice note for $name? It lands in their room, with the missed call.")
                when {
                    recording -> Text("Recording… tap Stop when you're done.")
                    recordedFile != null -> Text("Recorded · ${durationSec}s — send it, or record again.")
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (recording) {
                    Button(onClick = { stopRecording() }) { IconText(Icons.Filled.Stop, "Stop") }
                } else {
                    Button(onClick = {
                        recordedFile = null
                        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) startRecording()
                        else permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    }) { IconText(Icons.Filled.Mic, if (recordedFile != null) "Record again" else "Record") }
                    Button(
                        onClick = { val f = recordedFile; if (f != null) vm.missed.sendVoiceNote(offer, f.readBytes(), durationSec) },
                        enabled = recordedFile != null,
                    ) { IconText(Icons.AutoMirrored.Filled.Send, "Send") }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { cleanup(); vm.missed.dismissVoiceNoteOffer() }) { IconText(Icons.Filled.Close, "Not now") }
        },
    )
}

@Composable
internal fun CallOverlay(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val call = s.call
    val video = call.isVideo
    var acceptPending by remember { mutableStateOf(false) }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (acceptPending && results.values.all { it }) vm.calls.acceptCall()
        acceptPending = false
    }
    fun acceptWithPermissions() {
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.calls.acceptCall() else { acceptPending = true; permissionLauncher.launch(missing.toTypedArray()) }
    }
    val statusText = when {
        call.reconnecting -> "Reconnecting…"
        call.phase == CallPhase.OUTGOING -> "Calling…"
        call.phase == CallPhase.INCOMING -> if (video) "Incoming video call" else "Incoming voice call"
        call.phase == CallPhase.CONNECTING -> "Connecting…"
        call.phase == CallPhase.IN_CALL -> "On a call"
        else -> ""
    }
    Surface(Modifier.fillMaxSize(), color = PlayerBackground, contentColor = PlayerOnBackground) {
        Box(Modifier.fillMaxSize()) {
            // Remote video full-bleed (video calls once media exists); local preview in the corner.
            val egl = vm.calls.callEngineEglContext()
            if (video && egl != null && call.phase != CallPhase.INCOMING) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        org.webrtc.SurfaceViewRenderer(ctx).apply {
                            init(egl, null)
                            setEnableHardwareScaler(true)
                            vm.calls.bindCallRemoteRenderer(this)
                        }
                    },
                    onRelease = { renderer ->
                        vm.calls.bindCallRemoteRenderer(null)
                        try { renderer.release() } catch (e: Exception) { }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        org.webrtc.SurfaceViewRenderer(ctx).apply {
                            init(egl, null)
                            setMirror(true)
                            setEnableHardwareScaler(true)
                            vm.calls.bindCallLocalRenderer(this)
                        }
                    },
                    onRelease = { renderer ->
                        vm.calls.bindCallLocalRenderer(null)
                        try { renderer.release() } catch (e: Exception) { }
                    },
                    modifier = Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(12.dp).height(170.dp).aspectRatio(3f / 4f),
                )
            }
            Column(
                Modifier.fillMaxSize().padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(vm.calls.callPeerName(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(statusText, style = MaterialTheme.typography.titleMedium)
                    if (s.callQualityLabel.isNotEmpty()) {
                        Text(
                            if (s.callPath.isNotEmpty()) "${s.callQualityLabel} · ${s.callPath}" else s.callQualityLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = PlayerOnBackground.copy(alpha = 0.7f),
                        )
                    }
                    s.callError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                if (call.phase == CallPhase.INCOMING) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        LabeledIconButton(
                            Icons.Filled.Call, "Answer",
                            onClick = { acceptWithPermissions() },
                            containerColor = Color(0xFF2E7D32),
                            contentColor = Color.White,
                        )
                        LabeledIconButton(
                            Icons.Filled.CallEnd, "Decline",
                            onClick = { vm.calls.declineCall() },
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            LabeledIconButton(
                                if (s.callMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                if (s.callMuted) "Unmute" else "Mute",
                                onClick = { vm.calls.setCallMuted(!s.callMuted) },
                            )
                            if (video) LabeledIconButton(
                                if (s.callCameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                                if (s.callCameraOn) "Camera on" else "Camera off",
                                onClick = { vm.calls.setCallCameraOn(!s.callCameraOn) },
                            )
                            LabeledIconButton(
                                Icons.Filled.VolumeUp,
                                if (s.callSpeakerOn) "Speaker on" else "Speaker off",
                                onClick = { vm.calls.setCallSpeakerOn(!s.callSpeakerOn) },
                            )
                        }
                        LabeledIconButton(
                            Icons.Filled.CallEnd, "End call",
                            onClick = { vm.calls.endCall() },
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    }
                }
            }
        }
    }
}
