package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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

@Composable
internal fun ScannerScreen(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var cameraGranted by remember {
        mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> cameraGranted = granted; denied = !granted }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Scan a code") { vm.joining.closeScanner() }
        if (denied) {
            Text("TinyWeb needs the camera to scan codes. Open Settings, tap Apps, TinyWeb, Permissions, allow Camera, then try again.", color = MaterialTheme.colorScheme.error)
        }
        if (cameraGranted) {
            QrScannerView(
                // A computer's sign-in code and a family's entry code share the scanner.
                onCode = { value ->
                    if (win.tinyweb.wire.WebSignin.isSigninCode(value)) vm.webSignin.handleScanned(value)
                    else vm.joining.handleScannedEntryCode(value)
                },
                modifier = Modifier.fillMaxWidth().height(420.dp),
            )
        } else {
            Text("We need the camera so you can scan a code. Nothing is typed in.")
            Button(onClick = { launcher.launch(android.Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.CameraAlt, "Allow camera") }
        }
    }
}

/**
 * The name step as a sheet for enrolled users adding a family (iOS 675eff2
 * mirror): the scan/error messages live inside the sheet so a failed submit
 * is visible, and dismissing it clears the entry route.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun NameStepSheet(vm: AppViewModel, s: UiState) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { vm.joining.clearEntryRoute() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (s.entryRoute is win.tinyweb.wire.EntryRoute.Setup) "Set up your family" else "Join your family", style = MaterialTheme.typography.titleLarge)
            s.scanMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ScannedNameStepContent(vm, s)
            if (s.busy) Text("Working…")
        }
    }
}

@Composable
internal fun FirstRunScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var cameraDenied by remember { mutableStateOf(false) }
    val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) vm.joining.openEntryScanner() else cameraDenied = true }
    val scannedSetup = s.entryRoute is win.tinyweb.wire.EntryRoute.Setup
    val scannedJoin = s.entryRoute is win.tinyweb.wire.EntryRoute.Join || s.entryRoute is win.tinyweb.wire.EntryRoute.Invite
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (s.screen == Screen.ADD_FAMILY) "Add another family" else if (scannedSetup) "Set up your family" else "Join your family", style = MaterialTheme.typography.titleLarge)
        if (s.nodeUrl.isNotBlank()) {
            Text("Family box: ${s.nodeUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(win.tinyweb.wire.NodeUrlGate.MISSING_MESSAGE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        s.scanMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (cameraDenied) Text("TinyWeb needs the camera to scan codes. Open Settings, tap Apps, TinyWeb, Permissions, allow Camera, then try again.", color = MaterialTheme.colorScheme.error)
        if (s.entryRoute == null) {
            Text("Scan a code to get started")
            Text("The person who gave you this app can show you a code, or scan the code inside your family box.")
            Button(onClick = {
                if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.joining.openEntryScanner()
                else cameraLauncher.launch(android.Manifest.permission.CAMERA)
            }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.QrCodeScanner, "Scan a code") }
        } else {
            ScannedNameStepContent(vm, s)
        }
        RemoteJoinCard(vm, s)
        if (s.screen == Screen.ADD_FAMILY) IconPillButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = { vm.goHouse() }, modifier = Modifier.fillMaxWidth())
        if (s.busy) Text("Working…")
    }
}

/** The scanned-code name step, shared by the full-screen first-run flow and the enrolled sheet. */
@Composable private fun ScannedNameStepContent(vm: AppViewModel, s: UiState) {
    var name by remember { mutableStateOf("") }
    val scannedSetup = s.entryRoute is win.tinyweb.wire.EntryRoute.Setup
    val scannedJoin = s.entryRoute is win.tinyweb.wire.EntryRoute.Join || s.entryRoute is win.tinyweb.wire.EntryRoute.Invite
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (scannedSetup) {
            Text("This phone will look after your family. You can add everyone else next.")
            OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.joining.submitScannedEntry(name) }, enabled = !s.busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Home, "Set up my family") }
        } else if (scannedJoin) {
            Text("Nearly there — we just need your name.")
            OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { vm.joining.submitScannedEntry(name) }, enabled = !s.busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.GroupAdd, "Join my family") }
        }
        if (s.entryRoute != null) IconPillButton(Icons.Filled.RestartAlt, "Start over", onClick = { vm.joining.clearEntryRoute() }, modifier = Modifier.fillMaxWidth(), enabled = !s.busy)
        if (s.screen == Screen.ADD_FAMILY) IconPillButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = { vm.goHouse() }, modifier = Modifier.fillMaxWidth())
        if (s.busy) Text("Working…")
        BackupRecoveryCard(vm, s)
    }
}

@Composable
internal fun PendingScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.joining.startJoinerPresence() }
    androidx.compose.runtime.DisposableEffect(s.pairingCode) {
        val perms = BlePermissions.required()
        if (BlePermissions.granted(context)) vm.joining.startJoinerPresence() else bleLauncher.launch(perms)
        onDispose { vm.joining.stopJoinerPresence() }
    }
    val dead = isDeadJoinStatus(s.enrollmentStatus)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Waiting to join", style = MaterialTheme.typography.titleLarge)
        if (dead) {
            Text("This join request is no longer open. Start over to get a fresh one.")
        } else {
            Text("Waiting to be let in — keep this screen open. A parent nearby will let you in, in person.")
        }
        s.bleJoinerMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (dead) {
            Button(onClick = { vm.joining.abandonJoin() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.RestartAlt, "Start over") }
        } else {
            Button(onClick = { vm.joining.pollEnrollment() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.Refresh, "Check now") }
            IconPillButton(Icons.Filled.Close, "Cancel", onClick = { vm.joining.abandonJoin() }, modifier = Modifier.fillMaxWidth(), enabled = !s.busy)
        }
        if (s.families.size > 1) IconPillButton(Icons.Filled.SwapHoriz, "Switch family", onClick = { vm.openFrontDoor() }, modifier = Modifier.fillMaxWidth())
    }
}

/** Joiner card on the pre-enrollment gate: paste a link, type the 3 words, preview, then join. */
@Composable
private fun RemoteJoinCard(vm: AppViewModel, s: UiState) {
    var pastedLink by remember { mutableStateOf("") }
    var word1 by remember { mutableStateOf("") }
    var word2 by remember { mutableStateOf("") }
    var word3 by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val words = listOf(word1, word2, word3)
    val wordsComplete = words.all { it.isNotBlank() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Join with a link", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Paste the invite link you were sent, then type the 3 words you were told by voice.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.remoteJoinLink == null) {
                OutlinedTextField(pastedLink, { pastedLink = it }, label = { Text("Paste the invite link") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { vm.joining.handleRemoteInviteText(pastedLink) },
                    enabled = pastedLink.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) { Text("Use this link") }
            } else {
                Text("Type the 3 words", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(word1, { word1 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(word2, { word2 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(word3, { word3 = it }, label = { Text("word") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                val preview = s.remoteJoinPreview
                if (preview != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("This invite is for:", fontWeight = FontWeight.SemiBold)
                        Text("Role: ${familyRoleDisplayName(preview.role)}", style = MaterialTheme.typography.bodyMedium)
                        Text("Kind: ${win.tinyweb.wire.RemoteInviteKind.fromWire(preview.membershipKind)?.displayName ?: preview.membershipKind}", style = MaterialTheme.typography.bodyMedium)
                        Text("Household: ${preview.householdId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (s.remoteJoinPreviewFailed) {
                    Text("We could not read this invite with those words. You can still try joining — the family box will check the words.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { vm.joining.previewRemoteJoin(words) }, enabled = wordsComplete, modifier = Modifier.fillMaxWidth()) { Text("Check invite") }
                OutlinedTextField(name, { name = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { vm.joining.submitRemoteRedeem(words, name) },
                    enabled = !s.busy && wordsComplete && name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                ) { Text("Join") }
                OutlinedButton(
                    onClick = { vm.joining.clearRemoteJoin(); pastedLink = ""; word1 = ""; word2 = ""; word3 = "" },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start over") }
            }
            s.remoteJoinError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
