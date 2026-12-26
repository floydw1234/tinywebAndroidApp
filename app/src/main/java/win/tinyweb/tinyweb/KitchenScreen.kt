package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import win.tinyweb.wire.NodeClient
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
internal fun KitchenScreen(vm: AppViewModel, s: UiState) {
    var detailEvent by remember { mutableStateOf<NodeClient.EventRow?>(null) }
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var dateProblem by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    // Bug 5 (Dec 25): the keyboard covered the event form. The app draws
    // edge to edge (target SDK 36), so the window no longer shrinks for
    // the keyboard: this screen makes room itself (imePadding) and scrolls
    // as one column, so the field being typed in is brought into view.
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { vm.goHouse() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(ClanSpaces.kitchenTitle(vm.isClan()), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.calendar.loadEvents(); if (!vm.isClan()) vm.choreChart.loadChores() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (ClanSpaces.showsFamilyMap(vm.isClan())) Card(onClick = { vm.location.openFamilyMap(null) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
            Text("🗺 Family map", fontWeight = FontWeight.SemiBold)
            Text(when (s.locations.size) {
                0 -> "Nobody is sharing their location right now."
                1 -> "1 person is sharing their location."
                else -> "${s.locations.size} people are sharing their location."
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
        if (ClanSpaces.showsChores(vm.isClan())) ChoreChartSection(vm, s)
        val attention = s.attention()
        s.events.forEach { e ->
            key(e.eventIdHex) {
                Card(onClick = { detailEvent = e }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    TitleWithDot(e.title, NeedsYou.ANSWER.takeIf { attention.awaitsAnswer(e) })
                    Text("${fmtEvent(e.startUnix)} → ${fmtEvent(e.endUnix)}")
                    if (e.location.isNotEmpty()) Text(e.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EventRsvpSection(vm, s, e)
                } }
            }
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
                vm.calendar.createEvent(sent, from, to) { if (title == sent) title = "" }
            }
        }, enabled = !s.busy && title.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Add, "Create event") }
    }
}
