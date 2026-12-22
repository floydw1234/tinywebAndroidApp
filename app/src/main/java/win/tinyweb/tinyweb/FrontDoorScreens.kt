package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

/**
 * The front door: joining lives here, like on the
 * iPhone — your families, setting up another family,
 * and the in-person approval for letting someone in.
 * (It used to hide inside Settings; William, Nov 20,
 * 2026: letting people in belongs at the front door.)
 */
@Composable
internal fun FrontDoorScreen(vm: AppViewModel, s: UiState) {
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Front Door") { vm.goHouse() }
        if (vm.isClan()) {
            // A neighborhood is not a family: its door has member families
            // and invites, and none of the family's joining or approval tools.
            NeighborhoodMembersCard(vm, s)
            // One scanned as its own record has no house to go back to.
            if (s.neighborhoodUrl == null) YourFamiliesCard(vm, s)
            return@Column
        }
        YourFamiliesCard(vm, s)
        SetUpFamilyCard(vm)
        if (s.identity?.enrolled == true) InviteSomeoneSection(vm, s)
        if (Capability.INVITE in s.remoteAddCan) RemoteInviteFounderCard(vm, s)
        val representsFamily = Capability.REPRESENT_FAMILY in s.houseCan
        val canFound = representsFamily && !vm.activeFamilyHasNeighborhood()
        if (canFound) FoundNeighborhoodCard(vm, s)
        // One card per neighborhood, each sending as that one. The
        // invite gate's single owner is NeighborhoodMembersViewState
        // (via hood.membersViewState); this surface reads it and does
        // not re-implement it.
        vm.neighborhoods().forEach { n ->
            androidx.compose.runtime.key(n.hoodBaseUrl) {
                vm.neighborhoodModel(n.hoodBaseUrl)?.let { hood ->
                    val hoodState by hood.state.collectAsState()
                    if (hood.hood.membersViewState(NeighborhoodMembersSurface.FRONT_DOOR).canInvite) {
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { NeighborhoodInvite(hood, hoodState) } }
                    }
                }
            }
        }
        if (representsFamily) {
            FrontDoorInboxCard(vm, s, showsMessages = !canFound)
        }
    }
}

@Composable
private fun FoundingMessages(s: UiState) {
    s.foundingError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    s.foundingNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun FoundNeighborhoodCard(vm: AppViewModel, s: UiState) {
    var name by remember { mutableStateOf("") }
    var familyName by remember { mutableStateOf("") }
    val needsFamilyName = s.householdName.isNullOrBlank()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Start a neighborhood", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Your family becomes the founding family of the new neighborhood.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (needsFamilyName) {
                Text("Your family needs a name first. Give it a name here — we save it to your box, then start the neighborhood.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(familyName, { familyName = it }, label = { Text("Your family name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            OutlinedTextField(name, { name = it }, label = { Text("Neighborhood name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            FoundingMessages(s)
            Button(
                onClick = { vm.frontDoor.foundNeighborhood(name, familyName) },
                enabled = !s.isFoundingBusy && name.isNotBlank() && (!needsFamilyName || familyName.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Found neighborhood") }
        }
    }
}

/** Invites a family into one neighborhood: [vm] is that neighborhood's, at its own door and at the family's. */
@Composable
private fun NeighborhoodInvite(vm: AppViewModel, s: UiState) {
    var target by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val name = s.cachedClanConfig?.neighborhoodName ?: s.families.getOrNull(s.activeFamily)?.displayHouseholdName
        Text(if (name != null) "Invite a family to $name" else "Invite a family", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Enter their box address. That is the only thing we ask for: the invite goes to their Front Door, and their family answers from their own box.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            target, { target = it }, label = { Text("Their box URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
        )
        s.foundingInvite?.let { invite ->
            Text("Share these three words:", fontWeight = FontWeight.SemiBold)
            Text(invite.words.joinToString(" "), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            Text("And this link:", fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(invite.link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, invite.link)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Share invite link"))
            }) { Text("Share link") }
        }
        FoundingMessages(s)
        Button(onClick = { vm.hood.inviteFamilyToNeighborhood(target) }, enabled = !s.isFoundingBusy && target.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Send invite by box address")
        }
    }
}

@Composable
private fun FrontDoorInboxCard(vm: AppViewModel, s: UiState, showsMessages: Boolean) {
    var link by remember { mutableStateOf("") }
    var words by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.frontDoor.loadFrontDoorInbox() }
    val incoming = s.frontDoorInbox?.incoming.orEmpty()
    val outgoing = s.frontDoorInbox?.outgoing.orEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Founder inbox", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Pending neighborhood joins for your family.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.frontDoorInboxError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (showsMessages) FoundingMessages(s)
            if (incoming.isEmpty() && outgoing.isEmpty()) Text("No invitations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            incoming.forEach { invite ->
                val answers = InviteAnswers.of(invite, vm.neighborhoods())
                FrontDoorInviteRow(invite, received = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    answers.accept?.let { Button(onClick = { vm.frontDoor.acceptFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text(it) } }
                    answers.decline?.let { OutlinedButton(onClick = { vm.frontDoor.declineFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text(it) } }
                }
            }
            if (outgoing.isNotEmpty()) Text("Sent", fontWeight = FontWeight.SemiBold)
            outgoing.forEach { invite ->
                FrontDoorInviteRow(invite, received = false)
                if (invite.awaitsFounder) {
                    Button(onClick = { vm.frontDoor.approveFamily(invite) }, enabled = !s.isFoundingBusy) { Text("Approve ${invite.invitedHouseholdName ?: "this family"}") }
                }
            }
            OutlinedTextField(link, { link = it }, label = { Text("Received founding invite link") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(words, { words = it }, label = { Text("Three words from the invite") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(onClick = { vm.frontDoor.redeemFoundingInvite(link, words) { link = ""; words = "" } }, enabled = !s.isFoundingBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Add invite to inbox")
            }
        }
    }
}

@Composable
private fun FrontDoorInviteRow(invite: win.tinyweb.wire.FrontDoorInvite, received: Boolean) {
    val caption = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Text(invite.neighborhoodName, fontWeight = FontWeight.SemiBold)
        invite.memberFamilies.firstOrNull()?.let { Text("Founding family: ${it.householdName}", style = caption, color = quiet) }
        if (invite.memberFamilies.size > 1) Text("Member families: ${invite.memberFamilies.joinToString(", ") { it.householdName }}", style = caption, color = quiet)
        inviteStatusText(invite, received)?.let { Text(it, style = caption) }
    }
}

/**
 * Read-only member list for the neighborhood home: who is in the
 * neighborhood, and nothing to manage. Invite, remove, withdraw and
 * dissolve/forget live at the Front Door ([NeighborhoodMembersCard]);
 * the gates are owned by [NeighborhoodMembersViewState], not here.
 */
@Composable
internal fun NeighborhoodMemberListCard(vm: AppViewModel, s: UiState) {
    LaunchedEffect(Unit) { vm.hood.loadNeighborhoodMembers() }
    val viewState = vm.hood.membersViewState(NeighborhoodMembersSurface.NEIGHBORHOOD_HOME)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Member families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.neighborhoodMembersError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (viewState.members.isEmpty()) Text("No families on the member list yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            viewState.members.forEach { row ->
                Column {
                    Text(row.householdName, fontWeight = FontWeight.SemiBold)
                    Text(row.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Member-family management at the Front Door: the same member list,
 * plus invite, remove, withdraw and dissolve/forget wired to the
 * existing [NeighborhoodController] actions. Which controls appear
 * comes from [NeighborhoodMembersViewState] for the Front Door
 * surface — no gate is re-implemented here.
 */
@Composable
private fun NeighborhoodMembersCard(vm: AppViewModel, s: UiState) {
    var askForget by remember { mutableStateOf(false) }
    val viewState = vm.hood.membersViewState(NeighborhoodMembersSurface.FRONT_DOOR)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Member families", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.neighborhoodMembersError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            s.neighborhoodMembersNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (viewState.members.isEmpty()) Text("No families on the member list yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            viewState.members.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.householdName, fontWeight = FontWeight.SemiBold)
                        Text(row.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (viewState.canRemove(row)) {
                        TextButton(onClick = { vm.hood.removeNeighborhoodFamily(row) }, enabled = !s.isFoundingBusy) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (viewState.canWithdraw) {
                OutlinedButton(onClick = { vm.hood.withdrawFromNeighborhood() }, enabled = !s.isFoundingBusy, modifier = Modifier.fillMaxWidth()) { Text("Withdraw our family") }
            }
            // Always offered at the Front Door, whatever the box says:
            // it needs no answer from it. The state carries no title
            // when this neighborhood is not on this phone.
            viewState.forgetButtonTitle?.let { forget ->
                OutlinedButton(onClick = { askForget = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(forget, color = MaterialTheme.colorScheme.error)
                }
                if (askForget) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { askForget = false },
                    title = { Text(forget) },
                    text = { Text("This removes the neighborhood from this phone only. Other families keep their neighborhood, and you can join again if you are invited.") },
                    confirmButton = { TextButton(onClick = { askForget = false; vm.hood.forgetNeighborhoodLocally() }) { Text(forget, color = MaterialTheme.colorScheme.error) } },
                    dismissButton = { TextButton(onClick = { askForget = false }) { Text("Cancel") } },
                )
            }
            if (viewState.canInvite) { HorizontalDivider(); NeighborhoodInvite(vm, s) }
        }
    }
}
