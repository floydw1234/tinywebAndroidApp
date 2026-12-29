package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.Capability

/** More: everything that is not a tab of its own. */
@Composable
internal fun MoreScreen(vm: AppViewModel, s: UiState) {
    var showAnnouncement by remember { mutableStateOf(false) }
    val attention = s.attention()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TabTitleRow(AppTab.MORE.title)
        s.houseLoadBanner?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        // It stands on top of Chats, unless the family has that off.
        if (AppTab.CHATS !in s.visibleTabs()) NewsFromTheFamily(vm, s)
        if (s.families.size > 1) FamilyRows(vm, s)
        RoomRow(Icons.Filled.PersonAdd, "Add someone", needsYou = NeedsYou.SOMEONE.takeIf { attention.joinRequests.isNotEmpty() }) { vm.openAddSomeone() }
        if (s.appOn("location")) RoomRow(Icons.Filled.Map, "Map", subtitle = whoIsSharing(s.locations.size)) { vm.location.openFamilyMap(null) }
        if (Capability.POST in s.announcementsCan) RoomRow(Icons.Filled.Campaign, "Announcement") {
            vm.intercom.clearIntercomNotice(); showAnnouncement = true
        }
        val neighborhoods = s.families.getOrNull(s.activeFamily)?.neighborhoods.orEmpty()
        if (neighborhoods.isNotEmpty() || attention.neighborhoods) {
            SectionTitle("Neighbors")
            neighborhoods.forEach { n -> RoomRow(Icons.Filled.Groups, n.displayLabel) { vm.openNeighborhood(n.hoodBaseUrl) } }
            if (attention.neighborhoods) RoomRow(Icons.Filled.Mail, "Neighborhood invites", needsYou = NeedsYou.SOMEONE) { vm.openNeighborhoodList() }
        }
        RoomRow(Icons.Filled.Settings, "Settings") { vm.openSettings() }
    }
    if (showAnnouncement) IntercomDialog(vm, s, onDismiss = { showAnnouncement = false })
}

/** How many people the map shows, in words. */
internal fun whoIsSharing(count: Int): String = when (count) {
    0 -> "Nobody is sharing where they are"
    1 -> "1 person is sharing where they are"
    else -> "$count people are sharing where they are"
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

/** The families on this phone, to switch between. Joining or forgetting one is in Settings. */
@Composable
private fun FamilyRows(vm: AppViewModel, s: UiState) {
    var switchTo by remember { mutableStateOf<Int?>(null) }
    val familiesWithNew by vm.familiesWithNew.collectAsState()
    SectionTitle("Your families")
    s.families.forEachIndexed { i, family ->
        val isShown = i == s.activeFamily
        GlassRoomCard(onClick = { if (!isShown) switchTo = i }, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Home, contentDescription = null)
                TitleWithDot(family.switcherTitle, NeedsYou.NEW_IN_FAMILY.takeIf { family.id in familiesWithNew }, Modifier.weight(1f))
                if (isShown) Icon(Icons.Filled.CheckCircle, contentDescription = FamilySwitcherClarity.currentFamilyLabel, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
    switchTo?.let { SwitchFamilyDialog(vm, s, it) { switchTo = null } }
}
