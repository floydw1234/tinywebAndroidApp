package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WavingHand
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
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
 * This family's neighborhoods: open one, answer an invite to one, start
 * one, and invite other families. Reached from Settings, and from More
 * while an invite waits.
 */
@Composable
internal fun NeighborhoodsScreen(vm: AppViewModel, s: UiState) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Neighborhoods", onBack = { vm.goBack() })
        vm.neighborhoods().forEach { n -> RoomRow(Icons.Filled.Groups, n.displayLabel) { vm.openNeighborhood(n.hoodBaseUrl) } }
        val representsFamily = Capability.REPRESENT_FAMILY in s.houseCan
        val canFound = representsFamily && !vm.activeFamilyHasNeighborhood()
        if (representsFamily) FrontDoorInboxCard(vm, s, showsMessages = !canFound)
        if (canFound) FoundNeighborhoodCard(vm, s)
        // One card per neighborhood, each sending as that one. The
        // invite gate's single owner is NeighborhoodMembersViewState
        // (via hood.membersViewState); this surface reads it and does
        // not re-implement it.
        vm.neighborhoods().forEach { n ->
            androidx.compose.runtime.key(n.hoodBaseUrl) {
                vm.neighborhoodModel(n.hoodBaseUrl)?.let { hood ->
                    val hoodState by hood.state.collectAsState()
                    if (hood.hood.membersViewState(NeighborhoodMembersSurface.MEMBERSHIP).canInvite) {
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { NeighborhoodInvite(hood, hoodState) } }
                    }
                }
            }
        }
    }
}

/** A neighborhood's own page, in place of the family's tabs: its chat, photos, events, visits and families. */
@Composable
internal fun NeighborhoodHomeScreen(vm: AppViewModel, s: UiState) {
    var showAnnouncement by remember { mutableStateOf(false) }
    val attention = s.attention()
    val title = s.families.getOrNull(s.activeFamily)?.switcherTitle ?: "Neighborhood"
    val actions: @Composable RowScope.() -> Unit = {
        if (Capability.POST in s.announcementsCan) IconButton(onClick = { vm.intercom.clearIntercomNotice(); showAnnouncement = true }) {
            Icon(Icons.Filled.Campaign, contentDescription = "Announcement")
        }
        IconButton(onClick = { vm.loadHouse() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // One scanned as its own record has no family to go back to.
        if (s.neighborhoodUrl != null) BackTitleRow(title, onBack = { vm.goBack() }, actions = actions) else TabTitleRow(title, actions)
        s.houseLoadBanner?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        NewsFromTheFamily(vm, s)
        if (s.appOn("messages")) {
            s.chatRows().forEach { row -> RoomRow(Icons.AutoMirrored.Filled.Chat, row.name, subtitle = row.preview, new = row.unread) { vm.chats.open(row) } }
            if (s.bulletin == null && !s.busy) Text("The neighborhood's box sets up its chat. It will appear here once the box has it ready.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.appOn("photos")) RoomRow(Icons.Filled.PhotoLibrary, "Photos", new = s.unseenPhotoCount) { vm.show(Screen.PHOTO_WALL) }
        if (s.appOn("calendar")) RoomRow(Icons.Filled.CalendarMonth, "Events", needsYou = NeedsYou.CALENDAR.takeIf { attention.calendar > 0 }) { vm.show(Screen.CALENDAR) }
        RoomRow(Icons.Filled.WavingHand, "Visits") { vm.hood.openStreet() }
        // Read-only: who is in the neighborhood. Inviting, removing and
        // withdrawing have their own screen, below.
        NeighborhoodMemberListCard(vm, s)
        RoomRow(Icons.Filled.Mail, "Invites and membership") { vm.openMemberFamilies() }
    }
    if (showAnnouncement) IntercomDialog(vm, s, onDismiss = { showAnnouncement = false })
}

/** Inside a neighborhood: its member families, inviting one, and leaving. */
@Composable
internal fun MemberFamiliesScreen(vm: AppViewModel, s: UiState) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackTitleRow("Membership", onBack = { vm.goBack() })
        NeighborhoodMembersCard(vm, s)
        // One scanned as its own record is left by switching families.
        if (s.neighborhoodUrl == null) YourFamiliesCard(vm, s)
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
                Text("Your family has no name yet. You can give it one here, and we save it to your box. Without one, neighbors see your family as “${win.tinyweb.wire.Neighborhood.UNKNOWN_FAMILY}”.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(familyName, { familyName = it }, label = { Text("Your family name (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            OutlinedTextField(name, { name = it }, label = { Text("Neighborhood name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            FoundingMessages(s)
            Button(
                onClick = { vm.frontDoor.foundNeighborhood(name, familyName) },
                enabled = !s.isFoundingBusy && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Found neighborhood") }
        }
    }
}

/** Invites a family into one neighborhood: [vm] is that neighborhood's, on its own screen and on the family's. */
@Composable
private fun NeighborhoodInvite(vm: AppViewModel, s: UiState) {
    var target by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val name = s.cachedClanConfig?.neighborhoodName ?: s.families.getOrNull(s.activeFamily)?.displayHouseholdName
        Text(if (name != null) "Invite a family to $name" else "Invite a family", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Enter their box address. That is the only thing we ask for: the invite shows in their app under More, and their family answers from their own box.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            target, { target = it }, label = { Text("Their box address") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
        )
        FoundingMessages(s)
        Button(onClick = { vm.hood.inviteFamilyToNeighborhood(target) }, enabled = !s.isFoundingBusy && target.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Send invite")
        }
    }
}

@Composable
private fun FrontDoorInboxCard(vm: AppViewModel, s: UiState, showsMessages: Boolean) {
    LaunchedEffect(Unit) { vm.frontDoor.loadFrontDoorInbox() }
    val incoming = s.frontDoorInbox?.incoming.orEmpty()
    val outgoing = s.frontDoorInbox?.outgoing.orEmpty()
    val attention = s.attention()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Neighborhood invites", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Neighborhoods that asked your family, and families you invited.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.frontDoorInboxError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (showsMessages) FoundingMessages(s)
            if (incoming.isEmpty() && outgoing.isEmpty()) Text("No invitations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            incoming.forEach { invite ->
                val answers = InviteAnswers.of(invite)
                FrontDoorInviteRow(invite, received = true, needsYou = NeedsYou.ANSWER.takeIf { attention.awaitsAnswer(invite) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    answers.accept?.let { Button(onClick = { vm.frontDoor.acceptFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text(it) } }
                    answers.decline?.let { OutlinedButton(onClick = { vm.frontDoor.declineFrontDoorInvite(invite) }, enabled = !s.isFoundingBusy) { Text(it) } }
                }
            }
            if (outgoing.isNotEmpty()) Text("Sent", fontWeight = FontWeight.SemiBold)
            outgoing.forEach { invite ->
                FrontDoorInviteRow(invite, received = false, needsYou = NeedsYou.APPROVAL.takeIf { attention.awaitsApproval(invite) })
                if (invite.awaitsFounder) {
                    Button(onClick = { vm.frontDoor.approveFamily(invite) }, enabled = !s.isFoundingBusy) { Text("Approve ${invite.invitedHouseholdName ?: "this family"}") }
                }
            }
        }
    }
}

@Composable
private fun FrontDoorInviteRow(invite: win.tinyweb.wire.FrontDoorInvite, received: Boolean, needsYou: String?) {
    val caption = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        TitleWithDot(invite.neighborhoodName, needsYou)
        invite.memberFamilies.firstOrNull()?.let { Text("Founding family: ${it.householdName}", style = caption, color = quiet) }
        if (invite.memberFamilies.size > 1) Text("Member families: ${invite.memberFamilies.joinToString(", ") { it.householdName }}", style = caption, color = quiet)
        inviteStatusText(invite, received)?.let { Text(it, style = caption) }
    }
}

/**
 * Read-only member list for the neighborhood home: who is in the
 * neighborhood, and nothing to manage. Invite, remove and withdraw
 * live in Membership ([NeighborhoodMembersCard]);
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
 * Member-family management in Membership: the same member list,
 * plus invite, remove and withdraw wired to the
 * existing [NeighborhoodController] actions. Which controls appear
 * comes from [NeighborhoodMembersViewState] for the membership
 * surface — no gate is re-implemented here.
 */
@Composable
private fun NeighborhoodMembersCard(vm: AppViewModel, s: UiState) {
    var askWithdraw by remember { mutableStateOf(false) }
    val viewState = vm.hood.membersViewState(NeighborhoodMembersSurface.MEMBERSHIP)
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
                OutlinedButton(onClick = { askWithdraw = true }, enabled = !s.isFoundingBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Withdraw our family", color = MaterialTheme.colorScheme.error)
                }
            }
            if (askWithdraw) androidx.compose.material3.AlertDialog(
                onDismissRequest = { askWithdraw = false },
                title = { Text("Withdraw our family") },
                text = { Text("Your whole family leaves this neighborhood. Other families keep it, and you can join again if you are invited.") },
                confirmButton = { TextButton(onClick = { askWithdraw = false; vm.hood.withdrawFromNeighborhood() }) { Text("Withdraw our family", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { askWithdraw = false }) { Text("Cancel") } },
            )
            if (viewState.canInvite) { HorizontalDivider(); NeighborhoodInvite(vm, s) }
        }
    }
}
