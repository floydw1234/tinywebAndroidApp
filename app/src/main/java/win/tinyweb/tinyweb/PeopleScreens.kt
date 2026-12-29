package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import win.tinyweb.wire.Capability
import win.tinyweb.wire.FamilyVisibilityPresentation
import win.tinyweb.wire.VisibilityLevel

/** People & permissions in the Utility Room: household members, flag badges, person pages. */
@Composable
internal fun PeoplePermissionsSection(vm: AppViewModel, s: UiState) {
    LaunchedEffect(s.activeFamily) { vm.people.loadPeoplePermissions() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("People & permissions", fontWeight = FontWeight.SemiBold)
            s.familyVisibilityError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.familyPermissionsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (Capability.USE in s.monitoringCan) {
                if (s.familyRoles.isEmpty()) {
                    Text("No one is in this household yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                s.familyRoles.forEach { entry ->
                    val manageable = !entry.can.isEmpty
                    Row(
                        Modifier.fillMaxWidth().then(if (manageable) Modifier.clickable { vm.people.openPerson(entry.memberHex) } else Modifier),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.memberDisplayName(entry.memberHex), fontWeight = FontWeight.SemiBold)
                            Text(familyRoleDisplayName(entry.role), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            familyRoleDetailLines(entry) { vm.memberDisplayName(it) }.forEach { line ->
                                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val deviceCount = s.householdDevices.firstOrNull { it.memberHex.equals(entry.memberHex, ignoreCase = true) }?.devices?.size ?: 0
                            if (deviceCount > 0) {
                                Text(if (deviceCount == 1) "1 device" else "$deviceCount devices", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (Capability.MONITOR in entry.can) {
                            val count = monitoringBadgeCount(s.monitoringFlagCounts, entry.memberHex)
                            if (count > 0) {
                                Text("$count", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White,
                                    modifier = Modifier.background(Color.Red.copy(alpha = 0.85f), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                        if (manageable) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Open ${vm.memberDisplayName(entry.memberHex)}")
                        }
                    }
                }
            } else if (vm.myFamilyRole() == "user") {
                val me = s.identity?.memberHex() ?: ""
                val state = vm.visibilityPresentationFor(me)
                Text("Monitoring", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth()) { Text("Monitored", Modifier.weight(1f)); Text(if (state.monitored) "On" else "Off") }
                Row(Modifier.fillMaxWidth()) { Text("Your visibility level", Modifier.weight(1f)); Text(state.storedLevel.displayName) }
                Row(Modifier.fillMaxWidth()) { Text("Sharing right now", Modifier.weight(1f)); Text(state.liveLevel.displayName) }
                state.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (state.liveLevel == VisibilityLevel.FULL) Text(FamilyVisibilityPresentation.fullForKidNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Your role will appear here once the box answers.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.familyMonitoring?.let { monitoring ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Household monitoring: ${if (monitoring.enabled) "On" else "Off"}", Modifier.weight(1f))
                    Switch(
                        checked = monitoring.enabled,
                        onCheckedChange = { vm.people.setFamilyMonitoring(it) },
                        enabled = Capability.CHANGE in s.monitoringCan && !s.isChangingFamilyMonitoring,
                    )
                }
                if (Capability.CHANGE !in s.monitoringCan) {
                    Text("Only the founder can change this.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** One member's person page: role picker, A3 Monitored controls, devices and removal. */
@Composable
internal fun PersonScreen(vm: AppViewModel, s: UiState) {
    var showRemoveConfirmation by remember { mutableStateOf(false) }
    var pendingRevokeDevice by remember { mutableStateOf<win.tinyweb.wire.NodeDevice?>(null) }
    var pendingFledgling by remember { mutableStateOf(false) }
    val target = s.familyRoles.firstOrNull { it.memberHex.equals(s.monitoringPersonHex, ignoreCase = true) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow(vm.memberDisplayName(s.monitoringPersonHex), onBack = { vm.goBack() })
        if (target == null) {
            Text("This person is no longer in the list.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(vm.memberDisplayName(target.memberHex), fontWeight = FontWeight.SemiBold)
                    Text("Currently: ${familyRoleDisplayName(target.role)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    familyRoleDetailLines(target) { vm.memberDisplayName(it) }.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    s.familyVisibilityError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.familyPermissionsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    val assignable = target.can.assignableRoles
                    if (assignable.isNotEmpty()) {
                        Text("Role", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        assignable.forEach { role ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = target.role == role && !pendingFledgling,
                                    onClick = {
                                        if (role == "fledgling") {
                                            pendingFledgling = true
                                        } else {
                                            pendingFledgling = false
                                            vm.people.setFamilyRole(target.memberHex, role)
                                        }
                                    },
                                    enabled = !s.isFamilyAdminBusy,
                                )
                                Text(familyRoleDisplayName(role))
                            }
                        }
                        if (pendingFledgling || target.role == "fledgling") {
                            Text("Sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            s.familyRoles.filter { !it.memberHex.equals(target.memberHex, ignoreCase = true) }.forEach { sponsor ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = target.sponsorHex?.equals(sponsor.memberHex, ignoreCase = true) == true,
                                        onClick = {
                                            pendingFledgling = false
                                            vm.people.setFamilyRole(target.memberHex, "fledgling", sponsor.memberHex)
                                        },
                                        enabled = !s.isFamilyAdminBusy,
                                    )
                                    Text(vm.memberDisplayName(sponsor.memberHex))
                                }
                            }
                            if (target.role != "fledgling") {
                                Text("Pick a sponsor to make ${vm.memberDisplayName(target.memberHex)} a Fledgling.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    val memberDevices = s.householdDevices.firstOrNull { it.memberHex.equals(target.memberHex, ignoreCase = true) }?.devices ?: emptyList()
                    Text("Devices", fontWeight = FontWeight.SemiBold)
                    if (memberDevices.isEmpty()) {
                        Text("No devices found.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    memberDevices.forEach { device ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(device.label.ifBlank { device.devicePubkey.take(12) })
                                if (device.devicePubkey.equals(s.identity?.deviceHex() ?: "", ignoreCase = true)) {
                                    Text("This phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(device.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (canTakeOff(target.can, device, s.identity?.deviceHex().orEmpty())) {
                                TextButton(onClick = { pendingRevokeDevice = device }, enabled = !s.isFamilyAdminBusy) { Text("Revoke device") }
                            }
                        }
                    }
                    pendingRevokeDevice?.let { device ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { pendingRevokeDevice = null },
                            title = { Text("Revoke this device?") },
                            text = { Text("${device.label.ifBlank { device.devicePubkey.take(12) }} will no longer be trusted for ${vm.memberDisplayName(target.memberHex)}. Only the founder can revoke a device.") },
                            confirmButton = {
                                TextButton(onClick = { pendingRevokeDevice = null; vm.people.revokeDevice(target.memberHex, device) }) { Text("Revoke device") }
                            },
                            dismissButton = { TextButton(onClick = { pendingRevokeDevice = null }) { Text("Cancel") } },
                        )
                    }
                    s.backupAfterRevoke?.takeIf { it.memberHex.equals(target.memberHex, ignoreCase = true) }?.let { backup ->
                        val made = java.text.DateFormat.getDateInstance().format(java.util.Date(backup.madeAt * 1000))
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { vm.people.keepBackupAfterRevoke() },
                            title = { Text("Clear the backup too?") },
                            text = { Text("${vm.memberDisplayName(target.memberHex)} made a backup file on $made. With that file and its passphrase, a new phone can still get in. Clearing it stops that. They can make a new one afterwards.") },
                            confirmButton = {
                                TextButton(onClick = { vm.people.clearBackupAfterRevoke() }) { Text("Clear the backup") }
                            },
                            dismissButton = { TextButton(onClick = { vm.people.keepBackupAfterRevoke() }) { Text("Keep it") } },
                        )
                    }
                    if (Capability.REVOKE_DEVICES !in target.can && target.role != "founder") {
                        Text("Only the founder can revoke a device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (Capability.REMOVE in target.can) {
                        Button(
                            onClick = { showRemoveConfirmation = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !s.isFamilyAdminBusy,
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) { Text("Remove from household") }
                    }
                    if (showRemoveConfirmation) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showRemoveConfirmation = false },
                            title = { Text("Remove ${vm.memberDisplayName(target.memberHex)} from the household?") },
                            text = { Text("They will no longer be part of this household.") },
                            confirmButton = {
                                TextButton(onClick = { showRemoveConfirmation = false; vm.people.removeFamilyMember(target.memberHex) }) { Text("Remove from household") }
                            },
                            dismissButton = { TextButton(onClick = { showRemoveConfirmation = false }) { Text("Cancel") } },
                        )
                    }
                    if (Capability.MONITOR in target.can) {
                        val state = vm.visibilityPresentationFor(target.memberHex)
                        Text("Monitoring", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Monitored", Modifier.weight(1f))
                            Switch(checked = state.monitored, onCheckedChange = { vm.people.setFamilyMonitored(target.memberHex, it) })
                        }
                        Text("Visibility level", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        VisibilityLevel.entries.forEach { level ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = state.storedLevel == level, onClick = { vm.people.setFamilyVisibilityLevel(target.memberHex, level) })
                                Text(level.displayName)
                            }
                        }
                        Text("Sharing right now: ${state.liveLevel.displayName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        state.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (state.liveLevel == VisibilityLevel.FULL) Text(FamilyVisibilityPresentation.fullForParentNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        s.familyVisibilityNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (Capability.MONITOR in target.can) {
                        Button(onClick = { vm.monitoring.openMonitoringMember(target.memberHex) }, modifier = Modifier.fillMaxWidth()) { Text("Messages") }
                    }
                }
            }
        }
    }
}
