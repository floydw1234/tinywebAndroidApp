package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
private fun BoxSyncSection(s: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Box sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        when {
            s.syncStatusError != null -> Text(s.syncStatusError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.syncStatus != null -> {
                val st = s.syncStatus
                Text("This box holds ${st.ownRecords} records and ${st.ownBlobs} photos and files")
                if (st.peers.isEmpty()) {
                    Text("No other boxes yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    st.peers.forEach { peer ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(peer.hostname, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (peer.trusted) "Trusted" else "Not trusted",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            peer.lastRoundUnix?.let { ts ->
                                Text(
                                    "Last sync ${fmtTime(ts)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(win.tinyweb.wire.syncPeerDetailLine(peer))
                        }
                    }
                }
            }
        }
    }
}

/**
 * "Your families", in Settings and while waiting to be let into one. Rows are not tap-to-switch; only the
 * labeled "Switch to …" button runs a switch, after confirmation.
 */
@Composable
internal fun YourFamiliesCard(vm: AppViewModel, s: UiState) {
    var familyToSwitchTo by remember { mutableStateOf<Int?>(null) }
    var familyToForget by remember { mutableStateOf<Int?>(null) }
    val activeFamily = s.families.getOrNull(s.activeFamily)
    val familiesWithNew by vm.familiesWithNew.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        FamilySwitcherClarity.currentFamilyBanner(activeFamily?.switcherTitle)?.let { banner ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                Column {
                    Text(banner, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        FamilySwitcherClarity.bannerCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        s.families.forEachIndexed { i, f ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TitleWithDot(f.switcherTitle, NeedsYou.NEW_IN_FAMILY.takeIf { f.id in familiesWithNew })
                        if (f.displayHouseholdName != null) {
                            Text(f.identity.displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(f.identity.nodeBaseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        f.kindCaption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (i == s.activeFamily && vm.choreChart.iAmHelper()) {
                            Text(HELPER_CAPTION, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(if (f.identity.enrolled) "Enrolled" else "Pending approval", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    when {
                        i == s.activeFamily -> IconText(Icons.Filled.CheckCircle, FamilySwitcherClarity.currentFamilyLabel)
                        FamilySwitcherClarity.isSwitchable(i, s.activeFamily)
                            && FamilySwitcherClarity.showsSwitchControls(s.families.size) -> {
                            OutlinedButton(onClick = { familyToSwitchTo = i }) {
                                Text(FamilySwitcherClarity.switchButtonTitle(f.switcherTitle))
                            }
                        }
                    }
                }
                TextButton(
                    onClick = { familyToForget = i },
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                ) {
                    Text("Forget this family", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    familyToForget?.let { forgetIndex ->
        val target = s.families.getOrNull(forgetIndex)
        if (target != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { familyToForget = null },
                title = { Text("Forget this family?") },
                text = {
                    Text(
                        "This phone will forget its sign-in for ${target.switcherTitle}, and you will need to join again to use it here.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        vm.forgetFamily(forgetIndex)
                        familyToForget = null
                    }) {
                        Text("Forget this family", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { familyToForget = null }) { Text("Cancel") } },
            )
        }
    }
    familyToSwitchTo?.let { SwitchFamilyDialog(vm, s, it) { familyToSwitchTo = null } }
}

/** Asks before another family takes the place of the one on screen. */
@Composable
internal fun SwitchFamilyDialog(vm: AppViewModel, s: UiState, targetIndex: Int, onDone: () -> Unit) {
    val target = s.families.getOrNull(targetIndex) ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { Text(FamilySwitcherClarity.confirmationTitle(target.switcherTitle)) },
        text = {
            Text(
                FamilySwitcherClarity.confirmationMessage(
                    currentName = s.families.getOrNull(s.activeFamily)?.switcherTitle,
                    targetName = target.switcherTitle,
                ),
            )
        },
        confirmButton = {
            Button(onClick = {
                vm.switchFamily(targetIndex)
                onDone()
            }) {
                Text(FamilySwitcherClarity.switchButtonTitle(target.switcherTitle))
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/** Joining another family, or setting up a new one: the iPhone's card, worded the same. */
@Composable
internal fun SetUpFamilyCard(vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Join or set up another family", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Scan the code someone shows you or the one inside a family box, or use an invite link.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconPillButton(Icons.Filled.QrCodeScanner, "Join or set up a family", onClick = { vm.addFamily() }, modifier = Modifier.fillMaxWidth())
    }
}

/** What a family can switch on and off, by the name the box keeps, and what it is called here. */
private val FAMILY_APPS = linkedMapOf(
    "messages" to "Chats", "calendar" to "Calendar", "photos" to "Photos", "location" to "Map", "files" to "Files",
)

@Composable
internal fun SettingsScreen(vm: AppViewModel, s: UiState) {
    val allApps = FAMILY_APPS.keys
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Settings", onBack = { vm.goBack() })
        YourFamiliesCard(vm, s)
        if (s.identity?.enrolled == true) BoxSyncSection(s)
        if (s.identity?.enrolled == true) LocationSection(vm, s)
        SetUpFamilyCard(vm)
        // Starting a neighborhood and answering for the family is for whoever speaks for it.
        if (Capability.REPRESENT_FAMILY in s.houseCan) {
            RoomRow(Icons.Filled.Groups, "Neighborhoods", "Start one with other families, or answer an invite.", NeedsYou.SOMEONE.takeIf { s.attention().neighborhoods }) {
                vm.openNeighborhoodList()
            }
        }
        Text("What this family uses", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val mayEditHouse = Capability.EDIT in s.houseCan
        if (mayEditHouse) {
            var householdNameDraft by remember(s.householdName) { mutableStateOf(s.householdName ?: "") }
            OutlinedTextField(householdNameDraft, { householdNameDraft = it }, label = { Text("Household name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.people.setHouseholdName(householdNameDraft) }, modifier = Modifier.fillMaxWidth(), enabled = !s.isFamilyAdminBusy) { Text("Save household name") }
        } else {
            s.householdName?.takeIf { it.isNotBlank() }?.let { Text("Household: $it", style = MaterialTheme.typography.bodyMedium) }
        }
        s.datasetKind?.let { Text("Kind: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val current = s.enabledApps ?: allApps.toList()
        allApps.forEach { app ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = app in current, enabled = mayEditHouse, onCheckedChange = { on ->
                    vm.setEnabledApps(if (on) (current + app).distinct() else current - app)
                })
                Text(FAMILY_APPS.getValue(app), modifier = Modifier.weight(1f))
            }
        }
        if (!mayEditHouse) {
            Text("Only a parent may change these.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.identity?.let { Text("You: ${it.displayName} · ${it.memberHex().take(12)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (s.identity?.enrolled == true) BackupKeyCard(vm, s)
        if (s.identity?.enrolled == true) WebSigninCard(vm, s)
        if (s.identity?.enrolled == true) BoxAddressCard(vm, s)
        PeoplePermissionsSection(vm, s)
        if (s.identity?.enrolled == true) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your devices", fontWeight = FontWeight.SemiBold)
                    val myDevices = s.householdDevices.firstOrNull { it.memberHex.equals(s.identity?.memberHex() ?: "", ignoreCase = true) }?.devices ?: emptyList()
                    if (myDevices.isEmpty()) {
                        Text("No devices found.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    myDevices.forEach { device ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(device.label.ifBlank { device.devicePubkey.take(12) })
                                if (device.devicePubkey.equals(s.identity?.deviceHex() ?: "", ignoreCase = true)) {
                                    Text("This phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(device.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        IconPillButton(Icons.Filled.DeleteForever, "Reset all families on this phone", onClick = { vm.resetAll() }, modifier = Modifier.fillMaxWidth())
    }
}
