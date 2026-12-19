package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Capability
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.RemoteInvite
import win.tinyweb.wire.RemoteInviteLinkCodec

/** Inviting someone who is far away, with a link and three words. */
class RemoteInvitesController internal constructor(private val host: FeatureHost, private val boxUrl: () -> String) {

    private val state: UiState get() = host.state.value

    /** Sponsors for the fledgling picker: every roster member. */
    fun remoteInviteSponsors(): List<NodeFamilyRole> = state.familyRoles

    fun loadRemoteInviteState() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            host.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
            try {
                val remoteAdd = withContext(Dispatchers.IO) { host.client().remoteAdd(id) }
                host.update { it.copy(remoteAddEnabled = remoteAdd.enabled, remoteAddCan = remoteAdd.can) }
            } catch (e: Exception) {
                host.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
                return@launch
            } finally {
                host.update { it.copy(isRemoteInviteBusy = false) }
            }
            if (Capability.INVITE in state.remoteAddCan) refreshRemoteInviteStatus()
        }
    }

    fun refreshRemoteInviteStatus() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            try {
                val status = withContext(Dispatchers.IO) { host.client().remoteInviteStatus(id) }
                val invite = status.invite
                val sealed = invite?.sealedPayload
                host.update {
                    it.copy(
                        remoteInviteStatus = invite,
                        remoteAddEnabled = status.remoteAddEnabled,
                        remoteInviteLink = if (invite != null && sealed != null) {
                            val boxUrl = boxUrl()
                            RemoteInviteLinkCodec.buildLink(boxUrl, invite.inviteId, sealed)
                        } else it.remoteInviteLink,
                    )
                }
            } catch (e: Exception) {
                if (e is NodeHttpException && e.statusCode == 404) {
                    host.update { it.copy(remoteInviteStatus = null) }
                    return@launch
                }
                // A status refresh failure keeps the last known card.
                if (state.remoteInviteStatus == null) {
                    host.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
                }
            }
        }
    }

    fun setRemoteAdd(enabled: Boolean) {
        host.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
        host.request(
            failing = { e ->
                host.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
            },
            always = {
                host.update { it.copy(isRemoteInviteBusy = false) }
            },
        ) { id ->
            val stored = withContext(Dispatchers.IO) { host.client().setRemoteAdd(id, enabled) }
            host.update { it.copy(remoteAddEnabled = stored.enabled) }
        }
    }

    fun createRemoteInvite(role: String, kind: String, sponsorHex: String?) {
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(role, kind, sponsorHex)
        if (pickError != null) {
            host.update { it.copy(remoteInviteError = pickError) }
            return
        }
        host.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
        host.request(
            failing = { e ->
                host.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
                if (e is NodeHttpException && e.statusCode == 409) refreshRemoteInviteStatus()
            },
            always = {
                host.update { it.copy(isRemoteInviteBusy = false) }
            },
        ) { id ->
            val prepared = withContext(Dispatchers.IO) {
                val c = host.client()
                val householdId = try { c.remoteInviteStatus(id).householdId } catch (e: Exception) { null }
                    ?.takeIf { it.isNotBlank() } ?: id.memberHex()
                val boxUrl = boxUrl()
                val p = RemoteInvite.prepareInvite(
                    id, role, kind, sponsorHex, householdId, boxUrl,
                    System.currentTimeMillis() / 1000,
                )
                c.issueRemoteInvite(id, p.body)
                p
            }
            host.update {
                it.copy(
                    remoteInviteWords = prepared.words, remoteInviteLink = prepared.link,
                    remoteInviteStatus = prepared.record,
                )
            }
        }
    }

    fun cancelRemoteInvite() {
        val inviteId = state.remoteInviteStatus?.inviteId ?: return
        host.update { it.copy(isRemoteInviteBusy = true, remoteInviteError = null) }
        host.request(
            failing = { e ->
                host.update { it.copy(remoteInviteError = remoteBoxMessage(e)) }
            },
            always = {
                host.update { it.copy(isRemoteInviteBusy = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) { host.client().cancelRemoteInvite(id, inviteId) }
            host.update { it.copy(remoteInviteStatus = null, remoteInviteLink = null, remoteInviteWords = null) }
        }
    }

    fun hideRemoteInviteWords() = host.update { it.copy(remoteInviteWords = null) }
}
