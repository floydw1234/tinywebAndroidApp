package win.tinyweb.tinyweb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TinyWebApp()
                }
            }
        }
    }
}

@Composable
fun TinyWebApp(vm: AppViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("TinyWeb", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        state.error?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text("Error: $msg", color = MaterialTheme.colorScheme.error)
        }
        state.notice?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(msg, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(12.dp))
        when {
            state.chatPartner != null -> ChatScreen(vm, state)
            state.identity?.enrolled == true -> HouseScreen(vm, state)
            state.pairingCode != null -> PendingScreen(vm, state)
            else -> FirstRunScreen(vm, state)
        }
    }
}

@Composable
private fun FirstRunScreen(vm: AppViewModel, state: UiState) {
    var name by remember { mutableStateOf("") }
    var nodeUrl by remember(state.nodeUrl) { mutableStateOf(state.nodeUrl) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Set up this phone", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = nodeUrl,
            onValueChange = { nodeUrl = it },
            label = { Text("Family node URL") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Your name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = {
                vm.setNodeUrl(nodeUrl)
                vm.setupFounder(name)
            },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Set up as founder (new family)") }
        OutlinedButton(
            onClick = {
                vm.setNodeUrl(nodeUrl)
                vm.beginJoin(name)
            },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Join an existing family") }
        if (state.busy) Text("Working…")
    }
}

@Composable
private fun PendingScreen(vm: AppViewModel, state: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Waiting for approval", style = MaterialTheme.typography.titleLarge)
        Text(
            "A parent member approves this phone in person. " +
                "Bluetooth presence proof arrives in a later phase; the parent uses the pairing code below.",
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Pairing code", style = MaterialTheme.typography.labelMedium)
                Text(
                    state.pairingCode ?: "",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        state.enrollmentStatus?.let { Text("Status: $it") }
        Button(
            onClick = { vm.pollEnrollment() },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Check approval status") }
        OutlinedButton(onClick = { vm.resetIdentity() }, modifier = Modifier.fillMaxWidth()) {
            Text("Start over")
        }
    }
}

@Composable
private fun HouseScreen(vm: AppViewModel, state: UiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("House", style = MaterialTheme.typography.titleLarge)
        state.identity?.let {
            Text("You: ${it.displayName}")
            Text("Member: ${it.memberHex().take(12)}…", style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.refreshMembers() }, enabled = !state.busy) { Text("Refresh") }
            OutlinedButton(onClick = { vm.resetIdentity() }) { Text("Reset identity") }
        }
        if (state.members.isEmpty()) {
            Text("No members yet. Refresh after more phones join.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.members, key = { it.pubkeyHex }) { member ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { vm.openChat(member) },
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(member.username, fontWeight = FontWeight.SemiBold)
                        Text(member.pubkeyHex.take(16) + "…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(vm: AppViewModel, state: UiState) {
    val partner = state.chatPartner ?: return
    var draft by remember(partner.pubkeyHex) { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.closeChat() }) { Text("Back") }
            Text(
                partner.username,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 6.dp),
            )
            Button(onClick = { vm.loadConversation() }, enabled = !state.busy) { Text("Refresh") }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(state.chatLines) { line ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text(if (line.mine) "You" else partner.username, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                line.undecryptable -> "[could not decrypt]"
                                else -> line.text ?: ""
                            },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Message") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                vm.sendMessage(draft)
                draft = ""
            },
            enabled = !state.busy && draft.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send") }
    }
}
