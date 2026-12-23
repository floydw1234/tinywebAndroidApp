package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size

/** Pick a neighborhood when the family belongs to more than one. */
@Composable
internal fun NeighborhoodsScreen(vm: AppViewModel) {
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Neighborhoods") { vm.goHouse() }
        vm.neighborhoods().forEach { n ->
            RoomRow(Icons.Filled.Home, n.displayLabel, n.hoodBaseUrl) { vm.openNeighborhood(n.hoodBaseUrl) }
        }
    }
}

@Composable
internal fun StreetScreen(vm: AppViewModel, s: UiState) {
    val houses = vm.hood.streetHouses()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.goHouse() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(vm.hood.neighborhoodName() ?: "Street", style = MaterialTheme.typography.titleLarge)
            }
            IconButton(onClick = { vm.hood.loadNeighborhoodMembers() }, enabled = !s.busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        }
        s.neighborhoodMembersError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.streetVisitNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (s.hostPendingVisits.isNotEmpty()) {
            Text("Knocks at your door", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for (visit in s.hostPendingVisits) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val guestHouse = houses.firstOrNull {
                            it.householdFounderPubkey.equals(visit.visitorHouseholdFounderPubkey, ignoreCase = true)
                        }
                        Text(
                            guestHouse?.householdName ?: win.tinyweb.wire.Neighborhood.UNKNOWN_FAMILY,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("Waiting for you to let them in.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.hood.admitHostVisit(visit) },
                                enabled = !s.streetVisitBusy,
                            ) { Text("Admit") }
                            OutlinedButton(
                                onClick = { vm.hood.denyHostVisit(visit) },
                                enabled = !s.streetVisitBusy,
                            ) { Text("Decline") }
                        }
                    }
                }
            }
        }
        if (houses.isEmpty()) {
            Text(
                "No houses on this street yet. When another family joins the neighborhood, their house will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            for (house in houses) {
                if (house.isVisitable) {
                    GlassRoomCard(onClick = { vm.hood.openStreetHouse(house.householdFounderPubkey) }, modifier = Modifier.fillMaxWidth()) {
                        StreetHouseCardContent(house, visitable = true)
                    }
                } else {
                    GlassRoomCard(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        StreetHouseCardContent(house, visitable = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun StreetHouseCardContent(house: StreetHouse, visitable: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(house.householdName, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (house.isFounding) {
                    Text("Founding family", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (house.isYours) {
                    Text("Your house", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (visitable) {
            Text("Knock", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StreetHouseScreen(vm: AppViewModel, s: UiState) {
    val house = vm.hood.streetHouse(s.streetFounderHex)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(house?.householdName ?: "House") { vm.hood.openStreet() }
        when {
            house == null -> Text(
                "This family is no longer on this street. Pull to refresh on the Street.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            !house.isVisitable -> {
                StreetHouseHeader(house)
                Text(
                    "This is your house. It is not a place you visit from the Street.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                StreetHouseHeader(house)
                s.streetVisitError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (s.streetVisitBusy) {
                    Text("Knocking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val status = s.streetVisit?.status
                val knock = when (status) {
                    "pending" -> "Knock sent — waiting for the host family to let you in."
                    else -> "You knocked and are visiting the ${house.householdName} house."
                }
                // Not everyone on a visit may post on the board, so this only says what it is.
                val body = "$knock The whole street shares one Bulletin Board, and this house has no separate chat or photos."
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GlassRoomCard(onClick = { vm.openStreetBulletinBoard() }, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.Weekend, contentDescription = null, modifier = Modifier.size(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Bulletin Board", fontWeight = FontWeight.SemiBold)
                            Text("The whole neighborhood's shared board", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun StreetHouseHeader(house: StreetHouse) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
            Text(house.householdName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (house.isFounding) {
            Text("Founding family", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (house.isYours) {
            Text("Your house", fontWeight = FontWeight.Bold)
        }
    }
}
