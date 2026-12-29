package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size

/** Visits: the families in this neighborhood, and who asks to visit yours. */
@Composable
internal fun StreetScreen(vm: AppViewModel, s: UiState) {
    val houses = vm.hood.streetHouses()
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Visits", onBack = { vm.goBack() }) {
            IconButton(onClick = { vm.hood.loadNeighborhoodMembers() }, enabled = !s.busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        }
        s.neighborhoodMembersError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        s.streetVisitNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (s.hostPendingVisits.isNotEmpty()) {
            Text("Asking to visit you", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                "No other families yet. When one joins the neighborhood, it will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // A family is not a page of its own: the neighborhood shares one
            // chat and its photos. Visits come later (Will, Dec 25).
            for (house in houses) {
                // The look of a row that opens something, but only the button answers.
                Column(Modifier.fillMaxWidth().glass(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(14.dp)) {
                    StreetHouseCardContent(house) {
                        android.widget.Toast.makeText(context, SHORT_VISITS_SOON, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

/** What a tap on a family's Visit button says until home visits exist. */
const val SHORT_VISITS_SOON = "Short home visits available soon"

@Composable
private fun StreetHouseCardContent(house: StreetHouse, onVisit: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(house.householdName, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (house.isFounding) {
                    Text("Founding family", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (house.isYours) {
                    Text("Your family", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (house.isVisitable) {
            // Looks greyed out but still answers a tap, to say visits are coming.
            OutlinedButton(onClick = onVisit, modifier = Modifier.alpha(0.45f)) { Text("Visit") }
        }
    }
}
