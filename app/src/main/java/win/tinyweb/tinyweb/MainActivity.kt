package win.tinyweb.tinyweb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import win.tinyweb.tinyweb.ui.theme.TinyWebTheme
import win.tinyweb.wire.CallPhase

class MainActivity : ComponentActivity() {
    private val phone: PhoneModel by lazy { androidx.lifecycle.ViewModelProvider(this)[PhoneViewModel::class.java].phone }

    /** Back from another app: what this person may do could have changed meanwhile. */
    override fun onRestart() {
        super.onRestart()
        phone.refreshPermissions()
    }

    override fun onStart() { super.onStart(); phone.screenShown() }

    override fun onStop() { phone.screenHidden(); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app itself stays behind the lock screen. Only a call shows
        // over it, on its own screen: [IncomingCallActivity].
        // The list of recent apps shows no chat, map or invite words.
        // Screenshots a person takes still work.
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        setContent {
            TinyWebTheme {
                // Root inset: no screen (first-run, waiting, the tabs, players,
                // call overlay) draws under the status bar. The surface
                // background still fills the inset area; only content is held below it.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) { TinyWebApp(phone) }
                }
            }
        }
        handleWakeIntent(intent)
        handleNoticeIntent(intent)
        handleRemoteIntent(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // In front: the open family's dots reload now and stay fresh
                // on a light timer; in the back nothing checks.
                phone.appInFront()
                try {
                    phone.current.collect { Notices.onScreen(applicationContext, it.familyId) }
                } finally {
                    Notices.offScreen()
                    phone.appInBack()
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
        handleNoticeIntent(intent)
        handleRemoteIntent(intent)
    }

    /** A tapped notification opens the family it came from, where there is something new. */
    private fun handleNoticeIntent(intent: android.content.Intent?) {
        val familyId = intent?.getStringExtra(Notices.EXTRA_FAMILY_ID) ?: return
        intent.removeExtra(Notices.EXTRA_FAMILY_ID)
        phone.switchFamily(familyId)
        phone.current.value.takeIf { it.familyId == familyId }?.showWhatIsNew()
    }

    /**
     * A tapped invite link (https://<box>/join#<invite>, tinyweb://join?…, or
     * an old #/remote/ link) opens the join screen with it filled in, in
     * whatever state the app was. The link is taken once, so turning the
     * phone does not open it again over what was typed.
     */
    private fun handleRemoteIntent(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_VIEW) return
        val raw = intent.dataString ?: return
        intent.data = null
        phone.current.value.joining.openInviteLink(raw)
    }

    /** K24: a call wake's full-screen intent hands its call id to the call engine paths. */
    private fun handleWakeIntent(intent: android.content.Intent?) {
        val callIdHex = intent?.getStringExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID) ?: return
        intent.removeExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID)
        phone.handleCallWake(callIdHex, intent.getStringExtra(CallWakeNotifier.EXTRA_WAKE_FAMILY_ID))
    }
}

/** The app: whichever family the phone has on screen, each with its own screen state. */
@Composable
fun TinyWebApp(phone: PhoneModel) {
    val vm by phone.current.collectAsState()
    // K24: notifications need POST_NOTIFICATIONS on Android 13+;
    // requested once, in the same launcher style as the other permissions.
    val notifContext = androidx.compose.ui.platform.LocalContext.current
    val notifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { /* Refused stays refused: calls still ring in-app while TinyWeb is open. */ }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        CallWakeNotifier.ensureChannel(notifContext)
        Notices.ensureChannel(notifContext)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(notifContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // A neighborhood takes the place of its family's tabs until it is left.
    val neighborhood by vm.openNeighborhood.collectAsState()
    val shown = neighborhood ?: vm
    androidx.compose.runtime.key(shown) { FamilyApp(shown) }
    // The family's own calls still ring over its neighborhood.
    if (neighborhood != null) androidx.compose.runtime.key(vm) { OffScreenCall(vm) }
    // A call in a family that is not on screen covers the one that is.
    val calling by phone.callModel.collectAsState()
    calling?.takeIf { it !== vm }?.let { other -> androidx.compose.runtime.key(other) { OffScreenCall(other) } }
    val tellsParentsReadChats by phone.tellsParentsReadChats.collectAsState()
    if (tellsParentsReadChats) androidx.compose.material3.AlertDialog(
        onDismissRequest = { }, // OK is how it goes, not a stray tap.
        title = { Text("You're in") },
        text = { Text(win.tinyweb.wire.ChatReaders.ON_JOINING) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { phone.toldParentsReadChats() }) { Text("OK") } },
    )
}

@Composable
private fun FamilyApp(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    // System back goes up one level (see Navigation.kt); only at the
    // first tab / untouched first-run is it left to the system to exit.
    // A live call overlay swallows it so a call is never hung up by back.
    androidx.activity.compose.BackHandler(enabled = backActionFor(s) != BackAction.Exit) { vm.goBack() }
    // Glass pass (William, Nov 20, 2026): the app sits on
    // the same soft gradient as the iPhone, every screen
    // draws into one shared backdrop, and the chrome
    // floats as glass over it.
    val hazeState = rememberHazeState()
    CompositionLocalProvider(LocalHazeState provides hazeState) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).background(appGradient())) {
    val storeFatalMessage = s.storeFatalMessage
    val tab = if (storeFatalMessage == null) s.shownTab() else null
    Column(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxWidth().weight(1f).hazeSource(hazeState).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (tab == null) 16.dp else 0.dp)) {
        // No banner (William, Nov 20, 2026): the app's name
        // does not need to sit at the top of every screen.
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        s.configRefusal?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.configWarning && s.identity?.enrolled == true) Text("Could not load your family's settings, so everything is shown.", color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(10.dp))
        // shim-familystore-fatal-visible: an unreadable on-disk family
        // store blocks the whole app: no first-run, tab, or other
        // screen is reachable on an assumed-empty store.
        if (storeFatalMessage != null) {
            StoreFatalScreen(vm, storeFatalMessage)
        } else when (s.shownScreen()) {
            Screen.FIRST_RUN, Screen.ADD_FAMILY -> FirstRunScreen(vm, s)
            Screen.PENDING -> PendingScreen(vm, s)
            Screen.SCAN_ENTRY -> ScannerScreen(vm)
            Screen.CHATS -> ChatsScreen(vm, s)
            Screen.PHOTO_WALL -> PhotoWallScreen(vm, s)
            Screen.CALENDAR -> CalendarScreen(vm, s)
            Screen.GAMES -> GameRoomScreen(vm, s)
            Screen.MORE -> MoreScreen(vm, s)
            Screen.CHAT -> ChatScreen(vm, s)
            Screen.PROFILE -> ProfileScreen(vm, s)
            Screen.PHOTO_DETAIL -> PhotoDetailScreen(vm, s)
            Screen.GAME_MATCH -> GameMatchScreen(vm, s)
            Screen.TROPHY_SHELF -> TrophyShelfDetailScreen(vm, s)
            Screen.TV_PLAYER -> TvPlayerScreen(vm, s)
            Screen.ADD_SOMEONE -> AddSomeoneScreen(vm, s)
            Screen.FAMILY_MAP -> FamilyMapScreen(vm, s)
            Screen.SETTINGS -> SettingsScreen(vm, s)
            Screen.PERSON -> PersonScreen(vm, s)
            Screen.MONITORING_MEMBER -> MonitoringMemberScreen(vm, s)
            Screen.MONITORING_THREAD -> MonitoringThreadScreen(vm, s)
            Screen.NEIGHBORHOODS -> NeighborhoodsScreen(vm, s)
            Screen.NEIGHBORHOOD_HOME -> NeighborhoodHomeScreen(vm, s)
            Screen.MEMBER_FAMILIES -> MemberFamiliesScreen(vm, s)
            Screen.STREET -> StreetScreen(vm, s)
        }
    }
    if (tab != null) {
        val attention = s.attention()
        TabBar(s.visibleTabs(), tab, badge = { s.badge(it, attention) }, onPick = { vm.show(it) })
    }
    }
    if (s.storeFatalMessage == null && s.call.phase != CallPhase.IDLE) CallOverlay(vm, s)
    // The voice lobby never takes over the screen (iPhone parity):
    // only a real group call opens the full-screen call surface.
    if (showsGroupCallOverlay(s)) GroupCallOverlay(vm, s)
    if (s.storeFatalMessage == null) s.voiceNoteOffer?.let { VoiceNoteOfferDialog(vm, s, it) }
    // Enrolled name step as a sheet over whichever screen the user is on
    // (Settings / Add someone / Add Family); unenrolled scans stay full-screen.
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
