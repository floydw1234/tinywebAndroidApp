package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Capability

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
            vm.watch.addVideo(uri, addTitle, addKind, addShow, addSeason.toIntOrNull() ?: 0, addEpisode.toIntOrNull() ?: 0)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("On the shelf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.watch.loadWatch() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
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
                if (Capability.DELETE in item.can) TextButton(onClick = { vm.watch.deleteWatchItem(item) }, enabled = !s.busy) {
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
                TextButton(onClick = { vm.watch.clearWatchAdd() }) { Text("Dismiss") }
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
                Modifier.fillMaxWidth().clickable { vm.watch.sitOnCouch(); vm.watch.openTvPlayer() },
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
                WatchPickerRow(s, pickerItem, onClick = { showPicker = false; vm.watch.turnOnTv(pickerItem) }, contentColor = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
internal fun LivingRoomScreen(vm: AppViewModel, s: UiState) {
    val apps = s.enabledApps
    fun appOn(name: String) = apps == null || name in apps
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(ClanSpaces.livingRoomTitle(vm.isClan())) { vm.goHouse() }
        // iOS LivingRoomView order: the TV first, then the photo
        // wall, the other groups, and the family bulletin.
        // Watch/TV stays home in this slice (P5 report).
        if (ClanSpaces.showsWatchTv(vm.isClan())) TvCard(vm, s)
        // Private chats belong to the family's own Living Room; the
        // neighborhood Bulletin Board is a group space and lists none.
        if (ClanSpaces.showsDirectChats(vm.isClan()) && appOn("messages") && s.conversations.isNotEmpty()) {
            Text("Direct", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.conversations.sortedByDescending { it.lastMessageTimestamp }.forEach { conv ->
                val partnerHex = Hex.encode(conv.partnerPubkey)
                val name = s.members.firstOrNull { it.pubkeyHex.equals(partnerHex, ignoreCase = true) }?.username
                    ?: partnerHex.take(8) + "…"
                Card(onClick = { vm.chats.openDirectChatByHex(partnerHex) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        val preview = conversationLastMessagePreviewText(conv.lastMessagePreview)
                        Text(
                            preview ?: "Encrypted message · ${fmtTime(conv.lastMessageTimestamp)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val unread = s.badges[partnerHex.lowercase()] ?: 0
                        if (unread > 0) {
                            Text("$unread new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (appOn("photos")) {
            GlassRoomCard(onClick = { vm.photos.openPhotoWall() }, modifier = Modifier.fillMaxWidth()) {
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
            // The group chat is a tile like the photo wall
            // (Dec 22, 2026), not a chat shown on this screen:
            // tapping it opens the one chat surface
            // (ChatsController.openGroupChat -> Screen.CHAT).
            // The tile carries the same unread count the house
            // card shows (s.badges, cleared by openGroupChat).
            GlassRoomCard(onClick = { vm.chats.openGroupChat(b) }, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ClanSpaces.bulletinLabel(vm.isClan(), b.name), fontWeight = FontWeight.SemiBold)
                        Text(if (vm.isClan()) "Everyone in the neighborhood" else "Everyone in the family")
                        val unread = s.badges[b.groupIdHex.lowercase()] ?: 0
                        if (unread > 0) Text("$unread new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // No voice lobby in the living room (William,
            // Nov 20, 2026): the lobby lives in the game
            // room only. The bulletin tile above opens chat.
        } ?: Text(if (vm.isClan()) "No group chat yet. The neighborhood's box sets it up, and it will appear here once it's ready." else "No family chat yet. Your family box sets it up, and it will appear here once it's ready.")
        Text("Other groups", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        s.groups.filter { it.groupIdHex != s.bulletin?.groupIdHex }.forEach { g ->
            Card(onClick = { vm.chats.openGroupChat(g) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                Text(g.name, fontWeight = FontWeight.SemiBold); Text("${g.membersHex.size} members")
                val unread = s.badges[g.groupIdHex.lowercase()] ?: 0
                if (unread > 0) Text("$unread new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                s.groupCallSummaries[g.groupIdHex.lowercase()]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } }
        }
        if (s.groups.isEmpty()) Text("No group conversations yet.")
        if (ClanSpaces.showsWatchTv(vm.isClan())) ShelfList(vm, s)
    }
}
