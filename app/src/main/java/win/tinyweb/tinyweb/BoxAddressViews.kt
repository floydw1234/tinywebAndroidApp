package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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

/** "Family address": where phones find the family's box, and the founder's way to change it. */
@Composable
internal fun BoxAddressCard(vm: AppViewModel, s: UiState) {
    val address = s.identity?.nodeBaseUrl.orEmpty()
    LaunchedEffect(address) { vm.boxAddress.load() }
    // A box too old to say where it is can't move either.
    if (s.boxAddress.places == null) return
    var typed by remember(address) { mutableStateOf(address) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Family address", fontWeight = FontWeight.SemiBold)
            Text(
                if (s.boxAddress.onHomeWifi) "$address isn't reaching your family's box right now. On your home Wi-Fi TinyWeb still works."
                else "Phones find your family's box at $address. If that address stops, TinyWeb still works on your home Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (vm.mayChangeBoxAddress()) {
                OutlinedTextField(typed, { typed = it }, label = { Text("Address") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(
                    onClick = { vm.boxAddress.change(typed) }, modifier = Modifier.fillMaxWidth(),
                    enabled = !s.boxAddress.busy && typed.isNotBlank() && typed.trim() != address,
                ) { Text("Change address") }
                Text(
                    "Set the new address up first, so it already reaches the box. Nobody has to join again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            s.boxAddress.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
