package win.tinyweb.tinyweb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import win.tinyweb.wire.Records
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { TinyWebApp() } } }
    }
}

private fun fmtTime(ts: Long): String = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ts * 1000))
private fun fmtEvent(ts: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(Date(ts * 1000))

@Composable
fun TinyWebApp(vm: AppViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("TinyWeb", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (s.identity?.enrolled == true && s.screen != Screen.SETTINGS) TextButton(onClick = { vm.openSettings() }) { Text("Settings") }
        }
        s.error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }
        s.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        s.configRefusal?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.configWarning && s.identity?.enrolled == true) Text("Could not load household config — showing all sections.", color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(10.dp))
        when (s.screen) {
            Screen.FIRST_RUN, Screen.ADD_FAMILY -> FirstRunScreen(vm, s)
            Screen.PENDING -> PendingScreen(vm, s)
            Screen.HOUSE -> HouseScreen(vm, s)
            Screen.LIVING_ROOM -> LivingRoomScreen(vm, s)
            Screen.KITCHEN -> KitchenScreen(vm, s)
            Screen.BEDROOM -> BedroomScreen(vm, s)
            Screen.CHAT -> ChatScreen(vm, s)
            Screen.SETTINGS -> SettingsScreen(vm, s)
        }
    }
}

@Composable
private fun FirstRunScreen(vm: AppViewModel, s: UiState) {
    var name by remember { mutableStateOf("") }
    var nodeUrl by remember(s.nodeUrl) { mutableStateOf(s.nodeUrl) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (s.screen == Screen.ADD_FAMILY) "Add another family" else "Set up this phone", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(nodeUrl, { nodeUrl = it }, label = { Text("Family node URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(onClick = { vm.setNodeUrl(nodeUrl); vm.setupFounder(name) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Set up as founder (new family)") }
        OutlinedButton(onClick = { vm.setNodeUrl(nodeUrl); vm.beginJoin(name) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Join an existing family") }
        if (s.screen == Screen.ADD_FAMILY) OutlinedButton(onClick = { vm.goHouse() }, modifier = Modifier.fillMaxWidth()) { Text("Back") }
        if (s.busy) Text("Working…")
    }
}

@Composable
private fun PendingScreen(vm: AppViewModel, s: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Waiting for approval", style = MaterialTheme.typography.titleLarge)
        Text("A parent member approves this phone in person, with a Bluetooth presence proof (join flow completes in Settings on their phone).")
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) {
            Text("Pairing code", style = MaterialTheme.typography.labelMedium)
            Text(s.pairingCode ?: "", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        } }
        s.enrollmentStatus?.let { Text("Status: $it") }
        Button(onClick = { vm.pollEnrollment() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Check approval status") }
        if (s.families.size > 1) OutlinedButton(onClick = { vm.openSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Switch family") }
    }
}

@Composable
private fun HouseScreen(vm: AppViewModel, s: UiState) {
    val apps = s.enabledApps
    fun appOn(name: String) = apps == null || name in apps
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("House", style = MaterialTheme.typography.titleLarge)
        s.identity?.let { Text("Welcome, ${it.displayName}") }
        Text("Bedrooms", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.members, key = { it.pubkeyHex }) { m ->
                val mine = m.pubkeyHex.equals(s.identity?.memberHex(), true)
                val badge = s.badges[m.pubkeyHex.lowercase()] ?: 0
                Card(onClick = { vm.enterBedroom(m) }) { Column(Modifier.padding(14.dp)) {
                    Text(if (mine) "${m.username} (You)" else m.username, fontWeight = FontWeight.SemiBold)
                    Text(if (mine) "Your door" else "Door")
                    if (badge > 0) Text("$badge new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                } }
            }
        }
        if (appOn("messages")) Card(onClick = { vm.openLivingRoom() }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
            Text("Living Room", fontWeight = FontWeight.SemiBold); Text("Family bulletin and group chats")
            val b = s.bulletin?.let { s.badges[it.groupIdHex.lowercase()] } ?: 0
            if (b > 0) Text("$b new in bulletin", color = MaterialTheme.colorScheme.primary)
        } }
        if (appOn("calendar")) Card(onClick = { vm.openKitchen() }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
            Text("Kitchen", fontWeight = FontWeight.SemiBold); Text("Family calendar")
        } }
        Button(onClick = { vm.loadHouse() }, enabled = !s.busy) { Text("Refresh") }
    }
}

@Composable
private fun LivingRoomScreen(vm: AppViewModel, s: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.goHouse() }) { Text("House") }
            Text("Living Room", style = MaterialTheme.typography.titleLarge)
        }
        s.bulletin?.let { b ->
            Card(onClick = { vm.openGroupChat(b) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text("📋 Family bulletin — ${b.name}", fontWeight = FontWeight.SemiBold); Text("Everyone in the family")
            } }
        } ?: Text("No bulletin yet — it is created once a second member joins.")
        Text("Groups", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.groups.filter { it.groupIdHex != s.bulletin?.groupIdHex }, key = { it.groupIdHex }) { g ->
                Card(onClick = { vm.openGroupChat(g) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                    Text(g.name, fontWeight = FontWeight.SemiBold); Text("${g.membersHex.size} members")
                } }
            }
        }
        if (s.groups.isEmpty()) Text("No group conversations yet.")
    }
}

@Composable
private fun BedroomScreen(vm: AppViewModel, s: UiState) {
    val m = s.bedroomMember ?: return
    val mine = m.pubkeyHex.equals(s.identity?.memberHex(), true)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.goHouse() }) { Text("House") }
            Text(m.username, style = MaterialTheme.typography.titleLarge)
        }
        Text(if (mine) "This is your room." else "${m.username}'s room")
        Text(m.pubkeyHex.take(16) + "…", style = MaterialTheme.typography.bodySmall)
        if (!mine) Button(onClick = { vm.openDirectChat(m) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Message ${m.username}") }
        else Text("Open the Living Room bulletin or message someone from their door.")
    }
}

@Composable
private fun KitchenScreen(vm: AppViewModel, s: UiState) {
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.goHouse() }) { Text("House") }
            Text("Kitchen — Family calendar", style = MaterialTheme.typography.titleLarge)
            Button(onClick = { vm.loadEvents() }, enabled = !s.busy) { Text("Refresh") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.events, key = { it.eventIdHex }) { e -> Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text(e.title, fontWeight = FontWeight.SemiBold); Text("${fmtEvent(e.startUnix)} → ${fmtEvent(e.endUnix)}")
            } } }
        }
        if (s.events.isEmpty()) Text("No events yet.")
        Text("New event", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(start, { start = it }, label = { Text("Start (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(end, { end = it }, label = { Text("End (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(onClick = {
            try { vm.createEvent(title, fmt.parse(start.trim())!!.time / 1000, fmt.parse(end.trim())!!.time / 1000); title = "" }
            catch (e: Exception) { /* VM/parse error surfaces via form; keep simple */ }
        }, enabled = !s.busy && title.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Create event") }
    }
}

@Composable
private fun SettingsScreen(vm: AppViewModel, s: UiState) {
    val allApps = listOf("messages", "calendar", "photos", "location", "files")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.goHouse() }) { Text("House") }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        Text("Families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        s.families.forEachIndexed { i, f ->
            Card(onClick = { vm.switchFamily(i) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("${f.identity.displayName}${if (i == s.activeFamily) " — active" else ""}", fontWeight = FontWeight.SemiBold)
                Text(f.identity.nodeBaseUrl, style = MaterialTheme.typography.bodySmall)
                Text(if (f.identity.enrolled) "Enrolled" else "Pending approval", style = MaterialTheme.typography.bodySmall)
            } }
        }
        OutlinedButton(onClick = { vm.addFamily() }, modifier = Modifier.fillMaxWidth()) { Text("Add another family") }
        Text("Household sections (parent-only on the node)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val current = s.enabledApps ?: allApps
        allApps.forEach { app ->
            Row(Modifier.fillMaxWidth()) {
                Checkbox(checked = app in current, onCheckedChange = { on ->
                    vm.setEnabledApps(if (on) (current + app).distinct() else current - app)
                })
                Text(app)
            }
        }
        s.identity?.let { Text("You: ${it.displayName} · ${it.memberHex().take(12)}…", style = MaterialTheme.typography.bodySmall) }
        OutlinedButton(onClick = { vm.resetAll() }, modifier = Modifier.fillMaxWidth()) { Text("Reset all families on this phone") }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatScreen(vm: AppViewModel, s: UiState) {
    var draft by remember(s.chatContext) { mutableStateOf("") }
    // Timestamps: dragging the conversation left reveals the time column.
    var showTimes by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<ChatLine?>(null) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (s.chatGroup != null) vm.openLivingRoom() else vm.goHouse() }) { Text("Back") }
            Text(s.chatTitle, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 6.dp))
            Button(onClick = { vm.loadChat() }, enabled = !s.busy) { Text("Refresh") }
        }
        Text("Oldest at top · drag left to ${if (showTimes) "hide" else "show"} times · long-press a message for reactions/reply", style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
            detectHorizontalDragGestures { change, drag ->
                change.consume()
                if (drag < -8) showTimes = true
                if (drag > 8) showTimes = false
            }
        }) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(s.chatLines, key = { it.id }) { line ->
                    Box {
                        Card(Modifier.fillMaxWidth().pointerInput(line.id) {
                            detectTapGestures(
                                onLongPress = { menuFor = line },
                                onDoubleTap = { vm.setReply(line) },
                            )
                        }) { Column(Modifier.padding(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(line.senderName, fontWeight = FontWeight.SemiBold)
                                if (showTimes) Text(fmtTime(line.timestamp), style = MaterialTheme.typography.bodySmall)
                            }
                            line.replyPreview?.let { Text("↪ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                            Text(if (line.undecryptable) "[could not decrypt]" else line.text ?: "")
                            if (line.reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                line.reactions.forEach { b ->
                                    TextButton(onClick = { vm.toggleReaction(line, b.emoji) }) { Text("${b.emoji} ${b.count}${if (b.mine) " •" else ""}") }
                                }
                            }
                        } }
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
        s.replyTo?.let { r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Replying to ${r.senderName}: ${(r.text ?: "").take(40)}")
                TextButton(onClick = { vm.setReply(null) }) { Text("Cancel") }
            }
        }
        OutlinedTextField(draft, { draft = it }, label = { Text("Message") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.sendMessage(draft); draft = "" }, enabled = !s.busy && draft.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Send") }
    }
}
