package win.tinyweb.tinyweb

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import win.tinyweb.tinyweb.ui.theme.LocalTinyWebColors
import win.tinyweb.wire.Records
import win.tinyweb.wire.ChatMedia
import win.tinyweb.wire.ChatMediaState

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
/** One picked chat attachment, loaded from the system picker (mirrors iOS ChatAttachment). */
private data class ChatPick(
    val data: ByteArray, val mimeType: String, val filename: String, val videoDurationSeconds: Double?,
)

/** Inline chat media for one blob: image, video player, or one of the bench placeholder/removed/failed states with Retry. */
@Composable
internal fun ChatMediaBubble(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val blobId = blobIdHex.lowercase()
    val resolution = s.chatMediaByBlob[blobId] ?: ChatMediaResolutionUi(ChatMediaState.PENDING)
    LaunchedEffect(blobId) { vm.chats.resolveChatMedia(blobId) }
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
            TextButton(onClick = { vm.chats.resolveChatMedia(blobId) }) { Text("Retry") }
        }
    }
}

@Composable
internal fun ChatScreen(vm: AppViewModel, s: UiState) {
    var showGroupMembers by remember(s.chatContext) { mutableStateOf(false) }
    var draft by remember(s.chatContext) { mutableStateOf("") }
    // Timestamps: dragging the conversation left reveals the time column.
    var showTimes by remember { mutableStateOf(false) }
    val chatListState = rememberLazyListState()
    // How much of the list the header and the message box cover. They grow with the text.
    var headerHeight by remember { mutableStateOf(0) }
    var composerHeight by remember { mutableStateOf(0) }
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
                    vm.chats.noteChatAttachmentLoadFailed()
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
                vm.chats.noteChatAttachmentLoadFailed()
            }
        }
    }
    var pendingChatCallVideo by remember { mutableStateOf<Boolean?>(null) }
    val chatCallLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val video = pendingChatCallVideo; pendingChatCallVideo = null
        val partner = s.chatPartner
        if (video != null && partner != null && results.values.all { it }) vm.calls.startCall(partner, video)
    }
    fun requestChatCall(video: Boolean) {
        val partner = s.chatPartner ?: return
        val needed = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(chatContextForCall, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) vm.calls.startCall(partner, video) else { pendingChatCallVideo = video; chatCallLauncher.launch(missing.toTypedArray()) }
    }
    // Chat auto-refresh (William, Nov 20, 2026): while the
    // chat is on screen, reload it every five seconds so new
    // messages just appear - no refresh button needed.
    LaunchedEffect(s.chatContext) {
        while (true) {
            delay(5000)
            vm.chats.pollChat()
        }
    }
    // Follow the newest message (William, Nov 20, 2026):
    // pinned to the bottom, new arrivals keep you there;
    // your own sends always land in view. Scrolled up
    // reading history, you are left alone.
    LaunchedEffect(chatListState) {
        snapshotFlow {
            val layout = chatListState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index
            Triple(last != null && last >= layout.totalItemsCount - 2, layout.totalItemsCount, chatListState.isScrollInProgress)
        }.collect { (atBottom, total, moving) ->
            // Only scrolling leaves the bottom. Messages that arrive, or a
            // photo that takes its place, push the end down by themselves.
            if (total > 0) { if (atBottom) wasAtBottom = true else if (moving) wasAtBottom = false }
        }
    }
    // The box's lines plus this phone's texts on their way, with the words beneath.
    val shown = remember(s.chatLines, s.outbox, s.chatContext) { withoutRunsLackingKeys(chatLinesWithOutbox(s.chatLines, s.outbox, s.chatContext)) }
    // Counted without the pages that came on top: those are no new messages.
    val atItsEnd = s.chatLines.size - s.chatLinesOnTop + s.outbox.count { it.context == s.chatContext }
    var countSeen by remember(s.chatContext) { mutableStateOf(0) }
    LaunchedEffect(atItsEnd, headerHeight, composerHeight) {
        val justSent = atItsEnd != countSeen && shown.lastOrNull()?.mine == true
        countSeen = atItsEnd
        if (shown.isNotEmpty() && (wasAtBottom || justSent)) {
            wasAtBottom = true
            withFrameNanos { } // The list has laid the new messages out by then.
            // One new message slides in. A chat that just opened is simply at its end.
            val last = chatListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (last >= shown.lastIndex - 1) chatListState.animateScrollToItem(shown.lastIndex) else chatListState.scrollToItem(shown.lastIndex)
            // To its end, when the newest one is taller than the screen.
            chatListState.scrollBy(Float.MAX_VALUE)
        }
    }
    // Older messages come before the top does. The list keeps the message
    // on top of the screen where it is when others are put above it.
    LaunchedEffect(chatListState, s.chatContext, s.chatOlder, s.chatOlderLoad) {
        if (s.chatOlder.isEmpty() || s.chatOlderLoad != OlderLoad.IDLE) return@LaunchedEffect
        snapshotFlow { chatListState.layoutInfo.totalItemsCount > 0 && chatListState.firstVisibleItemIndex < 20 }
            .collect { nearTop -> if (nearTop) vm.chats.loadOlderMessages() }
    }
    // When the keyboard opens, imePadding shrinks the list viewport
    // but the scroll offset stays put — pin the tail back in view if
    // you were already at the bottom (William, Nov 20, 2026).
    LaunchedEffect(chatListState, shown.size) {
        var prevViewportHeight: Int? = null
        snapshotFlow { chatListState.layoutInfo.viewportSize.height }
            .collect { height ->
                if (prevViewportHeight != null && height != prevViewportHeight &&
                    wasAtBottom && shown.isNotEmpty()
                ) {
                    withFrameNanos { }
                    chatListState.scrollToItem(shown.lastIndex)
                    chatListState.scrollBy(Float.MAX_VALUE)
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
            LazyColumn(Modifier.fillMaxSize(), state = chatListState, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = with(androidx.compose.ui.platform.LocalDensity.current) { PaddingValues(top = headerHeight.toDp() + 12.dp, bottom = composerHeight.toDp() + 12.dp) }) {
                items(shown, key = { it.id }) { line ->
                    if (line.lacksKey) {
                        Text(
                            "Messages that this phone has no key for",
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        return@items
                    }
                    // A column, so the words beneath sit under the bubble.
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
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
                                // A text still on its way can't be reacted or replied to yet.
                                if (line.localId == null) detectTapGestures(
                                    onLongPress = { menuFor = line },
                                    onDoubleTap = { vm.chats.setReply(line) },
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
                                        onClick = { vm.chats.toggleReaction(line, b.emoji) },
                                        shape = RoundedCornerShape(50),
                                        color = Color.Transparent,
                                        border = BorderStroke(1.dp, bubbleText.copy(alpha = 0.45f)),
                                    ) { Text("${b.emoji} ${b.count}${if (b.mine) " •" else ""}", color = bubbleText, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
                                }
                            }
                        } }
                        }
                        line.delivery?.words?.let { words ->
                            val failed = line.delivery == Delivery.NOT_DELIVERED
                            Row(Modifier.fillMaxWidth().padding(top = 2.dp, end = 6.dp), horizontalArrangement = Arrangement.End) {
                                Text(
                                    if (failed) "$words · Tap to try again" else words,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = if (failed) Modifier.clickable { line.localId?.let { vm.chats.retrySend(it) } } else Modifier,
                                )
                            }
                        }
                        DropdownMenu(expanded = menuFor?.id == line.id, onDismissRequest = { menuFor = null }) {
                            Records.EMOJIS.forEach { e ->
                                DropdownMenuItem(text = { Text(e) }, onClick = { vm.chats.toggleReaction(line, e); menuFor = null })
                            }
                            DropdownMenuItem(text = { Text("↪ Reply") }, onClick = { vm.chats.setReply(line); menuFor = null })
                        }
                    }
                }
            }
        }
        // Over the list and not in it, so that nothing moves when it comes or goes.
        if (s.chatOlderLoad != OlderLoad.IDLE && chatListState.firstVisibleItemIndex < 20) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = with(androidx.compose.ui.platform.LocalDensity.current) { headerHeight.toDp() } + 8.dp)) {
                if (s.chatOlderLoad == OlderLoad.FAILED) {
                    Surface(onClick = { vm.chats.loadOlderMessages() }, shape = RoundedCornerShape(50)) {
                        Text("Couldn't load older messages. Try again", modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
        // Floating glass header: back, the name on as many lines as it
        // needs, and for a person the call buttons. The name opens that
        // person's own screen, or who is in the group. At large text the
        // name gets a line of its own.
        val headerGroup = s.chatGroup?.let { g -> s.groups.firstOrNull { it.groupIdHex.equals(g.groupIdHex, ignoreCase = true) } ?: g }
        val showsMembers = headerGroup != null && groupAllowsMemberManagement(headerGroup, s.bulletin)
        val name: @Composable (Modifier) -> Unit = { modifier ->
            val partner = s.chatPartner
            Column(
                modifier.then(
                    when {
                        partner != null && !vm.isClan() -> Modifier.clickable(onClickLabel = "Call them, or see where they are") { vm.openProfile(partner) }
                        showsMembers -> Modifier.clickable(onClickLabel = "Show who is in it") { showGroupMembers = true }
                        else -> Modifier
                    },
                ).padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Text(s.chatTitle, style = MaterialTheme.typography.titleMedium)
                if (headerGroup != null && showsMembers) {
                    Text("${headerGroup.membersHex.size} members", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // A group call note already in this group still shows, as a plain line.
                s.chatGroup?.let { g -> s.groupCallSummaries[g.groupIdHex.lowercase()] }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val largeText = isLargeText()
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { headerHeight = it.height }
                .glass(RoundedCornerShape(28.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.goBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                if (largeText) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) else name(Modifier.weight(1f))
                if (s.chatPartner != null && vm.canCall) {
                    IconButton(onClick = { requestChatCall(false) }) {
                        Icon(Icons.Filled.Call, contentDescription = "Voice call")
                    }
                    IconButton(onClick = { requestChatCall(true) }) {
                        Icon(Icons.Filled.Videocam, contentDescription = "Video call")
                    }
                }
            }
            if (largeText) name(Modifier.fillMaxWidth().padding(start = 6.dp))
        }
        // No group call button in a group chat (Will, Dec 26, 2026): the
        // iPhone's group chat has none, so nobody there could join. Group
        // voice lives in TV & games; one-to-one calls stay above.
        // Glass composer: the message box and a round send
        // button, floating over the messages.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { composerHeight = it.height }.glass(RoundedCornerShape(28.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Whoever else reads this chat, said to both people in it.
            chatReadersNote(s)?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            s.replyTo?.let { r ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Replying to ${r.senderName}: ${(r.text ?: "").take(40)}", modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.chats.setReply(null) }) { Icon(Icons.Filled.Close, contentDescription = "Cancel reply") }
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
                                vm.chats.sendGroupMedia(pick.data, pick.mimeType, pick.filename, draft, pick.videoDurationSeconds) {
                                    draft = ""; chatAttachment = null
                                }
                            } else {
                                vm.chats.sendDirectMedia(pick.data, pick.mimeType, pick.filename, draft, pick.videoDurationSeconds) {
                                    draft = ""; chatAttachment = null
                                }
                            }
                        } else {
                            draft = sendFromComposer(vm, draft)
                        }
                    },
                    enabled = !s.isSendingChatMedia && (draft.isNotBlank() || chatAttachment != null),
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
                Button(onClick = { vm.chats.removeGroupMember(live, hex); memberToRemove = null }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("Cancel") } },
        )
    }
    if (showLeave) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showLeave = false },
            title = { Text("Leave this group? You won't see new messages in it.") },
            confirmButton = {
                Button(onClick = { showLeave = false; onDismiss(); meHex?.let { vm.chats.removeGroupMember(live, it) } }) { Text("Leave group") }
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
                    TextButton(onClick = { vm.chats.addGroupMember(live, user.pubkeyHex); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text(user.username) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The composer's Send for a text: the words go into the chat (and its
 * outbox) and the box empties at once, as on iOS, so a quick second tap
 * finds nothing to send. Returns what the box holds afterwards.
 */
internal fun sendFromComposer(vm: AppViewModel, draft: String): String {
    if (draft.isBlank()) return draft
    vm.chats.sendMessage(draft)
    return ""
}
