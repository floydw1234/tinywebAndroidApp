package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.WebSignin

private fun dayText(epochSeconds: Long): String =
    java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date(epochSeconds * 1000))

/** "Sign in on a computer": scan its code, and the computers signed in now. */
@Composable
internal fun WebSigninCard(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) vm.joining.openEntryScanner() }
    LaunchedEffect(s.identity?.memberHex()) { vm.webSignin.load() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sign in on a computer", fontWeight = FontWeight.SemiBold)
            Text(
                "Open your family's TinyWeb page on a computer, then scan the code it shows. You'll see what the computer is asking to do before you say yes. A computer can never read messages or let anyone into the family.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconPillButton(Icons.Filled.QrCodeScanner, "Scan the computer's code", onClick = {
                val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                if (granted) vm.joining.openEntryScanner() else cameraLauncher.launch(android.Manifest.permission.CAMERA)
            }, modifier = Modifier.fillMaxWidth())
            s.webSigninMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.webPasses.forEach { pass ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(pass.label.ifBlank { "A computer" })
                        Text(
                            listOfNotNull(pass.scope?.shortName, "signed in until ${dayText(pass.expiresAt)}").joinToString(" · ").replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { vm.webSignin.signOut(pass) }) { Text("Sign out") }
                }
            }
        }
    }
    val request = s.webSigninRequest
    if (request != null) {
        val familyName = s.householdName?.takeIf { it.isNotBlank() } ?: "your family"
        AlertDialog(
            onDismissRequest = { vm.webSignin.cancel() },
            title = { Text("Sign in on a computer?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${request.label.ifBlank { "A computer" }} wants to sign in as you to $familyName until ${dayText(nowSeconds() + WebSignin.PASS_SECONDS)}.")
                    Text(request.scope.canDo)
                    Text(request.scope.cannotDo)
                    Text("Only say yes if you just opened the sign-in page on a computer in front of you.", fontWeight = FontWeight.SemiBold)
                }
            },
            confirmButton = { Button(onClick = { vm.webSignin.approve() }) { Text("Sign in") } },
            dismissButton = { TextButton(onClick = { vm.webSignin.cancel() }) { Text("Cancel") } },
        )
    }
}
