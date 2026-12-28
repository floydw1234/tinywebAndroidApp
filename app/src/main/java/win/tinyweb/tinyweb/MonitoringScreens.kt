package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import win.tinyweb.wire.MonitoringFlag
import win.tinyweb.wire.MonitoringLogic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun monitoringDate(unix: Long): String =
    SimpleDateFormat("d MMM yyyy h:mm a", Locale.getDefault()).format(Date(unix * 1000))

/** Monitoring member screen (A2): header, flagged inbox pinned on top, search, conversations. Read-only. */
@Composable
internal fun MonitoringMemberScreen(vm: AppViewModel, s: UiState) {
    var query by remember { mutableStateOf("") }
    var showContentsOff by remember { mutableStateOf(false) }
    val level = s.monitoringLevel
    val searchResults = if (monitoringShowsContents(level) && query.isNotBlank()) monitoringSearchResults(query, s.monitoringFeed, s.monitoringTexts) else emptyList()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(s.monitoringMemberName) { vm.monitoring.backToPerson() }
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
                                record.chat?.let { vm.monitoring.openMonitoringThread(it, targetRecordId = record.id) }
                            }) {
                                Text(s.monitoringTexts[record.id] ?: "", maxLines = 2)
                                Text(monitoringDate(record.timestamp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (searchResults.isEmpty()) Text("No matches.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        s.monitoringChats.forEach { row ->
                            Row(Modifier.fillMaxWidth().clickable {
                                vm.monitoring.openMonitoringThread(row.chat)
                            }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(monitoringChatTitle(row, s.members), fontWeight = FontWeight.SemiBold)
                                    Text("${row.messageCount} messages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (monitoringShowsContents(level)) {
                                        s.monitoringPreviews[row.chat]?.let { Text(it, maxLines = 1, style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                                Text(monitoringDate(row.lastActivity), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        val chat = MonitoringLogic.chatFor(flag, s.monitoringFeed)
        when {
            chat != null -> vm.monitoring.openMonitoringThread(chat, targetMessageId = flag.messageId.stringValue, targetIsJumpable = flag.canJumpToMessage)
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
internal fun MonitoringThreadScreen(vm: AppViewModel, s: UiState) {
    LaunchedEffect(s.monitoringHighlightId) {
        if (s.monitoringHighlightId != null) { delay(2500); vm.monitoring.clearMonitoringHighlight() }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Messages") { vm.monitoring.backToMonitoringMember() }
        if (!monitoringShowsContents(s.monitoringLevel)) {
            Card(Modifier.fillMaxWidth()) { Text("Message contents are off at this level.", Modifier.padding(12.dp)) }
        } else {
            if (!s.monitoringThreadReachedStart && s.monitoringThreadRecords.isNotEmpty()) {
                OutlinedButton(onClick = { vm.monitoring.loadMonitoringOlder() }, modifier = Modifier.fillMaxWidth()) { Text("Load older messages") }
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
                    s.monitoringThreadMedia[record.id]?.let { ChatMediaBubble(vm, s, it) }
                    val text = s.monitoringThreadTexts[record.id]
                    when {
                        text == null -> Text(monitoringUnopenedNote(s.monitoringThreadChat, s.members), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        text.isNotEmpty() -> Text(text)
                    }
                }
            }
        }
    }
}
