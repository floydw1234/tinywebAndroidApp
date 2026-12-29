package win.tinyweb.tinyweb

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import win.tinyweb.wire.NodeUser

/** Chats: the family chat, the other groups and every person, one full-width row each. */
@Composable
internal fun ChatsScreen(vm: AppViewModel, s: UiState) {
    var showNewMessage by remember { mutableStateOf(false) }
    val people = s.people()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TabTitleRow(AppTab.CHATS.title) {
            if (people.isNotEmpty()) IconButton(onClick = { showNewMessage = true }) {
                Icon(Icons.Filled.Edit, contentDescription = "New message")
            }
            IconButton(onClick = { vm.loadHouse() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        s.houseLoadBanner?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        NewsFromTheFamily(vm, s)
        if (vm.choreChart.iAmHelper()) Text(HELPER_CAPTION, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.chatRows().forEach { row ->
            ChatRowView(row, missedCall = row.kind == ChatRow.Kind.PERSON && row.key in s.missedCalls, callNote = s.groupCallSummaries[row.key]) { vm.chats.open(row) }
            HorizontalDivider(Modifier.padding(start = 60.dp))
        }
        if (s.bulletin == null && !s.busy) Text(
            "Your family box sets up the family chat. It will appear here once the box has it ready.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp),
        )
        PictureRow({ ChatCircle(Icons.Filled.Add, MaterialTheme.colorScheme.secondary) }, onClick = { vm.openAddSomeone() }) {
            Text("Add someone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
    if (showNewMessage) NewMessageDialog(vm, people, onDismiss = { showNewMessage = false })
}

/** The family's announcement, where people look first. */
@Composable
internal fun NewsFromTheFamily(vm: AppViewModel, s: UiState) {
    s.announcementsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    // Re-checked every half minute, so a message leaves when its time is up while the screen stays open.
    val bannerNow by produceState(nowSeconds()) {
        while (true) { delay(30_000); value = nowSeconds() }
    }
    vm.intercom.houseAnnouncementBanner(bannerNow)?.let { banner ->
        AnnouncementBanner(vm, banner)
    }
}

/**
 * One chat in the list. The name takes as many lines as it needs and is
 * never cut. At large text everything stands under one another, so the
 * words get the whole width, and the time is left out.
 */
@Composable
internal fun ChatRowView(row: ChatRow, missedCall: Boolean = false, callNote: String? = null, onClick: () -> Unit) {
    val circle: @Composable () -> Unit = {
        when (row.kind) {
            ChatRow.Kind.PERSON -> ChatCircle(row.name, row.key)
            ChatRow.Kind.FAMILY_CHAT -> ChatCircle(Icons.Filled.Groups, MaterialTheme.colorScheme.primary)
            ChatRow.Kind.GROUP -> ChatCircle(Icons.Filled.Group, Color(0xFF5C6BC0))
        }
    }
    if (isLargeText()) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                circle()
                CountBadge(row.unread)
            }
            ChatRowWords(row, missedCall, callNote)
        }
        return
    }
    val context = LocalContext.current
    PictureRow(circle, onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) { ChatRowWords(row, missedCall, callNote) }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                row.timestamp?.let {
                    Text(
                        ChatList.whenWords(it, nowSeconds()) { time -> android.text.format.DateFormat.getTimeFormat(context).format(time) },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, softWrap = false,
                    )
                }
                CountBadge(row.unread)
            }
        }
    }
}

@Composable
private fun ChatRowWords(row: ChatRow, missedCall: Boolean, callNote: String?) {
    Text(row.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (missedCall) {
        Text("Missed call", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    } else row.preview?.let {
        Text(
            it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (row.unread > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    callNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** A row that opens something: a round picture, and the words beside it. */
@Composable
private fun PictureRow(picture: @Composable () -> Unit, onClick: () -> Unit, words: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        picture()
        Box(Modifier.weight(1f)) { words() }
    }
}

private val circleColors = listOf(Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFEF6C00), Color(0xFFD81B60), Color(0xFF8E24AA), Color(0xFF00897B))

/** A round picture for a chat: the person's first letter, always in the same color for the same person. */
@Composable
internal fun ChatCircle(name: String, key: String, size: Dp = 48.dp) {
    Circle(circleColors[key.sumOf { it.code } % circleColors.size], size) {
        val letter = name.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase() }
        Text(letter, color = Color.White, fontWeight = FontWeight.Bold, fontSize = fixedTextSize(size * 0.45f), lineHeight = fixedTextSize(size * 0.6f))
    }
}

/** A round picture for a chat: a symbol. */
@Composable
internal fun ChatCircle(symbol: ImageVector, color: Color, size: Dp = 48.dp) {
    Circle(color, size) { Icon(symbol, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f)) }
}

@Composable
private fun Circle(color: Color, size: Dp, inside: @Composable () -> Unit) {
    // The name beside it says who it is.
    Box(Modifier.size(size).background(color, CircleShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) { inside() }
}

/** Who a new message is for. One person opens the chat with them; more than one makes a group. */
@Composable
private fun NewMessageDialog(vm: AppViewModel, people: List<NodeUser>, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf(emptyList<String>()) }
    var name by remember { mutableStateOf("") }
    var making by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val suggested = ChatList.groupName(people.filter { it.pubkeyHex in picked }.map { it.username })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New message") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (picked.size > 1) OutlinedTextField(
                    name, { name = it }, label = { Text("Name of the group") }, placeholder = { Text(suggested) }, modifier = Modifier.fillMaxWidth(),
                )
                Text("Who is it for? Pick more than one to make a group.")
                people.forEach { person ->
                    val isPicked = person.pubkeyHex in picked
                    Row(
                        Modifier.fillMaxWidth().toggleable(isPicked, role = Role.Checkbox) {
                            picked = if (isPicked) picked - person.pubkeyHex else picked + person.pubkeyHex
                        }.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChatCircle(person.username, person.pubkeyHex.lowercase(), size = 36.dp)
                        Text(person.username, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Checkbox(checked = isPicked, onCheckedChange = null)
                    }
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = picked.isNotEmpty() && !making, onClick = {
                if (picked.size == 1) {
                    onDismiss()
                    vm.chats.openDirectChatByHex(picked.single())
                } else {
                    making = true; problem = null
                    vm.chats.createGroup(name.trim().ifEmpty { suggested }, picked, made = onDismiss, failed = { problem = it; making = false })
                }
            }) { Text(if (picked.size > 1) "Make group" else "Next") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
