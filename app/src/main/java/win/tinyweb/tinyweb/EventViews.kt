package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeEventRsvp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The title/start/end fields shared by the New event form and the Edit event form. */
@Composable
internal fun EventFormFields(
    title: String, onTitleChange: (String) -> Unit,
    start: String, onStartChange: (String) -> Unit,
    end: String, onEndChange: (String) -> Unit,
) {
    OutlinedTextField(title, onTitleChange, label = { Text("Title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(start, onStartChange, label = { Text("Start (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(end, onEndChange, label = { Text("End (yyyy-MM-dd HH:mm)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

/** One event in full: fields plus the RSVP section; Edit/Delete for the creator only. */
@Composable
internal fun EventDetailDialog(vm: AppViewModel, s: UiState, event: NodeClient.EventRow, onDismiss: () -> Unit) {
    val live = s.events.firstOrNull { it.eventIdHex.equals(event.eventIdHex, ignoreCase = true) } ?: event
    val creator = vm.calendar.isMyEvent(live)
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
                Button(onClick = { showDelete = false; onDismiss(); vm.calendar.deleteEvent(live) }) { Text("Delete") }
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
            // The dialog's form scrolls and makes room for the keyboard too (bug 5).
            Column(Modifier.imePadding().verticalScroll(rememberScrollState())) {
                EventFormFields(title, { title = it }, start, { start = it }, end, { end = it })
                if (tried) s.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { tried = true; vm.calendar.updateEvent(event, title, parsedStart!!, parsedEnd!!) { onDismiss() } },
                enabled = !s.busy && title.isNotBlank() && parsedStart != null && parsedEnd != null && parsedEnd >= parsedStart,
            ) { Text("Save") }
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
internal fun EventRsvpSection(vm: AppViewModel, s: UiState, event: NodeClient.EventRow) {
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
            RsvpAnswerButton("Going", EventRsvps.GOING_STATUS, myStatus, posting) { vm.calendar.postRsvp(event.eventIdHex, it) }
            RsvpAnswerButton("Not going", EventRsvps.NOT_GOING_STATUS, myStatus, posting) { vm.calendar.postRsvp(event.eventIdHex, it) }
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
