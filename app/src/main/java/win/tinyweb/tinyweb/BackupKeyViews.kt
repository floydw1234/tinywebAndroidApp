package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.Capability

/** Backup key card for the Utility Room (Settings only, BK2): create + save the one encrypted backup file. */
@Composable
internal fun BackupKeyCard(vm: AppViewModel, s: UiState) {
    var showCreateSheet by remember { mutableStateOf(false) }
    var showRemoveConfirm by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var saveText by remember { mutableStateOf<String?>(null) }
    val saveLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = saveText
        if (uri != null && text != null) {
            try { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } } catch (e: Exception) { }
        }
    }
    LaunchedEffect(s.activeFamily) { vm.backupKeys.loadBackupKeyStatus() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backup key", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("A backup key lets you come back as yourself on a new phone. It is saved as one backup file, locked with a passphrase you choose.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (backupFileSavePending(s.pendingBackupFileData)) {
                Text("Almost there — save your backup file", fontWeight = FontWeight.SemiBold)
                Text("Your backup key is not safe until its file is saved. Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { saveText = s.pendingBackupFileData; saveLauncher.launch("tinyweb-backup.json") }, modifier = Modifier.fillMaxWidth()) { Text("Save backup file") }
                OutlinedButton(onClick = { vm.backupKeys.confirmBackupFileSaved() }, modifier = Modifier.fillMaxWidth()) { Text("I've saved it") }
                OutlinedButton(onClick = { vm.backupKeys.dismissPendingBackupFile() }, modifier = Modifier.fillMaxWidth()) { Text("Save later") }
            } else if (s.backupKeyStatus?.isRegistered == true) {
                Text("Backup key saved")
                s.backupKeyStatus?.backupPubkey?.let { Text(backupShortPubkey(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                s.backupKeyStatus?.updatedAt?.takeIf { it > 0 }?.let { Text("Saved ${monitoringDate(it)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                OutlinedButton(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Replace backup key") }
                Text("Replacing makes a fresh backup key. Your old backup file can no longer set up a phone, but it still holds your keys, so delete every copy. Save the new file when asked.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.backupKeyStatus?.can?.contains(Capability.CLEAR) == true) OutlinedButton(onClick = { showRemoveConfirm = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            } else if (s.backupKeyStatus != null) {
                Text("No backup key yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Create a backup key") }
            } else if (s.isBackupKeyBusy) {
                Text("Checking…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Button(onClick = { showCreateSheet = true }, enabled = !s.isBackupKeyBusy, modifier = Modifier.fillMaxWidth()) { Text("Create a backup key") }
            }
            s.backupKeyError?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { vm.backupKeys.loadBackupKeyStatus() }) { Text("Try again") }
            }
        }
    }
    if (showCreateSheet) CreateBackupSheet(vm, s, onDismiss = { showCreateSheet = false })
    if (showRemoveConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text("Remove your backup key?") },
            text = { Text("Backup files you already saved can no longer set up a phone. They still hold your keys, so delete every copy. You can make a new backup key any time.") },
            confirmButton = {
                TextButton(onClick = { showRemoveConfirm = false; vm.backupKeys.removeBackupKey() }) { Text("Remove backup key", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showRemoveConfirm = false }) { Text("Cancel") } },
        )
    }
}

/** Create/replace sheet: choose a passphrase, then save the file. Cancel is always available. */
@Composable
private fun CreateBackupSheet(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var saveText by remember { mutableStateOf<String?>(null) }
    val saveLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = saveText
        if (uri != null && text != null) {
            try { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } } catch (e: Exception) { }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (backupFileSavePending(s.pendingBackupFileData)) {
                    Text("Now save your backup file. Anyone with this file and its passphrase can become you — keep it somewhere safe and offline.")
                    Button(onClick = { saveText = s.pendingBackupFileData; saveLauncher.launch("tinyweb-backup.json") }, modifier = Modifier.fillMaxWidth()) { Text("Save backup file") }
                    OutlinedButton(onClick = { vm.backupKeys.confirmBackupFileSaved(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("I've saved it") }
                } else {
                    Text("Lock your backup file", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(passphrase, { passphrase = it }, label = { Text("Passphrase") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    OutlinedTextField(confirmPassphrase, { confirmPassphrase = it }, label = { Text("Passphrase again") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    Text("Use at least twelve characters, like a few words you will remember. There is no way to open the file without it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    localError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.backupKeyError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (!backupFileSavePending(s.pendingBackupFileData)) {
                Button(
                    onClick = {
                        localError = null
                        if (passphrase != confirmPassphrase) {
                            localError = "Those passphrases don't match. Type the same one twice."
                        } else {
                            vm.backupKeys.createBackupKey(passphrase)
                        }
                    },
                    enabled = !s.isBackupKeyBusy && passphrase.isNotEmpty(),
                ) { Text("Make my backup key") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Recovery entry on the not-enrolled side, next to scan-to-join. Creation stays in Settings only. */
@Composable
internal fun BackupRecoveryCard(vm: AppViewModel, s: UiState) {
    var showRecoverySheet by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Coming back?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("If you saved a backup file on your old phone, you can use it here to come back as yourself on this phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { showRecoverySheet = true }, modifier = Modifier.fillMaxWidth()) { Text("Recover with a backup") }
        }
    }
    if (showRecoverySheet) BackupRecoverySheet(vm, s, onDismiss = { showRecoverySheet = false })
}

/** Pick the backup file, enter its passphrase, recover. A failed attempt leaves the phone unenrolled. */
@Composable
private fun BackupRecoverySheet(vm: AppViewModel, s: UiState, onDismiss: () -> Unit) {
    var pickedFileData by remember { mutableStateOf<ByteArray?>(null) }
    var pickedFileName by remember { mutableStateOf<String?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedFileData = try { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null }
            pickedFileName = pickedFileData?.let { uri.lastPathSegment ?: "tinyweb-backup.json" }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recover") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Recover with a backup", fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = { picker.launch(arrayOf("application/json")) }, modifier = Modifier.fillMaxWidth()) { Text(pickedFileName ?: "Pick your backup file") }
                OutlinedTextField(displayName, { displayName = it }, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(passphrase, { passphrase = it }, label = { Text("Backup file passphrase") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Text("This phone will get a fresh device key, blessed by your backup key, so your family box trusts it as you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.backupRecoveryError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (s.isRecoveringWithBackup) Text("Working…")
            }
        },
        confirmButton = {
            Button(
                onClick = { pickedFileData?.let { vm.joining.recoverWithBackup(it, passphrase, displayName) } },
                enabled = !s.isRecoveringWithBackup && pickedFileData != null && passphrase.isNotEmpty() && displayName.trim().isNotEmpty(),
            ) { Text("Recover") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
