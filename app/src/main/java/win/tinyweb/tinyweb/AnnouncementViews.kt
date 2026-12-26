package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** House intercom banner: the newest announcement until dismissed. */
@Composable
internal fun AnnouncementBanner(vm: AppViewModel, announcement: win.tinyweb.wire.NodeAnnouncement) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(vm.intercom.announcementAuthorName(announcement), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(announcement.text, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { vm.intercom.dismissHouseAnnouncement(announcement) }) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss announcement")
            }
        }
    }
}

/** The poster's choices, shortest first; 1 day is picked to start with. */
internal val INTERCOM_SHOW_FOR: List<Pair<Long, String>> = listOf(
    win.tinyweb.wire.Announcements.FOUR_HOURS to "4 hours",
    win.tinyweb.wire.Announcements.ONE_DAY to "1 day",
    win.tinyweb.wire.Announcements.ONE_WEEK to "1 week",
)

/** Parent-only composer for a house-wide announcement. */
@Composable
internal fun IntercomDialog(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    var showFor by remember { mutableStateOf(win.tinyweb.wire.Announcements.DEFAULT_SHOW_FOR_SECONDS) }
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
                Text("Shows for", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    INTERCOM_SHOW_FOR.forEach { (seconds, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = showFor == seconds,
                            onClick = { showFor = seconds },
                            label = { Text(label) },
                        )
                    }
                }
                s.intercomNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.intercom.postAnnouncement(draft, showFor) { onDismiss() } },
                enabled = draft.trim().isNotEmpty(),
            ) { Text("Announce") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
