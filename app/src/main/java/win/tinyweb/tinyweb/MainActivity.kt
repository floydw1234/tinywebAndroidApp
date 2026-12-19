package win.tinyweb.tinyweb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import win.tinyweb.tinyweb.ui.theme.LocalTinyWebColors
import win.tinyweb.tinyweb.ui.theme.PlayerBackground
import win.tinyweb.tinyweb.ui.theme.PlayerOnBackground
import win.tinyweb.tinyweb.ui.theme.TinyWebTheme
import win.tinyweb.wire.Records
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.Hex
import win.tinyweb.wire.ChatMediaState
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.ChoreRepeat
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeEventRsvp
import win.tinyweb.wire.Capability
import win.tinyweb.wire.MonitoringFlag
import win.tinyweb.wire.MonitoringLogic
import win.tinyweb.wire.VisibilityLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val phone: PhoneModel by lazy { androidx.lifecycle.ViewModelProvider(this)[PhoneViewModel::class.java].phone }

    /** Back from another app: what this person may do could have changed meanwhile. */
    override fun onRestart() {
        super.onRestart()
        phone.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // K27: the full-screen incoming-call intent must be able to show
        // over the lock screen and wake the display (manifest declares
        // the same; this covers the runtime path on API 27+).
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        setContent {
            TinyWebTheme {
                // Root inset: no screen (first-run, waiting, house, players,
                // call overlay) draws under the status bar. The surface
                // background still fills the inset area; only content is held below it.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) { TinyWebApp(phone) }
                }
            }
        }
        handleWakeIntent(intent)
        handleRemoteIntent(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
        handleRemoteIntent(intent)
    }

    /** A remote-invite link opened with the app hands its link text to the joiner card (paste stays the reliable path). */
    private fun handleRemoteIntent(intent: android.content.Intent?) {
        val raw = intent?.dataString ?: return
        if (!raw.contains("/remote/")) return
        phone.current.value.handleRemoteInviteText(raw)
    }

    /** K24: a call wake's full-screen intent hands its call id to the call engine paths. */
    private fun handleWakeIntent(intent: android.content.Intent?) {
        val callIdHex = intent?.getStringExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID) ?: return
        intent.removeExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID)
        phone.handleCallWake(callIdHex, intent.getStringExtra(CallWakeNotifier.EXTRA_WAKE_FAMILY_ID))
    }
}

private fun fmtTime(ts: Long): String = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ts * 1000))
private fun fmtEvent(ts: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(Date(ts * 1000))

/** The app: whichever family the phone has on screen, each with its own screen state. */
@Composable
fun TinyWebApp(phone: PhoneModel) {
    val vm by phone.current.collectAsState()
    // K24: call wake notifications need POST_NOTIFICATIONS on Android 13+;
    // requested once, in the same launcher style as the other permissions.
    val notifContext = androidx.compose.ui.platform.LocalContext.current
    val notifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { /* Refused stays refused: calls still ring in-app while TinyWeb is open. */ }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        CallWakeNotifier.ensureChannel(notifContext)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(notifContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // A neighborhood takes the place of its family's house until it is left.
    val neighborhood by vm.openNeighborhood.collectAsState()
    val shown = neighborhood ?: vm
    androidx.compose.runtime.key(shown) { FamilyApp(shown) }
    // The family's own calls still ring over its neighborhood.
    if (neighborhood != null) androidx.compose.runtime.key(vm) { OffScreenCall(vm) }
    // A call in a family that is not on screen covers the one that is.
    val calling by phone.callModel.collectAsState()
    calling?.takeIf { it !== vm }?.let { other -> androidx.compose.runtime.key(other) { OffScreenCall(other) } }
}

@Composable
private fun OffScreenCall(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    if (s.call.phase == CallPhase.IDLE) return
    // Back never hangs up a call.
    androidx.activity.compose.BackHandler { vm.onSystemBack() }
    CallOverlay(vm, s)
}

@Composable
private fun FamilyApp(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    // System back goes up one level (see Navigation.kt); only at the
    // House home / untouched first-run is it left to the system to exit.
    // A live call overlay swallows it so a call is never hung up by back.
    androidx.activity.compose.BackHandler(enabled = backActionFor(s) != BackAction.Exit) { vm.onSystemBack() }
    // Glass pass (William, Nov 20, 2026): the app sits on
    // the same soft gradient as the iPhone, every screen
    // draws into one shared backdrop, and the chrome
    // floats as glass over it.
    val hazeState = rememberHazeState()
    CompositionLocalProvider(LocalHazeState provides hazeState) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).background(appGradient())) {
    Column(Modifier.fillMaxSize().hazeSource(hazeState).padding(16.dp)) {
        // No banner (William, Nov 20, 2026): the app's name
        // does not need to sit at the top of every screen.
        // Settings is the Utility Room, off the House screen.
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        s.configRefusal?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.configWarning && s.identity?.enrolled == true) Text("Could not load household config — showing all sections.", color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(10.dp))
        // shim-familystore-fatal-visible: an unreadable on-disk family
        // store blocks the whole app — no first-run, house, or other
        // screen is reachable on an assumed-empty store.
        val storeFatalMessage = s.storeFatalMessage
        if (storeFatalMessage != null) {
            StoreFatalScreen(vm, storeFatalMessage)
        } else when (s.screen) {
            Screen.FIRST_RUN, Screen.ADD_FAMILY -> FirstRunScreen(vm, s)
            Screen.PENDING -> PendingScreen(vm, s)
            Screen.HOUSE -> HouseScreen(vm, s)
            Screen.LIVING_ROOM -> LivingRoomScreen(vm, s)
            Screen.KITCHEN -> KitchenScreen(vm, s)
            Screen.BEDROOM -> BedroomScreen(vm, s)
            Screen.CHAT -> ChatScreen(vm, s)
            Screen.SETTINGS -> SettingsScreen(vm, s)
            Screen.FRONT_DOOR -> FrontDoorScreen(vm, s)
            Screen.SCAN_ENTRY -> ScannerScreen(vm)
            Screen.FAMILY_MAP -> FamilyMapScreen(vm, s)
            Screen.TV_PLAYER -> TvPlayerScreen(vm, s)
            Screen.GAME_ROOM -> GameRoomScreen(vm, s)
            Screen.GAME_MATCH -> GameMatchScreen(vm, s)
            Screen.TROPHY_SHELF -> TrophyShelfDetailScreen(vm, s)
            Screen.PERSON -> PersonScreen(vm, s)
            Screen.MONITORING_MEMBER -> MonitoringMemberScreen(vm, s)
            Screen.MONITORING_THREAD -> MonitoringThreadScreen(vm, s)
            Screen.PHOTO_WALL -> PhotoWallScreen(vm, s)
            Screen.PHOTO_DETAIL -> PhotoDetailScreen(vm, s)
            Screen.STREET -> StreetScreen(vm, s)
            Screen.STREET_HOUSE -> StreetHouseScreen(vm, s)
            Screen.NEIGHBORHOODS -> NeighborhoodsScreen(vm)
        }
    }
    if (s.storeFatalMessage == null && s.call.phase != CallPhase.IDLE) CallOverlay(vm, s)
    // The voice lobby never takes over the screen (iPhone parity):
    // only a real group call opens the full-screen call surface.
    if (showsGroupCallOverlay(s)) GroupCallOverlay(vm, s)
    if (s.storeFatalMessage == null) s.voiceNoteOffer?.let { VoiceNoteOfferDialog(vm, s, it) }
    // Enrolled name step as a sheet over whichever screen the user is on
    // (Settings / Front Door / Add Family); unenrolled scans stay full-screen.
    if (s.storeFatalMessage == null && s.showsNameStepSheet()) NameStepSheet(vm, s)
    }
    }
}

/**
 * Blocking store-open failure (shim-familystore-fatal-visible): the saved
 * families could not be opened, so nothing else in the app is reachable.
 * Retry re-opens the store; erasing is the existing explicit reset and is
 * the only path that discards the unreadable record.
 */
@Composable
private fun StoreFatalScreen(vm: AppViewModel, message: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Text("Your saved families can't be opened", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(message, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(24.dp))
        Button(onClick = { vm.retryStoreOpen() }) { Text("Try again") }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { vm.resetAll() }) { Text("Erase saved families and start over") }
    }
}

@Composable
private fun GroupCallSection(vm: AppViewModel, s: UiState, group: win.tinyweb.wire.NodeGroup) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingAction by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingAction; pendingAction = null
        if (action != null && results.values.all { it }) {
            if (action == "join") vm.joinGroupCall(group) else vm.startGroupCall(group)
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
            if (action == "join") vm.joinGroupCall(group) else vm.startGroupCall(group)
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
private fun GroupCallOverlay(vm: AppViewModel, s: UiState) {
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
                    onClick = { vm.setGroupCallMuted(!s.callMuted) },
                )
                LabeledIconButton(
                    Icons.Filled.KeyboardArrowDown, "Hide",
                    onClick = { vm.setGroupCallMinimized(true) },
                )
                LabeledIconButton(
                    Icons.Filled.CallEnd,
                    if (iAmStarter) "End for everyone" else "Leave",
                    onClick = { vm.leaveGroupCall() },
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
private fun VoiceNoteOfferDialog(vm: AppViewModel, s: UiState, offer: VoiceNoteOffer) {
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
        onDismissRequest = { if (!recording) { cleanup(); vm.dismissVoiceNoteOffer() } },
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
                        onClick = { val f = recordedFile; if (f != null) vm.sendVoiceNote(offer, f.readBytes(), durationSec) },
                        enabled = recordedFile != null,
                    ) { IconText(Icons.AutoMirrored.Filled.Send, "Send") }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { cleanup(); vm.dismissVoiceNoteOffer() }) { IconText(Icons.Filled.Close, "Not now") }
        },
    )
}

@Composable
private fun CallOverlay(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val call = s.call
    val video = call.isVideo
    var acceptPending by remember { mutableStateOf(false) }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (acceptPending && results.values.all { it }) vm.acceptCall()
        acceptPending = false
    }
    fun acceptWithPermissions() {
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.acceptCall() else { acceptPending = true; permissionLauncher.launch(missing.toTypedArray()) }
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
            val egl = vm.callEngineEglContext()
            if (video && egl != null && call.phase != CallPhase.INCOMING) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        org.webrtc.SurfaceViewRenderer(ctx).apply {
                            init(egl, null)
                            setEnableHardwareScaler(true)
                            vm.bindCallRemoteRenderer(this)
                        }
                    },
                    onRelease = { renderer ->
                        vm.bindCallRemoteRenderer(null)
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
                            vm.bindCallLocalRenderer(this)
                        }
                    },
                    onRelease = { renderer ->
                        vm.bindCallLocalRenderer(null)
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
                    Text(vm.callPeerName(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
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
                            onClick = { vm.declineCall() },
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
                                onClick = { vm.setCallMuted(!s.callMuted) },
                            )
                            if (video) LabeledIconButton(
                                if (s.callCameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                                if (s.callCameraOn) "Camera on" else "Camera off",
                                onClick = { vm.setCallCameraOn(!s.callCameraOn) },
                            )
                            LabeledIconButton(
                                Icons.Filled.VolumeUp,
                                if (s.callSpeakerOn) "Speaker on" else "Speaker off",
                                onClick = { vm.setCallSpeakerOn(!s.callSpeakerOn) },
                            )
                        }
                        LabeledIconButton(
                            Icons.Filled.CallEnd, "End call",
                            onClick = { vm.endCall() },
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerScreen(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var cameraGranted by remember {
        mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> cameraGranted = granted; denied = !granted }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Scan a code") { vm.closeScanner() }
        if (denied) {
            Text("TinyWeb needs the camera to scan codes. Open Settings, tap Apps, TinyWeb, Permissions, allow Camera, then try again.", color = MaterialTheme.colorScheme.error)
        }
        if (cameraGranted) {
            QrScannerView(
                onCode = { value -> vm.handleScannedEntryCode(value) },
                modifier = Modifier.fillMaxWidth().height(420.dp),
            )
        } else {
            Text("We need the camera so you can scan a code. Nothing is typed in.")
            Button(onClick = { launcher.launch(android.Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.CameraAlt, "Allow camera") }
        }
    }
}

/**
 * The name step as a sheet for enrolled users adding a family (iOS 675eff2
 * mirror): the scan/error messages live inside the sheet so a failed submit
 * is visible, and dismissing it clears the entry route.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun NameStepSheet(vm: AppViewModel, s: UiState) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { vm.clearEntryRoute() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (s.entryRoute is win.tinyweb.wire.EntryRoute.Setup) "Set up your family" else "Join your family", style = MaterialTheme.typography.titleLarge)
            s.scanMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ScannedNameStepContent(vm, s)
            if (s.busy) Text("Working…")
        }
    }
}

@Composable
private fun FirstRunScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var cameraDenied by remember { mutableStateOf(false) }
    val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) vm.openEntryScanner() else cameraDenied = true }
    val scannedSetup = s.entryRoute is win.tinyweb.wire.EntryRoute.Setup
    val scannedJoin = s.entryRoute is win.tinyweb.wire.EntryRoute.Join || s.entryRoute is win.tinyweb.wire.EntryRoute.Invite
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (s.screen == Screen.ADD_FAMILY) "Add another family" else if (scannedSetup) "Set up your family" else "Join your family", style = MaterialTheme.typography.titleLarge)
        if (s.nodeUrl.isNotBlank()) {
            Text("Family box: ${s.nodeUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(win.tinyweb.wire.NodeUrlGate.MISSING_MESSAGE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        s.scanMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (cameraDenied) Text("TinyWeb needs the camera to scan codes. Open Settings, tap Apps, TinyWeb, Permissions, allow Camera, then try again.", color = MaterialTheme.colorScheme.error)
        if (s.entryRoute == null) {
            Text("Scan a code to get started")
            Text("The person who gave you this app can show you a code, or scan the code inside your family box.")
            Button(onClick = {
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.openEntryScanner()
                else cameraLauncher.launch(android.Manifest.permission.CAMERA)
            }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.QrCodeScanner, "Scan a code") }
        } else {
            ScannedNameStepContent(vm, s)
        }
        RemoteJoinCard(vm, s)
        if (s.screen == Screen.ADD_FAMILY) IconPillButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = { vm.goHouse() }, modifier = Modifier.fillMaxWidth())
        if (s.busy) Text("Working…")
    }
}

/** The scanned-code name step, shared by the full-screen first-run flow and the enrolled sheet. */
@Composable private fun ScannedNameStepContent(vm: AppViewModel, s: UiState) {
    var name by remember { mutableStateOf("") }
    val scannedSetup = s.entryRoute is win.tinyweb.wire.EntryRoute.Setup
    val scannedJoin = s.entryRoute is win.tinyweb.wire.EntryRoute.Join || s.entryRoute is win.tinyweb.wire.EntryRoute.Invite
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (scannedSetup) {
            Text("This phone will look after your family. You can add everyone else next.")
            OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.submitScannedEntry(name) }, enabled = !s.busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Home, "Set up my family") }
        } else if (scannedJoin) {
            Text("Nearly there — we just need your name.")
            OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.submitScannedEntry(name) }, enabled = !s.busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.GroupAdd, "Join my family") }
        }
        if (s.entryRoute != null) IconPillButton(Icons.Filled.RestartAlt, "Start over", onClick = { vm.clearEntryRoute() }, modifier = Modifier.fillMaxWidth(), enabled = !s.busy)
        if (s.screen == Screen.ADD_FAMILY) IconPillButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = { vm.goHouse() }, modifier = Modifier.fillMaxWidth())
        if (s.busy) Text("Working…")
        BackupRecoveryCard(vm, s)
    }
}

@Composable
private fun PendingScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.startJoinerPresence() }
    androidx.compose.runtime.DisposableEffect(s.pairingCode) {
        val perms = BlePermissions.required()
        if (BlePermissions.granted(context)) vm.startJoinerPresence() else bleLauncher.launch(perms)
        onDispose { vm.stopJoinerPresence() }
    }
    val dead = isDeadJoinStatus(s.enrollmentStatus)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Waiting to join", style = MaterialTheme.typography.titleLarge)
        if (dead) {
            Text("This join request is no longer open. Start over to get a fresh one.")
        } else {
            Text("Waiting to be let in — keep this screen open. A parent nearby will let you in, in person.")
        }
        s.bleJoinerMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (dead) {
            Button(onClick = { vm.abandonJoin() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.RestartAlt, "Start over") }
        } else {
            Button(onClick = { vm.pollEnrollment() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Refresh, "Check now") }
            IconPillButton(Icons.Filled.Close, "Cancel", onClick = { vm.abandonJoin() }, modifier = Modifier.fillMaxWidth(), enabled = !s.busy)
        }
        if (s.families.size > 1) IconPillButton(Icons.Filled.SwapHoriz, "Switch family", onClick = { vm.openFrontDoor() }, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Button content that is never words alone: an icon,
 * then the words (William, Nov 20, 2026 — he does not
 * like buttons that just have text).
 */
@Composable
internal fun IconText(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(label)
}

/** A primary action as a glass pill: icon first, words second. */
@Composable
internal fun IconPillButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier.glass(RoundedCornerShape(24.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * A round icon control with its name underneath — the
 * call-screen and TV-remote pattern, like the iPhone's.
 */
@Composable
private fun LabeledIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(52.dp),
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = containerColor.copy(alpha = 0.4f),
                disabledContentColor = contentColor.copy(alpha = 0.4f),
            ),
        ) { Icon(icon, contentDescription = label, modifier = Modifier.size(26.dp)) }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/** Screen-top row: a back arrow and the screen's name. No banner. */
@Composable
private fun BackTitleRow(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

/** A room card in glass, matching the iPhone's cards. */
@Composable
private fun GlassRoomCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(14.dp), content = content)
}

@Composable
private fun HouseScreen(vm: AppViewModel, s: UiState) {
    val apps = s.enabledApps
    fun appOn(name: String) = apps == null || name in apps
    var showIntercom by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (s.neighborhoodUrl != null) IconButton(onClick = { vm.leaveNeighborhood() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to your house")
            }
            Text(
                s.families.getOrNull(s.activeFamily)?.switcherTitle.takeIf { s.neighborhoodUrl != null } ?: ClanSpaces.houseTitle(vm.isClan()),
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
            )
            if (Capability.POST in s.announcementsCan) {
                TextButton(onClick = { vm.clearIntercomNotice(); showIntercom = true }) { IconText(Icons.Filled.Campaign, "Intercom") }
            }
            IconButton(onClick = { vm.loadHouse() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        s.houseLoadBanner?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.identity?.let { Text("Welcome, ${it.displayName}") }
        if (vm.iAmHelper()) {
            Text(HELPER_HOUSE_CAPTION, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.announcementsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        vm.houseAnnouncementBanner()?.let { banner ->
            AnnouncementBanner(vm, banner)
        }
        if (!vm.iAmHelper()) {
        if (ClanSpaces.showsBedrooms(vm.isClan())) {
        Text("Bedrooms", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(bedroomsForViewer(s.members, s.identity?.memberHex(), vm.iAmHelper()), key = { it.pubkeyHex }) { m ->
                val badge = s.badges[m.pubkeyHex.lowercase()] ?: 0
                GlassRoomCard(onClick = { vm.enterBedroom(m) }) {
                    // The iPhone's bedroom tiles: a door
                    // icon over the name.
                    Icon(Icons.Filled.DoorFront, contentDescription = null, modifier = Modifier.size(28.dp).align(Alignment.CenterHorizontally))
                    Text(m.username, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                    Text("Door", modifier = Modifier.align(Alignment.CenterHorizontally))
                    if (badge > 0) Text("$badge new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
        }
        }
        if (appOn("messages")) GlassRoomCard(onClick = { vm.openLivingRoom() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: sofa icon, "Family
            // bulletin", chevron.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Weekend, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(ClanSpaces.livingRoomTitle(vm.isClan()), fontWeight = FontWeight.SemiBold)
                    Text(if (vm.isClan()) "Shared with the whole neighborhood" else "Family bulletin")
                    val b = s.bulletin?.let { s.badges[it.groupIdHex.lowercase()] } ?: 0
                    if (b > 0) Text("$b new in bulletin", color = MaterialTheme.colorScheme.primary)
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (appOn("calendar")) GlassRoomCard(onClick = { vm.openKitchen() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: refrigerator icon,
            // "Calendar on the fridge", chevron.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Kitchen, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (vm.isClan()) "Events" else "Kitchen", fontWeight = FontWeight.SemiBold); Text(if (vm.isClan()) "Neighborhood calendar" else "Calendar on the fridge")
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (ClanSpaces.showsGames(vm.isClan())) GlassRoomCard(onClick = { vm.games.openRoom() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: game controller icon and
            // its dynamic subtitle, word for word.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.SportsEsports, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text("Game Room", fontWeight = FontWeight.SemiBold)
                    val lobby = s.lobbyOccupants.takeIf { it.isNotEmpty() }
                    val open = s.games.count { !it.finished }
                    Text(if (lobby != null) "Voice lobby is live" else if (open > 0) "$open game${if (open == 1) "" else "s"} on the table" else "Checkers at the table")
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (vm.isClan()) {
            GlassRoomCard(onClick = { vm.openStreet() }, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Street", fontWeight = FontWeight.SemiBold)
                        Text("Step out — every family a house")
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val neighborhoods = s.families.getOrNull(s.activeFamily)?.neighborhoods.orEmpty()
        if (!vm.isClan() && neighborhoods.isNotEmpty()) {
            val only = neighborhoods.singleOrNull()
            RoomRow(
                Icons.Filled.Home, only?.displayLabel ?: "Neighborhoods", "Your block — members, bulletin, events",
            ) { if (only != null) vm.openNeighborhood(only.hoodBaseUrl) else vm.openNeighborhoodList() }
        }
        if (vm.isClan()) RoomRow(Icons.Filled.DoorFront, "Front Door", "Invites and membership") { vm.openFrontDoor() }
        // The bottom row of the house, like the
        // iPhone's: the front door (letting people in
        // lives there) and the utility room (settings).
        // A neighborhood has its own front door above, and no utility room.
        if (ClanSpaces.showsUtilityRoom(vm.isClan())) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassRoomCard(onClick = { vm.openFrontDoor() }, modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.DoorFront, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column { Text("Front Door", fontWeight = FontWeight.SemiBold); Text("Let someone in") }
                }
            }
            GlassRoomCard(onClick = { vm.openSettings() }, modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Handyman, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column { Text("Utility Room", fontWeight = FontWeight.SemiBold); Text("Settings") }
                }
            }
        }
    }
    if (showIntercom) IntercomDialog(vm, s, onDismiss = { showIntercom = false })
}

/** One full-width room card: icon, name, what is in it. */
@Composable
private fun RoomRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    GlassRoomCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(subtitle) }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Pick a neighborhood when the family belongs to more than one. */
@Composable
private fun NeighborhoodsScreen(vm: AppViewModel) {
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Neighborhoods") { vm.goHouse() }
        vm.neighborhoods().forEach { n ->
            RoomRow(Icons.Filled.Home, n.displayLabel, n.hoodBaseUrl) { vm.openNeighborhood(n.hoodBaseUrl) }
        }
    }
}

@Composable
private fun StreetScreen(vm: AppViewModel, s: UiState) {
    val houses = vm.streetHouses()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.goHouse() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(vm.neighborhoodName() ?: "Street", style = MaterialTheme.typography.titleLarge)
            }
            IconButton(onClick = { vm.loadNeighborhoodMembers() }, enabled = !s.busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        }
        s.neighborhoodMembersError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.streetVisitNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (s.hostPendingVisits.isNotEmpty()) {
            Text("Knocks at your door", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for (visit in s.hostPendingVisits) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val guestHouse = houses.firstOrNull {
                            it.householdFounderPubkey.equals(visit.visitorHouseholdFounderPubkey, ignoreCase = true)
                        }
                        Text(
                            guestHouse?.householdName ?: "A family",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("Waiting for you to let them in.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.admitHostVisit(visit) },
                                enabled = !s.streetVisitBusy,
                            ) { Text("Admit") }
                            OutlinedButton(
                                onClick = { vm.denyHostVisit(visit) },
                                enabled = !s.streetVisitBusy,
                            ) { Text("Decline") }
                        }
                    }
                }
            }
        }
        if (houses.isEmpty()) {
            Text(
                "No houses on this street yet. When another family joins the neighborhood, their house will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            for (house in houses) {
                if (house.isVisitable) {
                    GlassRoomCard(onClick = { vm.openStreetHouse(house.householdFounderPubkey) }, modifier = Modifier.fillMaxWidth()) {
                        StreetHouseCardContent(house, visitable = true)
                    }
                } else {
                    GlassRoomCard(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        StreetHouseCardContent(house, visitable = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun StreetHouseCardContent(house: StreetHouse, visitable: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(house.householdName, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (house.isFounding) {
                    Text("Founding family", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (house.isYours) {
                    Text("Your house", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (visitable) {
            Text("Knock", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StreetHouseScreen(vm: AppViewModel, s: UiState) {
    val house = vm.streetHouse(s.streetFounderHex)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(house?.householdName ?: "House") { vm.openStreet() }
        when {
            house == null -> Text(
                "This family is no longer on this street. Pull to refresh on the Street.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            !house.isVisitable -> {
                StreetHouseHeader(house)
                Text(
                    "This is your house. It is not a place you visit from the Street.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                StreetHouseHeader(house)
                s.streetVisitError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (s.streetVisitBusy) {
                    Text("Knocking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val status = s.streetVisit?.status
                val knock = when (status) {
                    "pending" -> "Knock sent — waiting for the host family to let you in."
                    else -> "You knocked and are visiting the ${house.householdName} house."
                }
                // Not everyone on a visit may post on the board, so this only says what it is.
                val body = "$knock The whole street shares one Bulletin Board, and this house has no separate chat or photos."
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GlassRoomCard(onClick = { vm.openStreetBulletinBoard() }, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.Weekend, contentDescription = null, modifier = Modifier.size(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Bulletin Board", fontWeight = FontWeight.SemiBold)
                            Text("The whole neighborhood's shared board", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StreetHouseHeader(house: StreetHouse) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
            Text(house.householdName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (house.isFounding) {
            Text("Founding family", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (house.isYours) {
            Text("Your house", fontWeight = FontWeight.Bold)
        }
    }
}

/** House intercom banner: the newest announcement until dismissed. */
@Composable
private fun AnnouncementBanner(vm: AppViewModel, announcement: win.tinyweb.wire.NodeAnnouncement) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(vm.announcementAuthorName(announcement), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(announcement.text, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { vm.dismissHouseAnnouncement(announcement) }) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss announcement")
            }
        }
    }
}

/** Parent-only composer for a house-wide announcement. */
@Composable
private fun IntercomDialog(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Intercom") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Everyone in the house will see this at the top of Home.")
                OutlinedTextField(
                    draft, { draft = it },
                    label = { Text("Announcement") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6,
                )
                s.intercomNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.postAnnouncement(draft) { onDismiss() } },
                enabled = draft.trim().isNotEmpty(),
            ) { Text("Announce") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The library shelf. Watching is on the TV, together — there is
 * no solo player (togetherness rule, Nov 19, 2026) — but the shelf
 * itself can now be filled and pruned from this phone: add submits
 * a library item (166) after its media is uploaded, and delete
 * sends the signed tombstone the box's DELETE route requires.
 */
@Composable
private fun ShelfList(vm: AppViewModel, s: UiState) {
    var addTitle by remember { mutableStateOf("") }
    var addKind by remember { mutableStateOf("movie") }
    var addShow by remember { mutableStateOf("") }
    var addSeason by remember { mutableStateOf("") }
    var addEpisode by remember { mutableStateOf("") }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            vm.addVideo(uri, addTitle, addKind, addShow, addSeason.toIntOrNull() ?: 0, addEpisode.toIntOrNull() ?: 0)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("On the shelf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.loadWatch() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        Text(
            "Everything on the shelf is watched together on the TV.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.watchWarning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.watchItems.isEmpty() && s.watchWarning == null) {
            Text("Nothing on the shelf yet — add a video below, or use the family web page.")
        }
        s.watchItems.forEach { item ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                WatchPickerRow(s, item, onClick = null, contentColor = MaterialTheme.colorScheme.onSurface)
                if (Capability.DELETE in item.can) TextButton(onClick = { vm.deleteWatchItem(item) }, enabled = !s.busy) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Delete from shelf", modifier = Modifier.padding(start = 6.dp))
                }
                HorizontalDivider()
            }
        }
        // Add flow: pick a video; copy/upload progress and refusals are honest.
        Text("Add a video", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(addTitle, { addTitle = it }, label = { Text("Title (blank uses the file name)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { addKind = "movie" }, enabled = addKind != "movie") { Text("Movie") }
            TextButton(onClick = { addKind = "episode" }, enabled = addKind != "episode") { Text("Episode") }
        }
        if (addKind == "episode") {
            OutlinedTextField(addShow, { addShow = it }, label = { Text("Show name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(addSeason, { addSeason = it.filter { c -> c.isDigit() } }, label = { Text("Season") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(addEpisode, { addEpisode = it.filter { c -> c.isDigit() } }, label = { Text("Episode") }, modifier = Modifier.weight(1f), singleLine = true)
            }
        }
        Button(
            onClick = { picker.launch("video/*") },
            enabled = !s.busy && s.watchAdd.phase != "copying" && s.watchAdd.phase != "uploading",
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Pick a video to add") }
        s.watchAdd.message?.let { msg ->
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (s.watchAdd.phase == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.watchAdd.phase == "done" || s.watchAdd.phase == "failed") {
                TextButton(onClick = { vm.clearWatchAdd() }) { Text("Dismiss") }
            }
        }
    }
}

/**
 * The one living-room TV, mirroring iOS TVCardView (WatchViews.swift):
 * a glass card, "Living Room TV" header with the status word, and —
 * when on — one tappable row (landscape poster, title, position,
 * remote holder, couch names) that joins the player. When off, the
 * single "Put something on" button opens the library picker. All
 * transport, couch chat and remote passing live in the player, as
 * on iOS; nothing is duplicated on this card.
 */
@Composable
private fun TvCard(vm: AppViewModel, s: UiState) {
    val tv = s.tvState
    val names = remember(s.members) { s.members.associate { it.pubkeyHex.lowercase() to it.username } }
    fun nameOf(hex: String) = names[hex.lowercase()] ?: hex.take(8)
    var showPicker by remember { mutableStateOf(false) }
    val on = tv != null && tv.isOn
    val item = if (on) s.watchItems.firstOrNull { it.itemIdHex.equals(tv!!.itemIdHex, ignoreCase = true) } else null
    val nowSec = System.currentTimeMillis() / 1000
    val runtime = item?.runtimeSeconds ?: 0L
    val standingBy = on && win.tinyweb.wire.TvMath.isStandingBy(tv!!, runtime, nowSec)
    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Tv, contentDescription = null, modifier = Modifier.size(24.dp))
            Text("Living Room TV", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (on) {
                Text(
                    tvStatusLabel(standingBy, tv!!.status),
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!on) {
            Text("TV is off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Tv, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Put something on", modifier = Modifier.padding(start = 8.dp))
            }
        } else {
            Row(
                Modifier.fillMaxWidth().clickable { vm.sitOnCouch(); vm.openTvPlayer() },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val poster = item?.let { s.posters[it.posterBlobHex.lowercase()] }
                Box(
                    Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (poster != null) {
                        Image(poster.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    } else {
                        Icon(Icons.Filled.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item?.title ?: "On TV", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                    if (standingBy) {
                        Text(tvStandingByText(item?.title), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        formatTvPosition(win.tinyweb.wire.TvMath.displayPositionSeconds(tv!!, runtime, nowSec)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Remote: ${nameOf(tv!!.remoteMemberHex)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.couchSeats.isNotEmpty()) {
                        Text(
                            "On the couch: ${s.couchSeats.joinToString(", ") { nameOf(it.memberHex) }}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        )
                    }
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
            Text("Tap to join the TV", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.tvNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF9800)) }
        s.tvRefusal?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    if (showPicker) {
        // The library picker (iOS TVLibraryPicker, "Put on the TV"):
        // a plain list of shelf rows with a Cancel action.
        Column(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showPicker = false }) { Text("Cancel") }
                Text("Put on the TV", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            if (s.watchItems.isEmpty()) Text("Nothing on the shelf yet — add a video from the shelf below.")
            s.watchItems.forEach { pickerItem ->
                WatchPickerRow(s, pickerItem, onClick = { showPicker = false; vm.turnOnTv(pickerItem) }, contentColor = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun LivingRoomScreen(vm: AppViewModel, s: UiState) {
    val apps = s.enabledApps
    fun appOn(name: String) = apps == null || name in apps
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(ClanSpaces.livingRoomTitle(vm.isClan())) { vm.goHouse() }
        // iOS LivingRoomView order: the TV first, then the photo
        // wall, the other groups, and the family bulletin.
        // Watch/TV stays home in this slice (P5 report).
        if (ClanSpaces.showsWatchTv(vm.isClan())) TvCard(vm, s)
        if (appOn("messages") && s.conversations.isNotEmpty()) {
            Text("Direct", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.conversations.sortedByDescending { it.lastMessageTimestamp }.forEach { conv ->
                val partnerHex = Hex.encode(conv.partnerPubkey)
                val name = s.members.firstOrNull { it.pubkeyHex.equals(partnerHex, ignoreCase = true) }?.username
                    ?: partnerHex.take(8) + "…"
                Card(onClick = { vm.openDirectChatByHex(partnerHex) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        val preview = conversationLastMessagePreviewText(conv.lastMessagePreview)
                        Text(
                            preview ?: "Encrypted message · ${fmtTime(conv.lastMessageTimestamp)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (conv.unreadCount > 0) {
                            Text("${conv.unreadCount} new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (appOn("photos")) {
            GlassRoomCard(onClick = { vm.openPhotoWall() }, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Photo Wall", fontWeight = FontWeight.SemiBold)
                        if (s.unseenPhotoCount > 0) Text("${s.unseenPhotoCount} new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        s.bulletin?.let { b ->
            Card(onClick = { vm.openGroupChat(b) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text(ClanSpaces.bulletinLabel(vm.isClan(), b.name), fontWeight = FontWeight.SemiBold); Text(if (vm.isClan()) "Everyone in the neighborhood" else "Everyone in the family")
            } }
            // No voice lobby in the living room (William,
            // Nov 20, 2026): the lobby lives in the game
            // room only. The bulletin card above is chat.
        } ?: Text(if (vm.isClan()) "No bulletin board yet. The neighborhood's box sets it up, and it will appear here once it's ready." else "No family chat yet. Your family box sets it up, and it will appear here once it's ready.")
        Text("Other groups", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        s.groups.filter { it.groupIdHex != s.bulletin?.groupIdHex }.forEach { g ->
            Card(onClick = { vm.openGroupChat(g) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text(g.name, fontWeight = FontWeight.SemiBold); Text("${g.membersHex.size} members")
                s.groupCallSummaries[g.groupIdHex.lowercase()]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } }
        }
        if (s.groups.isEmpty()) Text("No group conversations yet.")
        if (ClanSpaces.showsWatchTv(vm.isClan())) ShelfList(vm, s)
    }
}

@Composable
private fun PhotoImageView(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val id = blobIdHex.lowercase()
    LaunchedEffect(id) { vm.fetchWallPhotoImage(id) }
    val bmp = s.photoImages[id]
    when {
        bmp != null -> Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)))
        s.wallPhotoFailedIds.contains(id) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("This photo couldn't load.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { vm.fetchWallPhotoImage(id) }) { Text("Try again") }
        }
        else -> Text("Loading photo…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
    }
}

@Composable
private fun PhotoCommentList(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val comments = s.feedComments[blobIdHex.lowercase()].orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.feedCommentErrors[blobIdHex.lowercase()]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (comments.isEmpty()) Text("No comments yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        comments.forEach { comment ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(photoAuthorLabel(comment.memberPubkey, s.identity?.memberHex(), s.members), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                    Text(fmtTime(comment.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(comment.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PhotoCommentComposer(vm: AppViewModel, s: UiState, blobIdHex: String) {
    var commentText by remember(blobIdHex) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Add a comment", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(commentText, { commentText = it }, label = { Text("Write a comment") }, modifier = Modifier.weight(1f))
            Button(
                onClick = { val sent = commentText; vm.sendFeedComment(blobIdHex, sent) { if (commentText == sent) commentText = "" } },
                enabled = commentText.isNotBlank() && blobIdHex.trim().lowercase() !in s.feedCommentPosting,
            ) { Text("Post") }
        }
    }
}

@Composable
private fun PhotoPostCard(vm: AppViewModel, s: UiState, post: win.tinyweb.wire.NodePhotoPost) {
    LaunchedEffect(post.blobId) { vm.loadFeedComments(post.blobId) }
    Card(onClick = { vm.openPhotoDetail(post) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(fmtTime(post.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PhotoImageView(vm, s, post.blobId)
            if (post.caption.isNotEmpty()) Text("${photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members)} ${post.caption}", style = MaterialTheme.typography.bodyMedium)
            Text(photoCommentCountLabel(post.commentCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PhotoCommentList(vm, s, post.blobId)
            PhotoCommentComposer(vm, s, post.blobId)
        }
    }
}

@Composable
private fun PhotoWallScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingImageData by remember { mutableStateOf<ByteArray?>(null) }
    var captionDraft by remember { mutableStateOf("") }
    var showCaption by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            // A failed load hands over empty data on purpose: image
            // preparation then fails with the plain unreadable-photo
            // error in the feed instead of the pick failing silently.
            pendingImageData = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            } catch (e: Exception) { ByteArray(0) }
            captionDraft = ""
            showCaption = true
        }
    }
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitleRow("Photo Wall") { vm.openLivingRoom() }
        Button(onClick = { picker.launch("image/*") }, enabled = !s.isPostingWallPhoto) { Text(if (s.isPostingWallPhoto) "Posting…" else "Add photo") }
        s.wallPhotoPostError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.wallPosts.isEmpty()) {
            if (s.photoWallError != null) Text("Photos couldn't load: ${s.photoWallError}", color = MaterialTheme.colorScheme.error)
            else Text("No photos on the wall yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            s.photoWallError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.wallPosts.forEach { post -> PhotoPostCard(vm, s, post) }
        }
    }
    if (showCaption) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!s.isPostingWallPhoto) showCaption = false },
            title = { Text("New Photo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pendingImageData?.let { bytes ->
                        val bmp = remember(bytes) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(captionDraft, { captionDraft = it }, label = { Text("Add a caption (optional)") })
                }
            },
            confirmButton = {
                Button(
                    onClick = { val pending = pendingImageData; val caption = captionDraft; if (pending != null) vm.postWallPhoto(pending, caption); showCaption = false },
                    enabled = !s.isPostingWallPhoto && pendingImageData != null,
                ) { Text(if (s.isPostingWallPhoto) "Posting…" else "Post") }
            },
            dismissButton = { TextButton(onClick = { showCaption = false }, enabled = !s.isPostingWallPhoto) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PhotoDetailScreen(vm: AppViewModel, s: UiState) {
    val post = s.wallPosts.firstOrNull { it.blobId.equals(s.photoDetailBlobId, ignoreCase = true) }
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitleRow("Photo") { vm.backToPhotoWall() }
        if (post == null) {
            Text("This photo isn't on the wall anymore.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LaunchedEffect(post.blobId) { vm.loadFeedComments(post.blobId) }
            PhotoImageView(vm, s, post.blobId)
            if (post.caption.isNotEmpty()) Text("${photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members)} ${post.caption}", style = MaterialTheme.typography.bodyMedium)
            Text("Comments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            PhotoCommentList(vm, s, post.blobId)
            PhotoCommentComposer(vm, s, post.blobId)
        }
    }
}

@Composable
private fun BedroomScreen(vm: AppViewModel, s: UiState) {
    val m = s.bedroomMember ?: return
    val mine = m.pubkeyHex.equals(s.identity?.memberHex(), true)
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingCallVideo by remember { mutableStateOf<Boolean?>(null) }
    val callPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val video = pendingCallVideo; pendingCallVideo = null
        if (video != null && results.values.all { it }) vm.startCall(m, video)
    }
    fun requestCall(video: Boolean) {
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.startCall(m, video) else { pendingCallVideo = video; callPermissionLauncher.launch(missing.toTypedArray()) }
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
                    IconButton(onClick = { vm.dismissMissed(m.pubkeyHex) }) { Icon(Icons.Filled.Close, contentDescription = "Dismiss") }
                }
                val voiceNote = vm.voiceNoteFor(m.pubkeyHex)
                if (voiceNote != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        IconButton(onClick = { vm.toggleVoiceNotePlayback(voiceNote) }) { Icon(if (s.playingVoiceNoteCallId == voiceNote.callId) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = if (s.playingVoiceNoteCallId == voiceNote.callId) "Stop" else "Play voice note") }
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
            Card(onClick = { vm.openFamilyMap(m.pubkeyHex) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text("📍 ${if (place != null) place else "%.4f, %.4f".format(loc.latitude, loc.longitude)}", fontWeight = FontWeight.SemiBold)
                Text("Updated ${freshnessText(loc.updatedAt, System.currentTimeMillis() / 1000)} · tap to see the family map", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
        Text(m.pubkeyHex.take(16) + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!mine) {
            val unread = s.badges[m.pubkeyHex.lowercase()] ?: 0
            Button(onClick = { vm.openDirectChat(m) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Chat, if (unread > 0) "Message ${m.username} \u00b7 $unread new" else "Message ${m.username}") }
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

/** The title/start/end fields shared by the New event form and the Edit event form. */
@Composable
private fun EventFormFields(
    title: String, onTitleChange: (String) -> Unit,
    start: String, onStartChange: (String) -> Unit,
    end: String, onEndChange: (String) -> Unit,
) {
    OutlinedTextField(title, onTitleChange, label = { Text("Title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(start, onStartChange, label = { Text("Start (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(end, onEndChange, label = { Text("End (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun KitchenScreen(vm: AppViewModel, s: UiState) {
    var detailEvent by remember { mutableStateOf<NodeClient.EventRow?>(null) }
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var dateProblem by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { vm.goHouse() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(ClanSpaces.kitchenTitle(vm.isClan()), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.loadEvents(); if (!vm.isClan()) vm.loadChores() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (ClanSpaces.showsFamilyMap(vm.isClan())) Card(onClick = { vm.openFamilyMap(null) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
            Text("🗺 Family map", fontWeight = FontWeight.SemiBold)
            Text(when (s.locations.size) {
                0 -> "Nobody is sharing their location right now."
                1 -> "1 person is sharing their location."
                else -> "${s.locations.size} people are sharing their location."
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
        if (ClanSpaces.showsChores(vm.isClan())) ChoreChartSection(vm, s)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.events, key = { it.eventIdHex }) { e -> Card(onClick = { detailEvent = e }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text(e.title, fontWeight = FontWeight.SemiBold); Text("${fmtEvent(e.startUnix)} → ${fmtEvent(e.endUnix)}")
                if (e.location.isNotEmpty()) Text(e.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                EventRsvpSection(vm, s, e)
            } } }
        }
        if (s.events.isEmpty()) Text("No events yet.")
        detailEvent?.let { e -> EventDetailDialog(vm, s, e, onDismiss = { detailEvent = null }) }
        Text("New event", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        EventFormFields(title, { title = it }, start, { start = it }, end, { end = it })
        dateProblem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            val from = runCatching { fmt.parse(start.trim())!!.time / 1000 }.getOrNull()
            val to = runCatching { fmt.parse(end.trim())!!.time / 1000 }.getOrNull()
            if (from == null || to == null) {
                dateProblem = "Write the start and end like 2026-12-24 18:30."
            } else {
                dateProblem = null
                val sent = title
                vm.createEvent(sent, from, to) { if (title == sent) title = "" }
            }
        }, enabled = !s.busy && title.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Add, "Create event") }
    }
}

/** One event in full: fields plus the RSVP section; Edit/Delete for the creator only. */
@Composable
private fun EventDetailDialog(vm: AppViewModel, s: UiState, event: NodeClient.EventRow, onDismiss: () -> Unit) {
    val live = s.events.firstOrNull { it.eventIdHex.equals(event.eventIdHex, ignoreCase = true) } ?: event
    val creator = vm.isMyEvent(live)
    var showEdit by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(live.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${fmtEvent(live.startUnix)} → ${fmtEvent(live.endUnix)}")
                if (live.allDay) Text("All day", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (live.location.isNotEmpty()) Text(live.location)
                if (live.notes.isNotEmpty()) Text(live.notes)
                EventRsvpSection(vm, s, live)
                if (creator) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showEdit = true }) { Text("Edit") }
                        TextButton(onClick = { showDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    if (showEdit) EditEventDialog(vm, s, live, onDismiss = { showEdit = false })
    if (showDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete this event? It will be removed from the family calendar.") },
            confirmButton = {
                Button(onClick = { showDelete = false; onDismiss(); vm.deleteEvent(live) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
        )
    }
}

/** The New event form's fields, prefilled; saving sends a new version of the event. */
@Composable
private fun EditEventDialog(vm: AppViewModel, s: UiState, event: NodeClient.EventRow, onDismiss: () -> Unit) {
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var title by remember(event.eventIdHex) { mutableStateOf(event.title) }
    var start by remember(event.eventIdHex) { mutableStateOf(fmt.format(Date(event.startUnix * 1000))) }
    var end by remember(event.eventIdHex) { mutableStateOf(fmt.format(Date(event.endUnix * 1000))) }
    // An error from before this dialog opened is not about this save.
    var tried by remember(event.eventIdHex) { mutableStateOf(false) }
    val parsedStart = remember(start) { runCatching { fmt.parse(start.trim())!!.time / 1000 }.getOrNull() }
    val parsedEnd = remember(end) { runCatching { fmt.parse(end.trim())!!.time / 1000 }.getOrNull() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit event") },
        text = {
            Column {
                EventFormFields(title, { title = it }, start, { start = it }, end, { end = it })
                if (tried) s.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { tried = true; vm.updateEvent(event, title, parsedStart!!, parsedEnd!!) { onDismiss() } },
                enabled = !s.busy && title.isNotBlank() && parsedStart != null && parsedEnd != null && parsedEnd >= parsedStart,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The chore chart on the fridge: every chore with its kid, its
 * repeat and its state in plain words, plus the one right action
 * for whoever is looking. A failed fetch says so here instead of
 * showing an empty chart.
 */
@Composable
private fun ChoreChartSection(vm: AppViewModel, s: UiState) {
    var showAddChore by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Chore chart", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (Capability.MANAGE in s.choresCan) {
                    TextButton(onClick = { vm.clearChoreNotice(); showAddChore = true }) { IconText(Icons.Filled.Add, "Add a chore") }
                }
            }
            s.choreNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            when {
                s.choresError != null && s.chores.isEmpty() ->
                    Text("Chores couldn't load: ${s.choresError}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                s.chores.isEmpty() ->
                    Text("No chores yet — the chart is clear.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    s.choresError?.let { Text("Couldn't refresh the chart: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.chores.forEachIndexed { index, chore ->
                        ChoreRow(vm, s, chore)
                        if (index != s.chores.lastIndex) HorizontalDivider()
                    }
                }
            }
        }
    }
    if (showAddChore) AddChoreDialog(vm, s, onDismiss = { showAddChore = false })
}

/** One chore on the chart, with the action the viewer may take. */
@Composable
private fun ChoreRow(vm: AppViewModel, s: UiState, chore: NodeChore) {
    val posting = s.chorePostingIds.contains(chore.choreId)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(chore.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (Capability.MANAGE in s.choresCan) {
                IconButton(onClick = { vm.deleteChore(chore) }, enabled = !posting) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${chore.title}")
                }
            }
        }
        // "Sam · to do · every day" — the repeat shows only when the chore actually repeats.
        val detail = buildList {
            add(vm.choreKidName(chore))
            add(chore.stateLabel)
            chore.repeatKind.chartLabel?.let { add(it) }
        }.joinToString(" · ")
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (Capability.MARK_DONE in chore.can && chore.state == "open") {
                Button(onClick = { vm.markChoreDone(chore) }, enabled = !posting) { Text("Mark done") }
            }
            if (Capability.MANAGE in s.choresCan && chore.state == "awaiting_confirmation") {
                Button(onClick = { vm.confirmChore(chore) }, enabled = !posting) { Text("Confirm") }
                OutlinedButton(onClick = { vm.reopenChore(chore) }, enabled = !posting) { Text("Send back") }
            }
        }
    }
}

/** Composer for a new chore: a title, one kid, and how often it repeats. */
@Composable
private fun AddChoreDialog(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var kidHex by remember { mutableStateOf(s.members.firstOrNull()?.pubkeyHex ?: "") }
    var repeat by remember { mutableStateOf(ChoreRepeat.NONE) }
    var kidMenuOpen by remember { mutableStateOf(false) }
    var repeatMenuOpen by remember { mutableStateOf(false) }
    val kidName = s.members.firstOrNull { it.pubkeyHex == kidHex }?.username ?: ""
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a chore") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("Who is it for?", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (s.members.isEmpty()) {
                    Text("No family members to choose from yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Box {
                        OutlinedButton(onClick = { kidMenuOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(if (kidName.isEmpty()) "Kid" else kidName) }
                        DropdownMenu(expanded = kidMenuOpen, onDismissRequest = { kidMenuOpen = false }) {
                            s.members.forEach { member ->
                                DropdownMenuItem(text = { Text(member.username) }, onClick = { kidHex = member.pubkeyHex; kidMenuOpen = false })
                            }
                        }
                    }
                }
                Text("How often?", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Box {
                    OutlinedButton(onClick = { repeatMenuOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(repeat.pickerLabel) }
                    DropdownMenu(expanded = repeatMenuOpen, onDismissRequest = { repeatMenuOpen = false }) {
                        ChoreRepeat.entries.forEach { kind ->
                            DropdownMenuItem(text = { Text(kind.pickerLabel) }, onClick = { repeat = kind; repeatMenuOpen = false })
                        }
                    }
                }
                s.choreNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.createChore(title, kidHex, repeat) { onDismiss() } },
                enabled = title.trim().isNotEmpty() && kidHex.isNotEmpty() && !s.chorePostingIds.contains("new"),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One event's answers, shown in its Kitchen card: your own Going /
 * Not going buttons, then the names under each answer. Members
 * with no response are not listed anywhere.
 */
@Composable
private fun EventRsvpSection(vm: AppViewModel, s: UiState, event: NodeClient.EventRow) {
    val key = event.eventIdHex.trim().lowercase()
    val rsvps = s.rsvpsByEvent[key] ?: emptyList()
    val error = s.rsvpErrorsByEvent[key]
    val posting = s.rsvpPostingEventIds.contains(key)
    val myStatus = EventRsvps.myStatus(rsvps, s.identity?.memberHex())
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
        HorizontalDivider()
        if (error != null) {
            Text(
                "Answers aren't available right now. $error",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RsvpAnswerButton("Going", EventRsvps.GOING_STATUS, myStatus, posting) { vm.postRsvp(event.eventIdHex, it) }
            RsvpAnswerButton("Not going", EventRsvps.NOT_GOING_STATUS, myStatus, posting) { vm.postRsvp(event.eventIdHex, it) }
        }
        if (rsvps.isEmpty() && error == null) {
            Text(
                "No answers yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RsvpNameGroup("Going", EventRsvps.going(rsvps), s)
        RsvpNameGroup("Not going", EventRsvps.notGoing(rsvps), s)
    }
}

@Composable
private fun RsvpAnswerButton(
    title: String, status: String, myStatus: String?, posting: Boolean,
    onAnswer: (String) -> Unit,
) {
    if (myStatus == status) {
        Button(onClick = { onAnswer(status) }, enabled = !posting) { Text(title) }
    } else {
        OutlinedButton(onClick = { onAnswer(status) }, enabled = !posting) { Text(title) }
    }
}

@Composable
private fun RsvpNameGroup(title: String, group: List<NodeEventRsvp>, s: UiState) {
    if (group.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        for (rsvp in group) {
            val name = s.members.firstOrNull { it.pubkeyHex.lowercase() == rsvp.memberHex.lowercase() }?.username
                ?: rsvp.memberHex.lowercase().take(8)
            Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InviteSomeoneSection(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.startParentPresence() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        vm.openParentInvite()
        if (BlePermissions.granted(context)) vm.startParentPresence() else bleLauncher.launch(BlePermissions.required())
        onDispose { vm.closeParentInvite() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Invite someone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val invitePayload = remember(s.parentInviteId, s.nodeUrl, s.activeFamily) { vm.parentInvitePayload() }
        Text("Ask the person joining to scan this code with TinyWeb on their phone, then enter their name. The code only says which family is yours — you still let them in yourself when they appear below.")
        if (invitePayload != null) QrCodeImage(invitePayload, modifier = Modifier.fillMaxWidth())
        vm.parentInviteCaption()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Their phone needs to stay on its waiting screen while you let them in.")
        s.bleParentMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.expectedJoinerName?.let { Text("$it is asking to join. They will appear below when nearby.") }
        if (s.nearbyJoiners.isEmpty()) {
            Text("Looking for people nearby…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            s.nearbyJoiners.forEach { nearby ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            buildString {
                                append(nearby.displayName)
                                if (nearby.bandLabel.isNotEmpty()) append(" — ${nearby.bandLabel}")
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = if (nearby.isWeak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                        Text("Role", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        win.tinyweb.wire.EnrollApproval.offeredRoles.filter { it in s.approvalsCan.assignableRoles }.forEach { role ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = nearby.selectedRole == role,
                                    onClick = { vm.selectApprovalRole(nearby.address, role) },
                                    enabled = !s.isPresenceApproving,
                                )
                                Text(familyRoleDisplayName(role))
                            }
                        }
                        if (Capability.APPROVE in s.approvalsCan && win.tinyweb.wire.EnrollApproval.ROLE_SUPER_USER !in s.approvalsCan.assignableRoles) {
                            Text("Only the founder can add a super user.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (nearby.selectedRole != win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                            Text("Kind", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            win.tinyweb.wire.EnrollApproval.offeredKinds.forEach { kind ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = nearby.selectedMembershipKind == kind,
                                        onClick = { vm.selectApprovalKind(nearby.address, kind) },
                                        enabled = !s.isPresenceApproving,
                                    )
                                    Text(membershipKindDisplayName(kind))
                                }
                            }
                        }
                        if (nearby.selectedRole == win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                            Text("Sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            s.familyRoles.filter { !it.memberHex.equals(nearby.memberHex ?: "", ignoreCase = true) }.forEach { sponsor ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = nearby.selectedSponsorHex?.equals(sponsor.memberHex, ignoreCase = true) == true,
                                        onClick = { vm.selectApprovalSponsor(nearby.address, sponsor.memberHex) },
                                        enabled = !s.isPresenceApproving,
                                    )
                                    Text(vm.memberDisplayName(sponsor.memberHex))
                                }
                            }
                            win.tinyweb.wire.EnrollApproval.pickError(
                                nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex,
                            )?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        nearby.approvalError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(
                            onClick = { vm.approveNearby(nearby.address) },
                            enabled = !s.isPresenceApproving && Capability.APPROVE in s.approvalsCan && win.tinyweb.wire.EnrollApproval.pickError(
                                nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex,
                            ) == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { IconText(Icons.Filled.PersonAdd, allowButtonLabel(nearby.displayName)) }
                    }
                }
            }
        }
        s.joinApprovalStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun BoxSyncSection(s: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Box sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        when {
            s.syncStatusError != null -> Text(s.syncStatusError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.syncStatus != null -> {
                val st = s.syncStatus
                Text("This box holds ${st.ownRecords} records and ${st.ownBlobs} photos and files")
                if (st.peers.isEmpty()) {
                    Text("No other boxes yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    st.peers.forEach { peer ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(peer.hostname, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (peer.trusted) "Trusted" else "Not trusted",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            peer.lastRoundUnix?.let { ts ->
                                Text(
                                    "Last sync ${fmtTime(ts)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(win.tinyweb.wire.syncPeerDetailLine(peer))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocationSection(vm: AppViewModel, s: UiState) {
    val fam = s.families.getOrNull(s.activeFamily) ?: return
    val mode = fam.locationMode
    var pendingMode by remember { mutableStateOf<String?>(null) }
    val bgLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> val m = pendingMode; pendingMode = null; if (granted && m != null) vm.setLocationMode(m) else vm.onLocationPermissionDenied() }
    val fgLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val m = pendingMode
        val granted = results[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
        when {
            !granted || m == null -> { pendingMode = null; vm.onLocationPermissionDenied() }
            m == LocationModes.ALWAYS && !vm.hasBackgroundLocation() -> bgLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else -> { pendingMode = null; vm.setLocationMode(m) }
        }
    }
    fun choose(m: String) {
        when {
            m == LocationModes.OFF -> vm.setLocationMode(m)
            !vm.hasFineLocation() -> { pendingMode = m; fgLauncher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) }
            m == LocationModes.ALWAYS && !vm.hasBackgroundLocation() -> { pendingMode = m; bgLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            else -> vm.setLocationMode(m)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Location", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Share where you are with your family, so you can meet up and coordinate. Only people in this family can see it, only while sharing is on, and there is no history — just where you are now.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf(
            LocationModes.OFF to ("Off" to "You do not share your location with this family."),
            LocationModes.WHILE_USING to ("While using" to "Share while TinyWeb is open on this phone."),
            LocationModes.ALWAYS to ("Always" to "Share even when TinyWeb is in the background. A note in your notifications shows while it is on."),
        ).forEach { (m, labelDesc) ->
            Row(Modifier.fillMaxWidth()) {
                RadioButton(selected = mode == m, onClick = { choose(m) })
                Column {
                    Text(labelDesc.first, fontWeight = FontWeight.SemiBold)
                    Text(labelDesc.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(if (fam.locationPrecise) "Precise" else "Approximate", fontWeight = FontWeight.SemiBold)
                Text(
                    if (fam.locationPrecise) "Your family sees your location as exactly as this phone knows it."
                    else "Your location is rounded to about a kilometre on this phone before it is sent. Your exact location never leaves this phone.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = fam.locationPrecise, onCheckedChange = { vm.setLocationPrecise(it) }, enabled = mode != LocationModes.OFF)
        }
        if (mode != LocationModes.OFF && !vm.hasFineLocation()) {
            Text("Location sharing is on here, but this phone has not allowed TinyWeb to use your location, so nothing is being shared. Open Settings, tap Apps, TinyWeb, Permissions, Location, and allow it.", color = MaterialTheme.colorScheme.error)
        }
        s.locationMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun FamilyMapScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val names = remember(s.members) { s.members.associate { it.pubkeyHex.lowercase() to it.username } }
    var selectedHex by remember(s.mapFocusMemberHex, s.locations.size) {
        mutableStateOf(s.mapFocusMemberHex ?: s.locations.firstOrNull()?.memberHex)
    }
    val selected = s.locations.firstOrNull { it.memberHex.equals(selectedHex, ignoreCase = true) }
    val selectedMember = s.members.firstOrNull { it.pubkeyHex.equals(selectedHex, ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { vm.openKitchen() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Family map", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.loadLocations() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (s.locations.isEmpty()) {
            Text("Nobody is sharing their location right now. When someone in the family turns sharing on, they will appear here.")
        } else {
            // OpenStreetMap tiles via osmdroid: open source, no API key needed.
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    org.osmdroid.config.Configuration.getInstance().userAgentValue = ctx.packageName
                    org.osmdroid.views.MapView(ctx).apply {
                        setTileSource(org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        controller.setZoom(13.0)
                    }
                },
                update = { map ->
                    map.overlays.clear()
                    for (row in s.locations) {
                        val name = names[row.memberHex.lowercase()] ?: "Family member"
                        val marker = org.osmdroid.views.overlay.Marker(map)
                        marker.position = org.osmdroid.util.GeoPoint(row.latitude, row.longitude)
                        marker.title = name
                        marker.snippet = "Updated ${freshnessText(row.updatedAt, System.currentTimeMillis() / 1000)}"
                        marker.setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_BOTTOM)
                        marker.setOnMarkerClickListener { m, mv ->
                            selectedHex = row.memberHex; m.showInfoWindow(); mv.controller.animateTo(m.position); true
                        }
                        map.overlays.add(marker)
                        if (row.memberHex.equals(selectedHex, ignoreCase = true)) {
                            map.controller.setCenter(marker.position)
                        }
                    }
                    if (s.mapFocusMemberHex == null && selectedHex == null) s.locations.firstOrNull()?.let {
                        map.controller.setCenter(org.osmdroid.util.GeoPoint(it.latitude, it.longitude))
                    }
                    map.invalidate()
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            if (selected != null) {
                val name = selectedMember?.username ?: names[selected.memberHex.lowercase()] ?: "Family member"
                val place = s.placeNames[selected.memberHex.lowercase()]
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Text(place ?: "%.4f, %.4f".format(selected.latitude, selected.longitude))
                    Text("Updated ${freshnessText(selected.updatedAt, System.currentTimeMillis() / 1000)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                if (selectedMember != null) {
                    Button(onClick = { vm.enterBedroom(selectedMember) }, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.DoorFront, "Open ${selectedMember.username}'s room") }
                }
            } else {
                Text("Tap a pin to see who it is.")
            }
        }
    }
}

/**
 * "Your families" — on the iPhone the same card sits at the front
 * door and in the utility room. Rows are not tap-to-switch; only the
 * labeled "Switch to …" button runs a switch, after confirmation.
 */
@Composable
private fun YourFamiliesCard(vm: AppViewModel, s: UiState) {
    var familyToSwitchTo by remember { mutableStateOf<Int?>(null) }
    var familyToForget by remember { mutableStateOf<Int?>(null) }
    val activeFamily = s.families.getOrNull(s.activeFamily)
    val pending = familyToSwitchTo?.let { s.families.getOrNull(it) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        FamilySwitcherClarity.currentFamilyBanner(activeFamily?.switcherTitle)?.let { banner ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                Column {
                    Text(banner, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        FamilySwitcherClarity.bannerCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        s.families.forEachIndexed { i, f ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(f.switcherTitle, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        if (f.displayHouseholdName != null) {
                            Text(f.identity.displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(f.identity.nodeBaseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        f.kindCaption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (i == s.activeFamily && vm.iAmHelper()) {
                            Text(HELPER_HOUSE_CAPTION, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(if (f.identity.enrolled) "Enrolled" else "Pending approval", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    when {
                        i == s.activeFamily -> IconText(Icons.Filled.CheckCircle, FamilySwitcherClarity.currentFamilyLabel)
                        FamilySwitcherClarity.isSwitchable(i, s.activeFamily)
                            && FamilySwitcherClarity.showsSwitchControls(s.families.size) -> {
                            OutlinedButton(onClick = { familyToSwitchTo = i }) {
                                Text(FamilySwitcherClarity.switchButtonTitle(f.switcherTitle))
                            }
                        }
                    }
                }
                TextButton(
                    onClick = { familyToForget = i },
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                ) {
                    Text("Forget this family", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    familyToForget?.let { forgetIndex ->
        val target = s.families.getOrNull(forgetIndex)
        if (target != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { familyToForget = null },
                title = { Text("Forget this family?") },
                text = {
                    Text(
                        "This phone will forget its sign-in for ${target.switcherTitle}, and you will need to join again to use it here.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        vm.forgetFamily(forgetIndex)
                        familyToForget = null
                    }) {
                        Text("Forget this family", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { familyToForget = null }) { Text("Cancel") } },
            )
        }
    }
    pending?.let { target ->
        val targetIndex = familyToSwitchTo!!
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { familyToSwitchTo = null },
            title = { Text(FamilySwitcherClarity.confirmationTitle(target.switcherTitle)) },
            text = {
                Text(
                    FamilySwitcherClarity.confirmationMessage(
                        currentName = activeFamily?.switcherTitle,
                        targetName = target.switcherTitle,
                    ),
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.switchFamily(targetIndex)
                    familyToSwitchTo = null
                }) {
                    Text(FamilySwitcherClarity.switchButtonTitle(target.switcherTitle))
                }
            },
            dismissButton = { TextButton(onClick = { familyToSwitchTo = null }) { Text("Cancel") } },
        )
    }
}

/**
 * "Set up a family" — the iPhone's scan card, worded
 * the same, in the front door and the utility room.
 */
@Composable
private fun SetUpFamilyCard(vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Set up a family", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Scan the code inside a family box to set up a new family.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconPillButton(Icons.Filled.QrCodeScanner, "Scan a code to set up", onClick = { vm.addFamily() }, modifier = Modifier.fillMaxWidth())
    }
}

/** Remote invites on the Front Door: the switch, create form, one-time words, and the waiting card. */
@Composable
private fun RemoteInviteFounderCard(vm: AppViewModel, s: UiState) {
    var role by remember { mutableStateOf(win.tinyweb.wire.EnrollApproval.ROLE_USER) }
    var kind by remember { mutableStateOf(win.tinyweb.wire.EnrollApproval.KIND_RESIDENT) }
    var sponsorHex by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(s.remoteInviteStatus?.inviteId, s.remoteInviteWords) {
        if (s.remoteInviteStatus != null && s.remoteInviteWords == null) {
            while (true) { delay(5_000); vm.refreshRemoteInviteStatus() }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.hideRemoteInviteWords() } }
    fun copyLink(link: String) {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("TinyWeb invite link", link))
    }
    fun shareLink(link: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, link)
        }
        context.startActivity(android.content.Intent.createChooser(intent, "Share invite link"))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Invite someone remotely", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.remoteInviteError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            val status = s.remoteInviteStatus
            val words = s.remoteInviteWords
            val link = s.remoteInviteLink
            if (status != null) {
                if (words != null && link != null) {
                    RemoteInviteWordsCard(words, link, onCopy = { copyLink(link) }, onShare = { shareLink(link) }, onHide = { vm.hideRemoteInviteWords() })
                } else {
                    Text("Waiting for them to join", fontWeight = FontWeight.SemiBold)
                    status.role?.let { Text("Role: ${familyRoleDisplayName(it)}", style = MaterialTheme.typography.bodyMedium) }
                    status.membershipKind?.let {
                        Text("Kind: ${win.tinyweb.wire.RemoteInviteKind.fromWire(it)?.displayName ?: it}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (status.role == "fledgling") status.sponsor?.let {
                        Text("Sponsor: ${vm.memberDisplayName(it)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    status.expiresAt?.let {
                        Text(win.tinyweb.wire.RemoteInvite.expiryText(it, System.currentTimeMillis() / 1000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Wrong-word attempts so far: ${status.failedAttempts} of ${status.failedAttemptsMax}", style = MaterialTheme.typography.bodyMedium)
                    if (link != null) {
                        Text(link, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { copyLink(link) }) { Text("Copy Link") }
                            OutlinedButton(onClick = { shareLink(link) }) { Text("Share") }
                        }
                    }
                    OutlinedButton(onClick = { vm.refreshRemoteInviteStatus() }, enabled = !s.isRemoteInviteBusy, modifier = Modifier.fillMaxWidth()) { Text("Check again") }
                }
                Button(
                    onClick = { vm.cancelRemoteInvite() }, enabled = !s.isRemoteInviteBusy, modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Cancel invite") }
            } else if (words != null && link != null) {
                RemoteInviteWordsCard(words, link, onCopy = { copyLink(link) }, onShare = { shareLink(link) }, onHide = { vm.hideRemoteInviteWords() })
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow remote invites", Modifier.weight(1f))
                    Switch(
                        checked = s.remoteAddEnabled == true,
                        onCheckedChange = { vm.setRemoteAdd(it) },
                        enabled = !s.isRemoteInviteBusy && Capability.CHANGE in s.remoteAddCan,
                    )
                }
                Text(
                    if (s.remoteAddEnabled == true) "Remote invites are on. Someone with the link and the 3 words can join."
                    else "Remote invites are off. Turn this on to invite someone who is not here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.remoteAddEnabled == true) {
                    Text("Who are you inviting?", fontWeight = FontWeight.SemiBold)
                    win.tinyweb.wire.EnrollApproval.offeredRoles.forEach { value ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = role == value, onClick = { role = value }, enabled = !s.isRemoteInviteBusy)
                            Text(familyRoleDisplayName(value))
                        }
                    }
                    win.tinyweb.wire.EnrollApproval.offeredKinds.forEach { value ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = kind == value, onClick = { kind = value }, enabled = !s.isRemoteInviteBusy)
                            Text(membershipKindDisplayName(value))
                        }
                    }
                    if (role == win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                        Text("Sponsor", fontWeight = FontWeight.SemiBold)
                        if (sponsorHex.isEmpty()) Text("Pick a sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        vm.remoteInviteSponsors().forEach { entry ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = sponsorHex.equals(entry.memberHex, ignoreCase = true),
                                    onClick = { sponsorHex = entry.memberHex },
                                    enabled = !s.isRemoteInviteBusy,
                                )
                                Text(vm.memberDisplayName(entry.memberHex))
                            }
                        }
                    }
                    Button(
                        onClick = { vm.createRemoteInvite(role, kind, sponsorHex.ifEmpty { null }) },
                        enabled = !s.isRemoteInviteBusy && win.tinyweb.wire.EnrollApproval.pickError(
                            role, kind, sponsorHex.ifEmpty { null },
                        ) == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Create invite") }
                }
            }
        }
    }
}

@Composable
private fun RemoteInviteWordsCard(words: List<String>, link: String, onCopy: () -> Unit, onShare: () -> Unit, onHide: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tell them these 3 words by voice", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            words.forEach { word ->
                Card { Text(word, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) }
            }
        }
        Text(
            "Tell them by voice, never in the link. The words cannot be shown again after you leave this screen — if lost, cancel and reissue.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
        Text("Send them this link by text:", fontWeight = FontWeight.SemiBold)
        Text(link, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCopy) { Text("Copy Link") }
            OutlinedButton(onClick = onShare) { Text("Share") }
        }
        OutlinedButton(onClick = onHide, modifier = Modifier.fillMaxWidth()) { Text("I have told them — hide words") }
    }
}

/** Joiner card on the pre-enrollment gate: paste a link, type the 3 words, preview, then join. */
@Composable
private fun RemoteJoinCard(vm: AppViewModel, s: UiState) {
    var pastedLink by remember { mutableStateOf("") }
    var word1 by remember { mutableStateOf("") }
    var word2 by remember { mutableStateOf("") }
    var word3 by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val words = listOf(word1, word2, word3)
    val wordsComplete = words.all { it.isNotBlank() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Join with a link", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Paste the invite link you were sent, then type the 3 words you were told by voice.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.remoteJoinLink == null) {
                OutlinedTextField(pastedLink, { pastedLink = it }, label = { Text("Paste the invite link") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { vm.handleRemoteInviteText(pastedLink) },
                    enabled = pastedLink.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) { Text("Use this link") }
            } else {
                Text("Type the 3 words", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(word1, { word1 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(word2, { word2 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(word3, { word3 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                val preview = s.remoteJoinPreview
                if (preview != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("This invite is for:", fontWeight = FontWeight.SemiBold)
                        Text("Role: ${familyRoleDisplayName(preview.role)}", style = MaterialTheme.typography.bodyMedium)
                        Text("Kind: ${win.tinyweb.wire.RemoteInviteKind.fromWire(preview.membershipKind)?.displayName ?: preview.membershipKind}", style = MaterialTheme.typography.bodyMedium)
                        Text("Household: ${preview.householdId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (s.remoteJoinPreviewFailed) {
                    Text("We could not read this invite with those words. You can still try joining — the family box will check the words.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { vm.previewRemoteJoin(words) }, enabled = wordsComplete, modifier = Modifier.fillMaxWidth()) { Text("Check invite") }
                OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { vm.submitRemoteRedeem(words, name) },
                    enabled = !s.busy && wordsComplete && name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) { Text("Join") }
                OutlinedButton(
                    onClick = { vm.clearRemoteJoin(); pastedLink = ""; word1 = ""; word2 = ""; word3 = "" },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start over") }
            }
            s.remoteJoinError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/**
 * The front door: joining lives here, like on the
 * iPhone — your families, setting up another family,
 * and the in-person approval for letting someone in.
 * (It used to hide inside Settings; William, Nov 20,
 * 2026: letting people in belongs at the front door.)
 */
@Composable
private fun FrontDoorScreen(vm: AppViewModel, s: UiState) {
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Front Door") { vm.goHouse() }
        if (vm.isClan()) {
            // A neighborhood is not a family: its door has member families
            // and invites, and none of the family's joining or approval tools.
            NeighborhoodMembersCard(vm, s)
            // One scanned as its own record has no house to go back to.
            if (s.neighborhoodUrl == null) YourFamiliesCard(vm, s)
            return@Column
        }
        YourFamiliesCard(vm, s)
        SetUpFamilyCard(vm)
        if (s.identity?.enrolled == true) InviteSomeoneSection(vm, s)
        if (Capability.INVITE in s.remoteAddCan) RemoteInviteFounderCard(vm, s)
        val representsFamily = Capability.REPRESENT_FAMILY in s.houseCan
        val canFound = representsFamily && !vm.activeFamilyHasNeighborhood()
        if (canFound) FoundNeighborhoodCard(vm, s)
        // One card per neighborhood, each sending as that one.
        vm.neighborhoods().forEach { n ->
            androidx.compose.runtime.key(n.hoodBaseUrl) {
                vm.neighborhoodModel(n.hoodBaseUrl)?.let { hood ->
                    val hoodState by hood.state.collectAsState()
                    if (Capability.APPROVE_FAMILIES in hoodState.neighborhoodCan) {
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { NeighborhoodInvite(hood, hoodState) } }
                    }
                }
            }
        }
        if (representsFamily) {
            FrontDoorInboxCard(vm, s, showsMessages = !canFound)
        }
    }
}

@Composable
private fun FoundingMessages(s: UiState) {
    s.foundingError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    s.foundingNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun FoundNeighborhoodCard(vm: AppViewModel, s: UiState) {
    var name by remember { mutableStateOf("") }
    var familyName by remember { mutableStateOf("") }
    val needsFamilyName = s.householdName.isNullOrBlank()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Start a neighborhood", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Your family becomes the founding family of the new neighborhood.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (needsFamilyName) {
                Text("Your family needs a name first. Give it a name here — we save it to your box, then start the neighborhood.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(familyName, { familyName = it }, label = { Text("Your family name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            OutlinedTextField(name, { name = it }, label = { Text("Neighborhood name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            FoundingMessages(s)
            Button(
                onClick = { vm.foundNeighborhood(name, familyName) },
                enabled = !s.isFoundingBusy && name.isNotBlank() && (!needsFamilyName || familyName.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Found neighborhood") }
        }
    }
}

/** Invites a family into one neighborhood: [vm] is that neighborhood's, at its own door and at the family's. */
@Composable
private fun NeighborhoodInvite(vm: AppViewModel, s: UiState) {
    var target by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val name = s.cachedClanConfig?.neighborhoodName ?: s.families.getOrNull(s.activeFamily)?.displayHouseholdName
        Text(if (name != null) "Invite a family to $name" else "Invite a family", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Enter their box address. That is the only thing we ask for: the invite goes to their Front Door, and their family answers from their own box.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            target, { target = it }, label = { Text("Their box URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
        )
        s.foundingInvite?.let { invite ->
            Text("Share these three words:", fontWeight = FontWeight.SemiBold)
            Text(invite.words.joinToString(" "), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            Text("And this link:", fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(invite.link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, invite.link)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Share invite link"))
            }) { Text("Share link") }
        }
        FoundingMessages(s)
        Button(onClick = { vm.inviteFamilyToNeighborhood(target) }, enabled = !s.isFoundingBusy && target.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Send invite by box address")
        }
    }
}

@Composable
private fun FrontDoorInboxCard(vm: AppViewModel, s: UiState, showsMessages: Boolean) {
    var link by remember { mutableStateOf("") }
    var words by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.loadFrontDoorInbox() }
    val incoming = s.frontDoorInbox?.incoming.orEmpty()
    val outgoing = s.frontDoorInbox?.outgoing.orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Founder inbox", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Pending neighborhood joins for your family.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.frontDoorInboxError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (showsMessages) FoundingMessages(s)
            if (incoming.isEmpty() && outgoing.isEmpty()) Text("No invitations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            incoming.forEach { invite ->
                FrontDoorInviteRow(invite)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.acceptFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text("Accept") }
                    OutlinedButton(onClick = { vm.declineFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text("Decline") }
                }
            }
            if (outgoing.isNotEmpty()) Text("Sent", fontWeight = FontWeight.SemiBold)
            outgoing.forEach { FrontDoorInviteRow(it) }
            OutlinedTextField(link, { link = it }, label = { Text("Received founding invite link") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(words, { words = it }, label = { Text("Three words from the invite") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(onClick = { vm.redeemFoundingInvite(link, words) { link = ""; words = "" } }, enabled = !s.isFoundingBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Add invite to inbox")
            }
        }
    }
}

@Composable
private fun FrontDoorInviteRow(invite: win.tinyweb.wire.FrontDoorInvite) {
    val caption = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Text(invite.neighborhoodName, fontWeight = FontWeight.SemiBold)
        invite.memberFamilies.firstOrNull()?.let { Text("Founding family: ${it.householdName}", style = caption, color = quiet) }
        if (invite.memberFamilies.size > 1) Text("Member families: ${invite.memberFamilies.joinToString(", ") { it.householdName }}", style = caption, color = quiet)
        invite.status?.let { Text("Status: $it", style = caption) }
    }
}

@Composable
private fun NeighborhoodMembersCard(vm: AppViewModel, s: UiState) {
    var askForget by remember { mutableStateOf(false) }
    val founded = Capability.APPROVE_FAMILIES in s.neighborhoodCan
    val me = s.identity?.memberHex()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Member families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.neighborhoodMembersError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.neighborhoodMembersNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (s.neighborhoodMembers.isEmpty()) Text("No families on the member list yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.neighborhoodMembers.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.householdName, fontWeight = FontWeight.SemiBold)
                        Text(row.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (Capability.REMOVE in row.can && row.isCurrent && !row.householdFounderPubkey.equals(me, ignoreCase = true)) {
                        TextButton(onClick = { vm.removeNeighborhoodFamily(row) }, enabled = !s.isFoundingBusy) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (s.neighborhoodMembers.any { it.status == "active" && Capability.WITHDRAW in it.can }) {
                OutlinedButton(onClick = { vm.withdrawFromNeighborhood() }, enabled = !s.isFoundingBusy, modifier = Modifier.fillMaxWidth()) { Text("Withdraw our family") }
            }
            // Always offered, whatever the box says: it needs no answer from it.
            val forget = if (founded) "Dissolve neighborhood" else "Delete this neighborhood from this phone"
            if (s.neighborhoodUrl != null) OutlinedButton(onClick = { askForget = true }, modifier = Modifier.fillMaxWidth()) {
                Text(forget, color = MaterialTheme.colorScheme.error)
            }
            if (askForget) androidx.compose.material3.AlertDialog(
                onDismissRequest = { askForget = false },
                title = { Text(forget) },
                text = { Text("This removes the neighborhood from this phone only. Other families keep their neighborhood, and you can join again if you are invited.") },
                confirmButton = { TextButton(onClick = { askForget = false; vm.forgetNeighborhoodLocally() }) { Text(forget, color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { askForget = false }) { Text("Cancel") } },
            )
            if (founded) { HorizontalDivider(); NeighborhoodInvite(vm, s) }
        }
    }
}

/** Backup key card for the Utility Room (Settings only, BK2): create + save the one encrypted backup file. */
@Composable
private fun BackupKeyCard(vm: AppViewModel, s: UiState) {
    var showCreateSheet by remember { mutableStateOf(false) }
    var showRemoveConfirm by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var saveText by remember { mutableStateOf<String?>(null) }
    val saveLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = saveText
        if (uri != null && text != null) {
            try { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } } catch (e: Exception) { }
        }
    }
    LaunchedEffect(s.activeFamily) { vm.loadBackupKeyStatus() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backup key", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("A backup key lets you come back as yourself on a new phone. It is saved as one backup file, locked with a passphrase you choose.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (backupFileSavePending(s.pendingBackupFileData)) {
                Text("Almost there — save your backup file", fontWeight = FontWeight.SemiBold)
                Text("Your backup key is not safe until its file is saved. Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { saveText = s.pendingBackupFileData; saveLauncher.launch("tinyweb-backup.json") }, modifier = Modifier.fillMaxWidth()) { Text("Save backup file") }
                OutlinedButton(onClick = { vm.confirmBackupFileSaved() }, modifier = Modifier.fillMaxWidth()) { Text("I've saved it") }
                OutlinedButton(onClick = { vm.dismissPendingBackupFile() }, modifier = Modifier.fillMaxWidth()) { Text("Save later") }
            } else if (s.backupKeyStatus?.isRegistered == true) {
                Text("Backup key saved")
                s.backupKeyStatus?.backupPubkey?.let { Text(backupShortPubkey(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                s.backupKeyStatus?.updatedAt?.takeIf { it > 0 }?.let { Text("Saved ${monitoringDate(it)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                OutlinedButton(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Replace backup key") }
                Text("Replacing makes a fresh backup key. Your old backup file stops working — save the new file when asked.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.backupKeyStatus?.can?.contains(Capability.CLEAR) == true) OutlinedButton(onClick = { showRemoveConfirm = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            } else if (s.backupKeyStatus != null) {
                Text("No backup key yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Create a backup key") }
            } else if (s.isBackupKeyBusy) {
                Text("Checking…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Button(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Create a backup key") }
            }
            s.backupKeyError?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { vm.loadBackupKeyStatus() }) { Text("Try again") }
            }
        }
    }
    if (showCreateSheet) CreateBackupSheet(vm, s, onDismiss = { showCreateSheet = false })
    if (showRemoveConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text("Remove your backup key?") },
            text = { Text("Backup files you already saved will stop working. You can make a new backup key any time.") },
            confirmButton = {
                TextButton(onClick = { showRemoveConfirm = false; vm.removeBackupKey() }) { Text("Remove backup key", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showRemoveConfirm = false }) { Text("Cancel") } },
        )
    }
}

/** Create/replace sheet: choose a passphrase, then save the file. Cancel is always available. */
@Composable
private fun CreateBackupSheet(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var saveText by remember { mutableStateOf<String?>(null) }
    val saveLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = saveText
        if (uri != null && text != null) {
            try { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } } catch (e: Exception) { }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (backupFileSavePending(s.pendingBackupFileData)) {
                    Text("Now save your backup file. Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.")
                    Button(onClick = { saveText = s.pendingBackupFileData; saveLauncher.launch("tinyweb-backup.json") }, modifier = Modifier.fillMaxWidth()) { Text("Save backup file") }
                    OutlinedButton(onClick = { vm.confirmBackupFileSaved(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("I've saved it") }
                } else {
                    Text("Lock your backup file", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(passphrase, { passphrase = it }, label = { Text("Passphrase") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    OutlinedTextField(confirmPassphrase, { confirmPassphrase = it }, label = { Text("Passphrase again") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    Text("Pick something you will remember. There is no way to open the file without it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    localError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.backupKeyError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (!backupFileSavePending(s.pendingBackupFileData)) {
                Button(
                    onClick = {
                        localError = null
                        if (passphrase != confirmPassphrase) {
                            localError = "Those passphrases don't match. Type the same one twice."
                        } else {
                            vm.createBackupKey(passphrase)
                        }
                    },
                    enabled = !s.isBackupKeyBusy && passphrase.isNotEmpty(),
                ) { Text("Make my backup key") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Recovery entry on the not-enrolled side, next to scan-to-join. Creation stays in Settings only. */
@Composable
private fun BackupRecoveryCard(vm: AppViewModel, s: UiState) {
    var showRecoverySheet by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Coming back?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("If you saved a backup file on your old phone, you can use it here to come back as yourself on this phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { showRecoverySheet = true }, modifier = Modifier.fillMaxWidth()) { Text("Recover with a backup") }
        }
    }
    if (showRecoverySheet) BackupRecoverySheet(vm, s, onDismiss = { showRecoverySheet = false })
}

/** Pick the backup file, enter its passphrase, recover. A failed attempt leaves the phone unenrolled. */
@Composable
private fun BackupRecoverySheet(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var pickedFileData by remember { mutableStateOf<ByteArray?>(null) }
    var pickedFileName by remember { mutableStateOf<String?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedFileData = try { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null }
            pickedFileName = pickedFileData?.let { uri.lastPathSegment ?: "tinyweb-backup.json" }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recover") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Recover with a backup", fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = { picker.launch(arrayOf("application/json")) }, modifier = Modifier.fillMaxWidth()) { Text(pickedFileName ?: "Pick your backup file") }
                OutlinedTextField(displayName, { displayName = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(passphrase, { passphrase = it }, label = { Text("Backup file passphrase") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Text("This phone will get a fresh device key, blessed by your backup key, so your family box trusts it as you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.backupRecoveryError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (s.isRecoveringWithBackup) Text("Working…")
            }
        },
        confirmButton = {
            Button(
                onClick = { pickedFileData?.let { vm.recoverWithBackup(it, passphrase, displayName) } },
                enabled = !s.isRecoveringWithBackup && pickedFileData != null && passphrase.isNotEmpty() && displayName.trim().isNotEmpty(),
            ) { Text("Recover") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SettingsScreen(vm: AppViewModel, s: UiState) {
    val allApps = listOf("messages", "calendar", "photos", "location", "files")
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Utility Room") { vm.goHouse() }
        YourFamiliesCard(vm, s)
        if (s.identity?.enrolled == true) BoxSyncSection(s)
        if (s.identity?.enrolled == true) LocationSection(vm, s)
        SetUpFamilyCard(vm)
        Text("Household sections (parent-only on the node)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val mayEditHouse = Capability.EDIT in s.houseCan
        if (mayEditHouse) {
            var householdNameDraft by remember(s.householdName) { mutableStateOf(s.householdName ?: "") }
            OutlinedTextField(householdNameDraft, { householdNameDraft = it }, label = { Text("Household name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.setHouseholdName(householdNameDraft) }, modifier = Modifier.fillMaxWidth(), enabled = !s.isFamilyAdminBusy) { Text("Save household name") }
        } else {
            s.householdName?.takeIf { it.isNotBlank() }?.let { Text("Household: $it", style = MaterialTheme.typography.bodyMedium) }
        }
        s.datasetKind?.let { Text("Kind: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val current = s.enabledApps ?: allApps
        allApps.forEach { app ->
            Row(Modifier.fillMaxWidth()) {
                Checkbox(checked = app in current, enabled = mayEditHouse, onCheckedChange = { on ->
                    vm.setEnabledApps(if (on) (current + app).distinct() else current - app)
                })
                Text(app)
            }
        }
        if (!mayEditHouse) {
            Text("Only a household admin may change these.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.identity?.let { Text("You: ${it.displayName} · ${it.memberHex().take(12)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (s.identity?.enrolled == true) BackupKeyCard(vm, s)
        PeoplePermissionsSection(vm, s)
        if (s.identity?.enrolled == true) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your devices", fontWeight = FontWeight.SemiBold)
                    val myDevices = s.householdDevices.firstOrNull { it.memberHex.equals(s.identity?.memberHex() ?: "", ignoreCase = true) }?.devices ?: emptyList()
                    if (myDevices.isEmpty()) {
                        Text("No devices found.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    myDevices.forEach { device ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(device.label.ifBlank { device.devicePubkey.take(12) })
                                if (device.devicePubkey.equals(s.identity?.deviceHex() ?: "", ignoreCase = true)) {
                                    Text("This phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(device.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        IconPillButton(Icons.Filled.DeleteForever, "Reset all families on this phone", onClick = { vm.resetAll() }, modifier = Modifier.fillMaxWidth())
    }
}

private fun monitoringDate(unix: Long): String =
    SimpleDateFormat("d MMM yyyy h:mm a", Locale.getDefault()).format(Date(unix * 1000))

/** People & permissions in the Utility Room: household members, flag badges, person pages. */
@Composable
private fun PeoplePermissionsSection(vm: AppViewModel, s: UiState) {
    LaunchedEffect(s.activeFamily) { vm.loadPeoplePermissions() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("People & permissions", fontWeight = FontWeight.SemiBold)
            s.familyVisibilityError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.familyPermissionsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.rosterPushError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { vm.pushFamilyRoster() }, enabled = !s.isRosterPushing) { Text("Retry") }
            }
            if (Capability.USE in s.monitoringCan) {
                if (s.familyRoles.isEmpty()) {
                    Text("No one is in this household yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                s.familyRoles.forEach { entry ->
                    val manageable = !entry.can.isEmpty
                    Row(
                        Modifier.fillMaxWidth().then(if (manageable) Modifier.clickable { vm.openPerson(entry.memberHex) } else Modifier),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.memberDisplayName(entry.memberHex), fontWeight = FontWeight.SemiBold)
                            Text(familyRoleDisplayName(entry.role), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            familyRoleDetailLines(entry) { vm.memberDisplayName(it) }.forEach { line ->
                                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val deviceCount = s.householdDevices.firstOrNull { it.memberHex.equals(entry.memberHex, ignoreCase = true) }?.devices?.size ?: 0
                            if (deviceCount > 0) {
                                Text(if (deviceCount == 1) "1 device" else "$deviceCount devices", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (Capability.MONITOR in entry.can) {
                            val count = monitoringBadgeCount(s.monitoringFlagCounts, entry.memberHex)
                            if (count > 0) {
                                Text("$count", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White,
                                    modifier = Modifier.background(Color.Red.copy(alpha = 0.85f), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                        if (manageable) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Open ${vm.memberDisplayName(entry.memberHex)}")
                        }
                    }
                }
            } else if (vm.myFamilyRole() == "user") {
                val me = s.identity?.memberHex() ?: ""
                val state = vm.visibilityPresentationFor(me)
                Text("Monitoring", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth()) { Text("Monitored", Modifier.weight(1f)); Text(if (state.monitored) "On" else "Off") }
                Row(Modifier.fillMaxWidth()) { Text("Your visibility level", Modifier.weight(1f)); Text(state.storedLevel.displayName) }
                Row(Modifier.fillMaxWidth()) { Text("Sharing right now", Modifier.weight(1f)); Text(state.liveLevel.displayName) }
                state.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                Text("Your role will appear here once the box answers.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.familyMonitoring?.let { monitoring ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Household monitoring: ${if (monitoring.enabled) "On" else "Off"}", Modifier.weight(1f))
                    Switch(
                        checked = monitoring.enabled,
                        onCheckedChange = { vm.setFamilyMonitoring(it) },
                        enabled = Capability.CHANGE in s.monitoringCan && !s.isChangingFamilyMonitoring,
                    )
                }
                if (Capability.CHANGE !in s.monitoringCan) {
                    Text("Only the founder can change this.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** One member's person page: role picker, A3 Monitored controls, devices and removal. */
@Composable
private fun PersonScreen(vm: AppViewModel, s: UiState) {
    var showRemoveConfirmation by remember { mutableStateOf(false) }
    var pendingRevokeDevice by remember { mutableStateOf<win.tinyweb.wire.NodeDevice?>(null) }
    var pendingFledgling by remember { mutableStateOf(false) }
    val target = s.familyRoles.firstOrNull { it.memberHex.equals(s.monitoringPersonHex, ignoreCase = true) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(vm.memberDisplayName(s.monitoringPersonHex)) { vm.goSettings() }
        if (target == null) {
            Text("This person is no longer in the list.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(vm.memberDisplayName(target.memberHex), fontWeight = FontWeight.SemiBold)
                    Text("Currently: ${familyRoleDisplayName(target.role)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    familyRoleDetailLines(target) { vm.memberDisplayName(it) }.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    s.familyVisibilityError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.familyPermissionsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    val assignable = target.can.assignableRoles
                    if (assignable.isNotEmpty()) {
                        Text("Role", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        assignable.forEach { role ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = target.role == role && !pendingFledgling,
                                    onClick = {
                                        if (role == "fledgling") {
                                            pendingFledgling = true
                                        } else {
                                            pendingFledgling = false
                                            vm.setFamilyRole(target.memberHex, role)
                                        }
                                    },
                                    enabled = !s.isFamilyAdminBusy,
                                )
                                Text(familyRoleDisplayName(role))
                            }
                        }
                        if (pendingFledgling || target.role == "fledgling") {
                            Text("Sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            s.familyRoles.filter { !it.memberHex.equals(target.memberHex, ignoreCase = true) }.forEach { sponsor ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = target.sponsorHex?.equals(sponsor.memberHex, ignoreCase = true) == true,
                                        onClick = {
                                            pendingFledgling = false
                                            vm.setFamilyRole(target.memberHex, "fledgling", sponsor.memberHex)
                                        },
                                        enabled = !s.isFamilyAdminBusy,
                                    )
                                    Text(vm.memberDisplayName(sponsor.memberHex))
                                }
                            }
                            if (target.role != "fledgling") {
                                Text("Pick a sponsor to make ${vm.memberDisplayName(target.memberHex)} a Fledgling.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    val memberDevices = s.householdDevices.firstOrNull { it.memberHex.equals(target.memberHex, ignoreCase = true) }?.devices ?: emptyList()
                    Text("Devices", fontWeight = FontWeight.SemiBold)
                    if (memberDevices.isEmpty()) {
                        Text("No devices found.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    memberDevices.forEach { device ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(device.label.ifBlank { device.devicePubkey.take(12) })
                                if (device.devicePubkey.equals(s.identity?.deviceHex() ?: "", ignoreCase = true)) {
                                    Text("This phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(device.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (Capability.REVOKE_DEVICES in target.can && device.isActive) {
                                TextButton(onClick = { pendingRevokeDevice = device }, enabled = !s.isFamilyAdminBusy) { Text("Revoke device") }
                            }
                        }
                    }
                    pendingRevokeDevice?.let { device ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { pendingRevokeDevice = null },
                            title = { Text("Revoke this device?") },
                            text = { Text("${device.label.ifBlank { device.devicePubkey.take(12) }} will no longer be trusted for ${vm.memberDisplayName(target.memberHex)}. Only the founder can revoke a device.") },
                            confirmButton = {
                                TextButton(onClick = { pendingRevokeDevice = null; vm.revokeDevice(target.memberHex, device) }) { Text("Revoke device") }
                            },
                            dismissButton = { TextButton(onClick = { pendingRevokeDevice = null }) { Text("Cancel") } },
                        )
                    }
                    if (Capability.REVOKE_DEVICES !in target.can && target.role != "founder") {
                        Text("Only the founder can revoke a device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (Capability.REMOVE in target.can) {
                        Button(
                            onClick = { showRemoveConfirmation = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !s.isFamilyAdminBusy,
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) { Text("Remove from household") }
                    }
                    if (showRemoveConfirmation) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showRemoveConfirmation = false },
                            title = { Text("Remove ${vm.memberDisplayName(target.memberHex)} from the household?") },
                            text = { Text("They will no longer be part of this household.") },
                            confirmButton = {
                                TextButton(onClick = { showRemoveConfirmation = false; vm.removeFamilyMember(target.memberHex) }) { Text("Remove from household") }
                            },
                            dismissButton = { TextButton(onClick = { showRemoveConfirmation = false }) { Text("Cancel") } },
                        )
                    }
                    if (Capability.MONITOR in target.can) {
                        val state = vm.visibilityPresentationFor(target.memberHex)
                        Text("Monitoring", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Monitored", Modifier.weight(1f))
                            Switch(checked = state.monitored, onCheckedChange = { vm.setFamilyMonitored(target.memberHex, it) })
                        }
                        Text("Visibility level", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        VisibilityLevel.entries.forEach { level ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = state.storedLevel == level, onClick = { vm.setFamilyVisibilityLevel(target.memberHex, level) })
                                Text(level.displayName)
                            }
                        }
                        Text("Sharing right now: ${state.liveLevel.displayName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        state.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        s.familyVisibilityNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (Capability.MONITOR in target.can) {
                        Button(onClick = { vm.openMonitoringMember(target.memberHex) }, modifier = Modifier.fillMaxWidth()) { Text("Messages") }
                    }
                }
            }
        }
    }
}

/** Monitoring member screen (A2): header, flagged inbox pinned on top, search, conversations. Read-only. */
@Composable
private fun MonitoringMemberScreen(vm: AppViewModel, s: UiState) {
    var query by remember { mutableStateOf("") }
    var showContentsOff by remember { mutableStateOf(false) }
    val level = s.monitoringLevel
    val searchResults = if (monitoringShowsContents(level) && query.isNotBlank()) monitoringSearchResults(query, s.monitoringFeed, s.monitoringTexts) else emptyList()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(s.monitoringMemberName) { vm.backToPerson() }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Messages of ${s.monitoringMemberName}", fontWeight = FontWeight.SemiBold)
                monitoringLevelBanner(level)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        s.monitoringError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.monitoringNotViewable) {
            Card(Modifier.fillMaxWidth()) { Text("Monitoring isn't on for this member", Modifier.padding(12.dp)) }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Flagged", fontWeight = FontWeight.SemiBold)
                    Text("Flags can miss things and flag innocent things — a flag is worth a look, not a verdict.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.monitoringFlags.isEmpty()) Text("Nothing flagged.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    s.monitoringFlags.forEach { flag -> MonitoringFlagRow(vm, s, flag) { showContentsOff = true } }
                }
            }
            if (showContentsOff) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showContentsOff = false },
                    text = { Text("Message contents are off at this level.") },
                    confirmButton = { TextButton(onClick = { showContentsOff = false }) { Text("OK") } },
                )
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Conversations", fontWeight = FontWeight.SemiBold)
                    if (monitoringShowsContents(level)) {
                        OutlinedTextField(query, { query = it }, label = { Text("Search messages") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    }
                    if (query.isNotBlank() && monitoringShowsContents(level)) {
                        searchResults.forEach { record ->
                            Column(Modifier.fillMaxWidth().clickable {
                                vm.openMonitoringThread(record.groupId ?: "", targetRecordId = record.id)
                            }) {
                                Text(s.monitoringTexts[record.id] ?: "", maxLines = 2)
                                Text(monitoringDate(record.timestamp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (searchResults.isEmpty()) Text("No matches.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        MonitoringLogic.sortedConversations(s.monitoringConversations).forEach { conversation ->
                            Row(Modifier.fillMaxWidth().clickable {
                                vm.openMonitoringThread(conversation.groupId)
                            }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(conversation.counterparties.joinToString(", ") { vm.memberDisplayName(it) }, fontWeight = FontWeight.SemiBold)
                                    Text("${conversation.messageCount} messages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (monitoringShowsContents(level)) {
                                        monitoringPreviewFor(conversation.groupId, s.monitoringPreviews)?.let { Text(it, maxLines = 1, style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                                Text(monitoringDate(conversation.lastActivity), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitoringFlagRow(vm: AppViewModel, s: UiState, flag: MonitoringFlag, onContentsOff: () -> Unit) {
    val isFull = monitoringShowsContents(s.monitoringLevel)
    Row(Modifier.fillMaxWidth().clickable {
        val groupId = flag.groupId
        when {
            groupId != null -> vm.openMonitoringThread(groupId, targetMessageId = flag.messageId.stringValue, targetIsJumpable = flag.canJumpToMessage)
            !isFull -> onContentsOff()
            else -> Unit
        }
    }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(flag.categoryDisplayName, fontWeight = FontWeight.SemiBold)
            flag.senderMember?.let { Text(vm.memberDisplayName(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (isFull) monitoringFlagSnippet(flag, s.monitoringFeed, s.monitoringTexts)?.let { Text(it, maxLines = 2, style = MaterialTheme.typography.bodySmall) }
        }
        Text(monitoringDate(flag.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Read-only thread view: no compose box, no reply, no reactions, no edit/delete anywhere. */
@Composable
private fun MonitoringThreadScreen(vm: AppViewModel, s: UiState) {
    LaunchedEffect(s.monitoringHighlightId) {
        if (s.monitoringHighlightId != null) { delay(2500); vm.clearMonitoringHighlight() }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Messages") { vm.backToMonitoringMember() }
        if (!monitoringShowsContents(s.monitoringLevel)) {
            Card(Modifier.fillMaxWidth()) { Text("Message contents are off at this level.", Modifier.padding(12.dp)) }
        } else {
            if (!s.monitoringThreadReachedStart && s.monitoringThreadRecords.isNotEmpty()) {
                OutlinedButton(onClick = { vm.loadMonitoringOlder() }, modifier = Modifier.fillMaxWidth()) { Text("Load older messages") }
            }
            s.monitoringThreadNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.monitoringThreadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.monitoringThreadRecords.forEach { record ->
                val highlighted = s.monitoringHighlightId == record.id
                Column(
                    Modifier.fillMaxWidth().background(if (highlighted) Color.Yellow.copy(alpha = 0.3f) else Color.Transparent).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(vm.memberDisplayName(record.senderMemberPubkey), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                        Text(monitoringDate(record.timestamp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(s.monitoringThreadTexts[record.id] ?: "[could not decrypt]")
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
/** One picked chat attachment, loaded from the system picker (mirrors iOS ChatAttachment). */
private data class ChatPick(
    val data: ByteArray, val mimeType: String, val filename: String, val videoDurationSeconds: Double?,
)

/** Inline chat media for one blob: image, video player, or one of the bench placeholder/removed/failed states with Retry. */
@Composable
private fun ChatMediaBubble(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val blobId = blobIdHex.lowercase()
    val resolution = s.chatMediaByBlob[blobId] ?: ChatMediaResolutionUi(ChatMediaState.PENDING)
    LaunchedEffect(blobId) { vm.resolveChatMedia(blobId) }
    when (resolution.state) {
        ChatMediaState.READY -> {
            if (resolution.kind == "video") {
                val uriString = s.chatMediaVideoUris[blobId]
                if (uriString != null) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val player = remember(blobId) {
                        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
                            setMediaItem(androidx.media3.common.MediaItem.fromUri(uriString))
                            prepare()
                        }
                    }
                    androidx.compose.runtime.DisposableEffect(player) {
                        onDispose { player.release() }
                    }
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx -> androidx.media3.ui.PlayerView(ctx).apply { this.player = player } },
                        modifier = Modifier.size(width = 240.dp, height = 180.dp).clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Text("Media could not be decrypted.", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                val bmp = s.chatMediaImages[blobId]
                if (bmp != null) {
                    Image(
                        bmp.asImageBitmap(), contentDescription = null,
                        modifier = Modifier.widthIn(max = 240.dp).clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Text("Media could not be decrypted.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        ChatMediaState.REMOVED -> Text("Media removed", style = MaterialTheme.typography.bodySmall)
        ChatMediaState.DECRYPT_FAILED -> Text(
            "Media could not be decrypted." + (resolution.errorMessage?.let { " $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
        ChatMediaState.PENDING -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ChatMedia.stateLabel(ChatMediaState.PENDING), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.resolveChatMedia(blobId) }) { Text("Retry") }
        }
    }
}

@Composable
private fun ChatScreen(vm: AppViewModel, s: UiState) {
    var showGroupMembers by remember(s.chatContext) { mutableStateOf(false) }
    var draft by remember(s.chatContext) { mutableStateOf("") }
    // Timestamps: dragging the conversation left reveals the time column.
    var showTimes by remember { mutableStateOf(false) }
    val chatListState = rememberLazyListState()
    var wasAtBottom by remember(s.chatContext) { mutableStateOf(true) }
    var menuFor by remember { mutableStateOf<ChatLine?>(null) }
    // Chat media (direct threads only): one picked attachment rides the composer until sent.
    var chatAttachment by remember(s.chatContext) { mutableStateOf<ChatPick?>(null) }
    val chatContextForCall = androidx.compose.ui.platform.LocalContext.current
    val chatMediaPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            try {
                val data = chatContextForCall.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (data == null || data.isEmpty()) {
                    vm.noteChatAttachmentLoadFailed()
                } else {
                    val mimeType = chatContextForCall.contentResolver.getType(uri) ?: ""
                    val displayName = chatContextForCall.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                    }
                    var duration: Double? = null
                    if (mimeType.startsWith("video/")) {
                        val retriever = android.media.MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(chatContextForCall, uri)
                            duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                                ?.toLongOrNull()?.div(1000.0)
                        } catch (e: Exception) {
                            duration = null
                        } finally {
                            try { retriever.release() } catch (e: Exception) { }
                        }
                    }
                    val fallbackName = if (mimeType.startsWith("video/")) "video.mp4" else "photo.jpg"
                    chatAttachment = ChatPick(data, mimeType, displayName?.takeIf { it.isNotBlank() } ?: fallbackName, duration)
                }
            } catch (e: Exception) {
                vm.noteChatAttachmentLoadFailed()
            }
        }
    }
    var pendingChatCallVideo by remember { mutableStateOf<Boolean?>(null) }
    val chatCallLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val video = pendingChatCallVideo; pendingChatCallVideo = null
        val partner = s.chatPartner
        if (video != null && partner != null && results.values.all { it }) vm.startCall(partner, video)
    }
    fun requestChatCall(video: Boolean) {
        val partner = s.chatPartner ?: return
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(chatContextForCall, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.startCall(partner, video) else { pendingChatCallVideo = video; chatCallLauncher.launch(missing.toTypedArray()) }
    }
    // Chat auto-refresh (William, Nov 20, 2026): while the
    // chat is on screen, reload it every five seconds so new
    // messages just appear - no refresh button needed.
    LaunchedEffect(s.chatContext) {
        while (true) {
            delay(5000)
            vm.pollChat()
        }
    }
    // Follow the newest message (William, Nov 20, 2026):
    // pinned to the bottom, new arrivals keep you there;
    // your own sends always land in view. Scrolled up
    // reading history, you are left alone.
    LaunchedEffect(chatListState) {
        snapshotFlow { chatListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to chatListState.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (total > 0 && last != null) wasAtBottom = last >= total - 2 }
    }
    LaunchedEffect(s.chatLines.size) {
        if (s.chatLines.isNotEmpty() && (wasAtBottom || s.chatLines.last().mine)) {
            chatListState.animateScrollToItem(s.chatLines.lastIndex)
        }
    }
    // When the keyboard opens, imePadding shrinks the list viewport
    // but the scroll offset stays put — pin the tail back in view if
    // you were already at the bottom (William, Nov 20, 2026).
    LaunchedEffect(chatListState, s.chatLines.size) {
        var prevViewportHeight: Int? = null
        snapshotFlow { chatListState.layoutInfo.viewportSize.height }
            .collect { height ->
                if (prevViewportHeight != null && height != prevViewportHeight &&
                    wasAtBottom && s.chatLines.isNotEmpty()
                ) {
                    chatListState.animateScrollToItem(s.chatLines.lastIndex)
                }
                prevViewportHeight = height
            }
    }
    // imePadding: the message box rides on top of the
    // keyboard instead of hiding behind it (William,
    // Nov 20, 2026). Header and composer float as glass
    // over the messages, like the iPhone.
    Box(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            detectHorizontalDragGestures { change, drag ->
                change.consume()
                if (drag < -8) showTimes = true
                if (drag > 8) showTimes = false
            }
        }) {
            LazyColumn(Modifier.fillMaxSize(), state = chatListState, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(top = 76.dp, bottom = 132.dp)) {
                items(s.chatLines, key = { it.id }) { line ->
                    Box(Modifier.fillMaxWidth()) {
                        val extras = LocalTinyWebColors.current
                        val bubbleColor = if (line.mine) extras.ownBubble else extras.theirBubble
                        val bubbleText = if (line.mine) extras.ownBubbleText else extras.theirBubbleText
                        val bubbleSecondary = if (line.mine) Color.White.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (line.mine) Arrangement.End else Arrangement.Start,
                        ) {
                        Surface(
                            modifier = Modifier.widthIn(max = 300.dp).pointerInput(line.id) {
                                detectTapGestures(
                                    onLongPress = { menuFor = line },
                                    onDoubleTap = { vm.setReply(line) },
                                )
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = bubbleColor,
                            contentColor = bubbleText,
                        ) { Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!line.mine) Text(line.senderName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, color = bubbleSecondary)
                                if (showTimes) Text(fmtTime(line.timestamp), style = MaterialTheme.typography.bodySmall, color = bubbleSecondary)
                            }
                            line.replyPreview?.let { Text("↪ $it", style = MaterialTheme.typography.bodySmall, color = if (line.mine) Color.White else MaterialTheme.colorScheme.primary) }
                            line.mediaRefHex?.let { blobHex -> ChatMediaBubble(vm, s, blobHex) }
                            if (line.mediaRefHex != null) {
                                val caption = line.text ?: ""
                                if (caption.isNotEmpty()) Text(caption, color = bubbleText)
                            } else {
                                Text(if (line.undecryptable) "[could not decrypt]" else line.text ?: "", color = bubbleText)
                            }
                            if (line.reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                line.reactions.forEach { b ->
                                    Surface(
                                        onClick = { vm.toggleReaction(line, b.emoji) },
                                        shape = RoundedCornerShape(50),
                                        color = Color.Transparent,
                                        border = BorderStroke(1.dp, bubbleText.copy(alpha = 0.45f)),
                                    ) { Text("${b.emoji} ${b.count}${if (b.mine) " •" else ""}", color = bubbleText, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
                                }
                            }
                        } }
                        }
                        DropdownMenu(expanded = menuFor?.id == line.id, onDismissRequest = { menuFor = null }) {
                            Records.EMOJIS.forEach { e ->
                                DropdownMenuItem(text = { Text(e) }, onClick = { vm.toggleReaction(line, e); menuFor = null })
                            }
                            DropdownMenuItem(text = { Text("↪ Reply") }, onClick = { vm.setReply(line); menuFor = null })
                        }
                    }
                }
            }
        }
        // Floating glass header, mirroring the iPhone:
        // back arrow, the name, and - for a person - the
        // call actions as icons at the top right, the way
        // the iPhone toolbar does it. (William, Nov 20,
        // 2026: the old text call buttons were awful.)
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (s.chatGroup != null) vm.openLivingRoom() else vm.goHouse() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(s.chatTitle, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            val headerGroup = s.chatGroup?.let { g -> s.groups.firstOrNull { it.groupIdHex.equals(g.groupIdHex, ignoreCase = true) } ?: g }
            if (headerGroup != null && groupAllowsMemberManagement(headerGroup, s.bulletin)) {
                TextButton(onClick = { showGroupMembers = true }) {
                    Icon(Icons.Filled.Person, contentDescription = null)
                    Text("${headerGroup.membersHex.size} members")
                }
            }
            if (s.chatPartner != null && vm.canCall) {
                IconButton(onClick = { requestChatCall(false) }) {
                    Icon(Icons.Filled.Call, contentDescription = "Voice call")
                }
                IconButton(onClick = { requestChatCall(true) }) {
                    Icon(Icons.Filled.Videocam, contentDescription = "Video call")
                }
            }
        }
        s.chatGroup?.takeIf { vm.canCall }?.let { g ->
            Column(Modifier.align(Alignment.TopCenter).padding(top = 76.dp).fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(12.dp)) {
                GroupCallSection(vm, s, g)
            }
        }
        // Glass composer: the message box and a round send
        // button, floating over the messages.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            s.replyTo?.let { r ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Replying to ${r.senderName}: ${(r.text ?: "").take(40)}", modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.setReply(null) }) { Icon(Icons.Filled.Close, contentDescription = "Cancel reply") }
                }
            }
            chatAttachment?.let { pick ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pick.filename, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { chatAttachment = null }) { Icon(Icons.Filled.Close, contentDescription = "Remove attachment") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = { chatMediaPicker.launch("*/*") }, enabled = !s.isSendingChatMedia) {
                    Icon(Icons.Filled.Add, contentDescription = "Attach photo or video")
                }
                OutlinedTextField(
                    draft, { draft = it },
                    label = { Text(if (chatAttachment != null) "Add a caption" else "Message") },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp),
                )
                FilledIconButton(
                    onClick = {
                        val pick = chatAttachment
                        if (pick != null) {
                            if (s.chatGroup != null) {
                                vm.sendGroupMedia(pick.data, pick.mimeType, pick.filename, draft, pick.videoDurationSeconds) {
                                    draft = ""; chatAttachment = null
                                }
                            } else {
                                vm.sendDirectMedia(pick.data, pick.mimeType, pick.filename, draft, pick.videoDurationSeconds) {
                                    draft = ""; chatAttachment = null
                                }
                            }
                        } else {
                            val sent = draft
                            vm.sendMessage(sent) { if (draft == sent) draft = "" }
                        }
                    },
                    enabled = !s.busy && !s.isSendingChatMedia && (draft.isNotBlank() || chatAttachment != null),
                    shape = CircleShape,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
        if (showGroupMembers) {
            val group = s.chatGroup?.let { g -> s.groups.firstOrNull { it.groupIdHex.equals(g.groupIdHex, ignoreCase = true) } ?: g }
            if (group != null) GroupMembersDialog(vm, s, group, onDismiss = { showGroupMembers = false })
        }
    }
}

/** Members panel for a group chat (iOS GroupMembersView): roster, add, remove, leave. */
@Composable
private fun GroupMembersDialog(vm: AppViewModel, s: UiState, group: win.tinyweb.wire.NodeGroup, onDismiss: () -> Unit) {
    val live = s.groups.firstOrNull { it.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } ?: group
    val meHex = s.identity?.memberHex()
    var showAdd by remember { mutableStateOf(false) }
    var memberToRemove by remember { mutableStateOf<String?>(null) }
    var showLeave by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Members") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                live.membersHex.forEach { hex ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(vm.memberDisplayName(hex), modifier = Modifier.weight(1f))
                        if (hex.equals(meHex, ignoreCase = true)) {
                            Text("You", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (!live.isBulletin) {
                            TextButton(onClick = { memberToRemove = hex }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                if (live.isBulletin) {
                    // The box keeps the bulletin's members in step with
                    // the family (or roster) and refuses hand edits.
                    Text(
                        if (vm.isClan()) "Everyone in the neighborhood is on this board. It follows the neighborhood's families, so nobody is added or removed by hand."
                        else "Everyone in the family is in this chat. It follows who is in the family, so nobody is added or removed by hand.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    TextButton(onClick = { showAdd = true }) { IconText(Icons.Filled.PersonAdd, "Add people") }
                }
                if (!live.isBulletin && meHex != null && live.membersHex.any { it.equals(meHex, ignoreCase = true) }) {
                    HorizontalDivider()
                    TextButton(onClick = { showLeave = true }) { Text("Leave group", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    if (showAdd) AddGroupMembersDialog(vm, s, live, onDismiss = { showAdd = false })
    memberToRemove?.let { hex ->
        val name = vm.memberDisplayName(hex)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { memberToRemove = null },
            title = { Text("Remove $name from this group? They won't see new messages in it.") },
            confirmButton = {
                Button(onClick = { vm.removeGroupMember(live, hex); memberToRemove = null }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("Cancel") } },
        )
    }
    if (showLeave) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showLeave = false },
            title = { Text("Leave this group? You won't see new messages in it.") },
            confirmButton = {
                Button(onClick = { showLeave = false; onDismiss(); meHex?.let { vm.removeGroupMember(live, it) } }) { Text("Leave group") }
            },
            dismissButton = { TextButton(onClick = { showLeave = false }) { Text("Cancel") } },
        )
    }
}

/** Picker of enrolled family members not yet in the group; tapping one adds them at once. */
@Composable
private fun AddGroupMembersDialog(vm: AppViewModel, s: UiState, group: win.tinyweb.wire.NodeGroup, onDismiss: () -> Unit) {
    val live = s.groups.firstOrNull { it.groupIdHex.equals(group.groupIdHex, ignoreCase = true) } ?: group
    val candidates = groupMemberCandidates(s.members, live)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add people") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (candidates.isEmpty()) Text("No one else to add.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                candidates.forEach { user ->
                    TextButton(onClick = { vm.addGroupMember(live, user.pubkeyHex); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text(user.username) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
