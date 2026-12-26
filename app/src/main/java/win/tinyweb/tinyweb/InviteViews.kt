package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import win.tinyweb.wire.Capability

@Composable
internal fun InviteSomeoneSection(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.lettingIn.startParentPresence() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        vm.lettingIn.openParentInvite()
        if (BlePermissions.granted(context)) vm.lettingIn.startParentPresence() else bleLauncher.launch(BlePermissions.required())
        onDispose { vm.lettingIn.closeParentInvite() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Invite someone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val invitePayload = remember(s.parentInviteId, s.nodeUrl, s.activeFamily) { vm.lettingIn.parentInvitePayload() }
        Text("Ask the person joining to scan this code with TinyWeb on their phone, then enter their name. The code only says which family is yours — you still let them in yourself when they appear below.")
        if (invitePayload != null) QrCodeImage(invitePayload, modifier = Modifier.fillMaxWidth())
        vm.lettingIn.parentInviteCaption()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Their phone needs to stay on its waiting screen while you let them in.")
        s.bleParentMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val attention = s.attention()
        s.expectedJoinerName?.let { name ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (attention.joinRequests.isNotEmpty()) AttentionDot(NeedsYou.ASKING_TO_JOIN)
                Text("$name is asking to join. They will appear below when nearby.")
            }
        }
        if (s.nearbyJoiners.isEmpty()) {
            Text("Looking for people nearby…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            s.nearbyJoiners.forEach { nearby ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (attention.isAskingToJoin(nearby.pendingKey())) AttentionDot(NeedsYou.ASKING_TO_JOIN)
                            Text(
                                buildString {
                                    append(nearby.displayName)
                                    if (nearby.bandLabel.isNotEmpty()) append(" — ${nearby.bandLabel}")
                                },
                                fontWeight = FontWeight.SemiBold,
                                color = if (nearby.isWeak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text("Role", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        win.tinyweb.wire.EnrollApproval.offeredRoles.filter { it in s.approvalsCan.assignableRoles }.forEach { role ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = nearby.selectedRole == role,
                                    onClick = { vm.lettingIn.selectApprovalRole(nearby.address, role) },
                                    enabled = !s.isPresenceApproving,
                                )
                                Text(familyRoleDisplayName(role))
                            }
                        }
                        if (Capability.APPROVE in s.approvalsCan && win.tinyweb.wire.EnrollApproval.ROLE_SUPER_USER !in s.approvalsCan.assignableRoles) {
                            Text("Only the founder can add a super user.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (nearby.selectedRole != win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                            Text("Kind", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            win.tinyweb.wire.EnrollApproval.offeredKinds.forEach { kind ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = nearby.selectedMembershipKind == kind,
                                        onClick = { vm.lettingIn.selectApprovalKind(nearby.address, kind) },
                                        enabled = !s.isPresenceApproving,
                                    )
                                    Text(membershipKindDisplayName(kind))
                                }
                            }
                        }
                        if (nearby.selectedRole == win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                            Text("Sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            s.familyRoles.filter { !it.memberHex.equals(nearby.memberHex ?: "", ignoreCase = true) }.forEach { sponsor ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = nearby.selectedSponsorHex?.equals(sponsor.memberHex, ignoreCase = true) == true,
                                        onClick = { vm.lettingIn.selectApprovalSponsor(nearby.address, sponsor.memberHex) },
                                        enabled = !s.isPresenceApproving,
                                    )
                                    Text(vm.memberDisplayName(sponsor.memberHex))
                                }
                            }
                            win.tinyweb.wire.EnrollApproval.pickError(
                                nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex,
                            )?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        nearby.approvalError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(
                            onClick = { vm.lettingIn.approveNearby(nearby.address) },
                            enabled = !s.isPresenceApproving && Capability.APPROVE in s.approvalsCan && win.tinyweb.wire.EnrollApproval.pickError(
                                nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex,
                            ) == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { IconText(Icons.Filled.PersonAdd, allowButtonLabel(nearby.displayName)) }
                    }
                }
            }
        }
        s.joinApprovalStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

/** Remote invites on the Front Door: the switch, create form, one-time words, and the waiting card. */
@Composable
internal fun RemoteInviteFounderCard(vm: AppViewModel, s: UiState) {
    var role by remember { mutableStateOf(win.tinyweb.wire.EnrollApproval.ROLE_USER) }
    var kind by remember { mutableStateOf(win.tinyweb.wire.EnrollApproval.KIND_RESIDENT) }
    var sponsorHex by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(s.remoteInviteStatus?.inviteId, s.remoteInviteWords) {
        if (s.remoteInviteStatus != null && s.remoteInviteWords == null) {
            while (true) { delay(5_000); vm.remoteInvites.refreshRemoteInviteStatus() }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.remoteInvites.hideRemoteInviteWords() } }
    fun copyLink(link: String) {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("TinyWeb invite link", link))
    }
    fun shareLink(link: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, link)
        }
        context.startActivity(android.content.Intent.createChooser(intent, "Share invite link"))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Invite someone remotely", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            s.remoteInviteError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            val status = s.remoteInviteStatus
            val words = s.remoteInviteWords
            val link = s.remoteInviteLink
            if (status != null) {
                if (words != null && link != null) {
                    RemoteInviteWordsCard(words, link, onCopy = { copyLink(link) }, onShare = { shareLink(link) }, onHide = { vm.remoteInvites.hideRemoteInviteWords() })
                } else {
                    Text("Waiting for them to join", fontWeight = FontWeight.SemiBold)
                    status.role?.let { Text("Role: ${familyRoleDisplayName(it)}", style = MaterialTheme.typography.bodyMedium) }
                    status.membershipKind?.let {
                        Text("Kind: ${win.tinyweb.wire.RemoteInviteKind.fromWire(it)?.displayName ?: it}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (status.role == "fledgling") status.sponsor?.let {
                        Text("Sponsor: ${vm.memberDisplayName(it)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    status.expiresAt?.let {
                        Text(win.tinyweb.wire.RemoteInvite.expiryText(it, System.currentTimeMillis() / 1000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Wrong-word attempts so far: ${status.failedAttempts} of ${status.failedAttemptsMax}", style = MaterialTheme.typography.bodyMedium)
                    if (link != null) {
                        Text(link, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { copyLink(link) }) { Text("Copy Link") }
                            OutlinedButton(onClick = { shareLink(link) }) { Text("Share") }
                        }
                    }
                    OutlinedButton(onClick = { vm.remoteInvites.refreshRemoteInviteStatus() }, enabled = !s.isRemoteInviteBusy, modifier = Modifier.fillMaxWidth()) { Text("Check again") }
                }
                Button(
                    onClick = { vm.remoteInvites.cancelRemoteInvite() }, enabled = !s.isRemoteInviteBusy, modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Cancel invite") }
            } else if (words != null && link != null) {
                RemoteInviteWordsCard(words, link, onCopy = { copyLink(link) }, onShare = { shareLink(link) }, onHide = { vm.remoteInvites.hideRemoteInviteWords() })
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow remote invites", Modifier.weight(1f))
                    Switch(
                        checked = s.remoteAddEnabled == true,
                        onCheckedChange = { vm.remoteInvites.setRemoteAdd(it) },
                        enabled = !s.isRemoteInviteBusy && Capability.CHANGE in s.remoteAddCan,
                    )
                }
                Text(
                    if (s.remoteAddEnabled == true) "Remote invites are on. Someone with the link and the 3 words can join."
                    else "Remote invites are off. Turn this on to invite someone who is not here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.remoteAddEnabled == true) {
                    Text("Who are you inviting?", fontWeight = FontWeight.SemiBold)
                    win.tinyweb.wire.EnrollApproval.offeredRoles.forEach { value ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = role == value, onClick = { role = value }, enabled = !s.isRemoteInviteBusy)
                            Text(familyRoleDisplayName(value))
                        }
                    }
                    win.tinyweb.wire.EnrollApproval.offeredKinds.forEach { value ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = kind == value, onClick = { kind = value }, enabled = !s.isRemoteInviteBusy)
                            Text(membershipKindDisplayName(value))
                        }
                    }
                    if (role == win.tinyweb.wire.EnrollApproval.ROLE_FLEDGLING) {
                        Text("Sponsor", fontWeight = FontWeight.SemiBold)
                        if (sponsorHex.isEmpty()) Text("Pick a sponsor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        vm.remoteInvites.remoteInviteSponsors().forEach { entry ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = sponsorHex.equals(entry.memberHex, ignoreCase = true),
                                    onClick = { sponsorHex = entry.memberHex },
                                    enabled = !s.isRemoteInviteBusy,
                                )
                                Text(vm.memberDisplayName(entry.memberHex))
                            }
                        }
                    }
                    Button(
                        onClick = { vm.remoteInvites.createRemoteInvite(role, kind, sponsorHex.ifEmpty { null }) },
                        enabled = !s.isRemoteInviteBusy && win.tinyweb.wire.EnrollApproval.pickError(
                            role, kind, sponsorHex.ifEmpty { null },
                        ) == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Create invite") }
                }
            }
        }
    }
}

@Composable
private fun RemoteInviteWordsCard(words: List<String>, link: String, onCopy: () -> Unit, onShare: () -> Unit, onHide: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tell them these 3 words by voice", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            words.forEach { word ->
                Card { Text(word, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) }
            }
        }
        Text(
            "Tell them by voice, never in the link. The words cannot be shown again after you leave this screen — if lost, cancel and reissue.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
        Text("Send them this link by text:", fontWeight = FontWeight.SemiBold)
        Text(link, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCopy) { Text("Copy Link") }
            OutlinedButton(onClick = onShare) { Text("Share") }
        }
        OutlinedButton(onClick = onHide, modifier = Modifier.fillMaxWidth()) { Text("I have told them — hide words") }
    }
}
