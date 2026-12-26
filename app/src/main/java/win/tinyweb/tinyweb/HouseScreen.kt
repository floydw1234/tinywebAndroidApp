package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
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
import win.tinyweb.wire.Capability

@Composable
internal fun HouseScreen(vm: AppViewModel, s: UiState) {
    val apps = s.enabledApps
    fun appOn(name: String) = apps == null || name in apps
    var showIntercom by remember { mutableStateOf(false) }
    val attention = s.attention()
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (s.neighborhoodUrl != null) IconButton(onClick = { vm.leaveNeighborhood() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to your house")
            }
            Text(
                s.families.getOrNull(s.activeFamily)?.switcherTitle.takeIf { s.neighborhoodUrl != null } ?: ClanSpaces.houseTitle(vm.isClan()),
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
            )
            if (Capability.POST in s.announcementsCan) {
                TextButton(onClick = { vm.intercom.clearIntercomNotice(); showIntercom = true }) { IconText(Icons.Filled.Campaign, "Intercom") }
            }
            IconButton(onClick = { vm.loadHouse() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        s.houseLoadBanner?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.identity?.let { Text("Welcome, ${it.displayName}") }
        if (vm.choreChart.iAmHelper()) {
            Text(HELPER_HOUSE_CAPTION, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.announcementsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        // Re-checked every half minute, so a message leaves when its time is up while House stays open.
        val bannerNow by androidx.compose.runtime.produceState(nowSeconds()) {
            while (true) { kotlinx.coroutines.delay(30_000); value = nowSeconds() }
        }
        vm.intercom.houseAnnouncementBanner(bannerNow)?.let { banner ->
            AnnouncementBanner(vm, banner)
        }
        if (!vm.choreChart.iAmHelper()) {
        if (ClanSpaces.showsBedrooms(vm.isClan())) {
        Text("Bedrooms", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(bedroomsForViewer(s.members, s.identity?.memberHex(), vm.choreChart.iAmHelper()), key = { it.pubkeyHex }) { m ->
                val badge = s.badges[m.pubkeyHex.lowercase()] ?: 0
                GlassRoomCard(onClick = { vm.enterBedroom(m) }) {
                    // The iPhone's bedroom tiles: a door
                    // icon over the name.
                    Icon(Icons.Filled.DoorFront, contentDescription = null, modifier = Modifier.size(28.dp).align(Alignment.CenterHorizontally))
                    Text(m.username, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                    Text("Door", modifier = Modifier.align(Alignment.CenterHorizontally))
                    if (badge > 0) Text("$badge new", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
        }
        }
        if (appOn("messages")) GlassRoomCard(onClick = { vm.openLivingRoom() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: sofa icon, "Family
            // bulletin", chevron.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Weekend, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(ClanSpaces.livingRoomTitle(vm.isClan()), fontWeight = FontWeight.SemiBold)
                    Text(if (vm.isClan()) "Shared with the whole neighborhood" else "Family bulletin")
                    val b = s.bulletin?.let { s.badges[it.groupIdHex.lowercase()] } ?: 0
                    if (b > 0) Text("$b new in bulletin", color = MaterialTheme.colorScheme.primary)
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (appOn("calendar")) GlassRoomCard(onClick = { vm.openKitchen() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: refrigerator icon,
            // "Calendar on the fridge", chevron.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Kitchen, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    TitleWithDot(if (vm.isClan()) "Events" else "Kitchen", NeedsYou.KITCHEN.takeIf { attention.kitchen })
                    Text(if (vm.isClan()) "Neighborhood calendar" else "Calendar on the fridge")
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (ClanSpaces.showsGames(vm.isClan())) GlassRoomCard(onClick = { vm.games.openRoom() }, modifier = Modifier.fillMaxWidth()) {
            // The iPhone's card: game controller icon and
            // its dynamic subtitle, word for word.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.SportsEsports, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    TitleWithDot("Game Room", NeedsYou.GAME_ROOM.takeIf { attention.gameRoom })
                    val lobby = s.lobbyOccupants.takeIf { it.isNotEmpty() }
                    val open = s.games.count { !it.finished }
                    Text(if (lobby != null) "Voice lobby is live" else if (open > 0) "$open game${if (open == 1) "" else "s"} on the table" else "Checkers at the table")
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (vm.isClan()) {
            GlassRoomCard(onClick = { vm.hood.openStreet() }, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Street", fontWeight = FontWeight.SemiBold)
                        Text("Step out — every family a house")
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Read-only: who is in the neighborhood. Management
            // (invite, remove, withdraw) lives at the
            // Front Door, below.
            NeighborhoodMemberListCard(vm, s)
        }
        val neighborhoods = s.families.getOrNull(s.activeFamily)?.neighborhoods.orEmpty()
        if (!vm.isClan() && neighborhoods.isNotEmpty()) {
            val only = neighborhoods.singleOrNull()
            RoomRow(
                Icons.Filled.Home, only?.displayLabel ?: "Neighborhoods", "Your block — members, bulletin, events",
            ) { if (only != null) vm.openNeighborhood(only.hoodBaseUrl) else vm.openNeighborhoodList() }
        }
        if (vm.isClan()) RoomRow(Icons.Filled.DoorFront, "Front Door", "Invites and membership", NeedsYou.FRONT_DOOR.takeIf { attention.frontDoor }) { vm.openFrontDoor() }
        // The bottom row of the house, like the
        // iPhone's: the front door (letting people in
        // lives there) and the utility room (settings).
        // A neighborhood has its own front door above, and no utility room.
        if (ClanSpaces.showsUtilityRoom(vm.isClan())) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassRoomCard(onClick = { vm.openFrontDoor() }, modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.DoorFront, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column { TitleWithDot("Front Door", NeedsYou.FRONT_DOOR.takeIf { attention.frontDoor }); Text("Let someone in") }
                }
            }
            GlassRoomCard(onClick = { vm.openSettings() }, modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Handyman, contentDescription = null, modifier = Modifier.size(28.dp))
                    Column { Text("Utility Room", fontWeight = FontWeight.SemiBold); Text("Settings") }
                }
            }
        }
    }
    if (showIntercom) IntercomDialog(vm, s, onDismiss = { showIntercom = false })
}
