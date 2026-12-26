package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import win.tinyweb.wire.ChoreRepeat
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.Capability

/**
 * The chore chart on the fridge: every chore with its kid, its
 * repeat and its state in plain words, plus the one right action
 * for whoever is looking. A failed fetch says so here instead of
 * showing an empty chart.
 */
@Composable
internal fun ChoreChartSection(vm: AppViewModel, s: UiState) {
    var showAddChore by remember { mutableStateOf(false) }
    val attention = s.attention()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Chore chart", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (Capability.MANAGE in s.choresCan) {
                    TextButton(onClick = { vm.choreChart.clearChoreNotice(); showAddChore = true }) { IconText(Icons.Filled.Add, "Add a chore") }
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
                        ChoreRow(vm, s, chore, toConfirm = attention.awaitsConfirmation(chore))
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
private fun ChoreRow(vm: AppViewModel, s: UiState, chore: NodeChore, toConfirm: Boolean) {
    val posting = s.chorePostingIds.contains(chore.choreId)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TitleWithDot(chore.title, NeedsYou.CONFIRM.takeIf { toConfirm }, modifier = Modifier.weight(1f))
            if (Capability.MANAGE in s.choresCan) {
                IconButton(onClick = { vm.choreChart.deleteChore(chore) }, enabled = !posting) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${chore.title}")
                }
            }
        }
        // "Sam · to do · every day" — the repeat shows only when the chore actually repeats.
        val detail = buildList {
            add(vm.choreChart.choreKidName(chore))
            add(chore.stateLabel)
            chore.repeatKind.chartLabel?.let { add(it) }
        }.joinToString(" · ")
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (Capability.MARK_DONE in chore.can && chore.state == "open") {
                Button(onClick = { vm.choreChart.markChoreDone(chore) }, enabled = !posting) { Text("Mark done") }
            }
            if (Capability.MANAGE in s.choresCan && chore.state == "awaiting_confirmation") {
                Button(onClick = { vm.choreChart.confirmChore(chore) }, enabled = !posting) { Text("Confirm") }
                OutlinedButton(onClick = { vm.choreChart.reopenChore(chore) }, enabled = !posting) { Text("Send back") }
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
                onClick = { vm.choreChart.createChore(title, kidHex, repeat) { onDismiss() } },
                enabled = title.trim().isNotEmpty() && kidHex.isNotEmpty() && !s.chorePostingIds.contains("new"),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
