package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import win.tinyweb.wire.NodeClient
import java.text.SimpleDateFormat
import java.util.Locale

/** Calendar: the family's events and its chores. In a neighborhood, its events. */
@Composable
internal fun CalendarScreen(vm: AppViewModel, s: UiState) {
    var showsChores by remember { mutableStateOf(false) }
    // The app draws edge to edge, so the window doesn't shrink for the
    // keyboard: this screen makes room itself (imePadding) and scrolls as
    // one column, so the field being typed in is brought into view (Dec 25).
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val refresh: @Composable RowScope.() -> Unit = {
            IconButton(onClick = { vm.calendar.loadEvents(); if (!vm.isClan()) vm.choreChart.loadChores() }, enabled = !s.busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        }
        if (vm.isClan()) BackTitleRow("Events", onBack = { vm.goBack() }, actions = refresh) else TabTitleRow(AppTab.CALENDAR.title, refresh)
        if (ClanSpaces.showsChores(vm.isClan())) {
            val waiting = s.attention().choresToConfirm.size
            TabRow(selectedTabIndex = if (showsChores) 1 else 0, containerColor = Color.Transparent) {
                Tab(selected = !showsChores, onClick = { showsChores = false }, text = { Text("Events") })
                Tab(selected = showsChores, onClick = { showsChores = true }, text = { Text(if (waiting > 0) "Chores ($waiting)" else "Chores") })
            }
        }
        if (showsChores && ClanSpaces.showsChores(vm.isClan())) ChoreChartSection(vm, s) else Events(vm, s)
    }
}

@Composable
private fun Events(vm: AppViewModel, s: UiState) {
    var detailEvent by remember { mutableStateOf<NodeClient.EventRow?>(null) }
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var dateProblem by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
