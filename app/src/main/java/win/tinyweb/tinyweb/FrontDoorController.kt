package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Capability
import win.tinyweb.wire.FrontDoorInvite
import win.tinyweb.wire.NeighborhoodFounding
import win.tinyweb.wire.NeighborhoodUrls
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.RemoteInviteLinkCodec

/** The family's front door onto neighborhoods: starting one, invitations, and telling them who is in the family. */
class FrontDoorController internal constructor(private val host: FeatureHost, private val ties: NeighborhoodTies, private val actions: NeighborhoodActions) {

    private val state: UiState get() = host.state.value

    /**
     * Starts a neighborhood on this family's box. A family with no name is
     * named first, with [typedFamilyName]; if the box refuses the name,
     * nothing is founded.
     */
    fun foundNeighborhood(rawName: String, typedFamilyName: String?) = actions.run({ copy(foundingError = it) }) { id ->
        val name = rawName.trim().ifEmpty { refuse("Enter a neighborhood name.") }
        val familyName = when (val plan = FoundingName.plan(state.householdName, typedFamilyName)) {
            is FoundingName.Saved -> plan.name
            is FoundingName.Refused -> refuse(plan.message)
            is FoundingName.SaveFirst -> saveFamilyName(id, plan.name)
        }
        val founded = withContext(Dispatchers.IO) {
            ties.clientAt(ties.primaryBase()).foundNeighborhood(id, NeighborhoodFounding.foundBody(id, name, familyName, nowSeconds()))
        }
        refuseIf(founded.error)
        val dataset = founded.dataset ?: refuse("The box did not confirm the neighborhood was created.")
        val hoodBase = NeighborhoodUrls.hoodBase(ties.primaryBase(), dataset)
        host.updateFamily { it.joining(hoodBase, name) }
        host.update { it.copy(foundingNotice = "“$name” is ready.") }
        ties.reloadMembers(hoodBase)
    }

    private suspend fun saveFamilyName(id: Identity, name: String): String {
        val stored = try {
            withContext(Dispatchers.IO) { ties.clientAt(ties.primaryBase()).setHouseholdConfigFull(id, null, name) }
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            refuse("Could not save your family name: ${remoteBoxMessage(e)}")
        }
        val saved = (householdNameAdmission(stored.householdName) as? HouseholdNameAdmission.Accepted)?.name ?: name
        host.updateFamily { it.copy(householdName = saved) }
        host.update { it.copy(householdName = saved) }
        return saved
    }

    fun loadFrontDoorInbox() {
        if (Capability.REPRESENT_FAMILY !in state.houseCan) return
        host.scope.launch { loadFrontDoorInboxInternal(host.identity() ?: return@launch) }
    }

    private suspend fun loadFrontDoorInboxInternal(id: Identity) {
        try {
            val inbox = withContext(Dispatchers.IO) { ties.clientAt(ties.primaryBase()).frontDoorInbox(id) }
            host.update { it.copy(frontDoorInbox = inbox, frontDoorInboxError = null) }
        } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            host.update { it.copy(frontDoorInbox = null, frontDoorInboxError = remoteBoxMessage(e)) }
        }
    }

    fun acceptFrontDoorInvite(invite: FrontDoorInvite) = actions.run({ copy(foundingError = it) }) { id ->
        if (invite.invitedHouseholdName.isNullOrBlank()) refuse("This invitation does not name your household, so it cannot be accepted.")
        val (roles, rosterAt) = freshRoles(id)
        val joined = withContext(Dispatchers.IO) {
            ties.clientAt(ties.primaryBase()).acceptFrontDoorInvite(id, NeighborhoodFounding.acceptBody(id, invite, nowSeconds(), roles, rosterAt))
        }
        refuseIf(joined.error)
        // This box's own name for it; the invite carries the founding box's.
        val dataset = joined.dataset ?: refuse("The box did not confirm where the neighborhood is.")
        val hoodBase = NeighborhoodUrls.hoodBase(ties.primaryBase(), dataset)
        host.updateFamily { it.joining(hoodBase, invite.neighborhoodName) }
        val notice = when {
            joined.awaitsFounder -> "You accepted “${invite.neighborhoodName}”. It opens once its founder approves your family."
            joined.synced -> "You joined “${invite.neighborhoodName}”."
            else -> "You joined “${invite.neighborhoodName}”. It is still arriving from the other family's box."
        }
        host.update { it.copy(foundingNotice = notice) }
        loadFrontDoorInboxInternal(id)
        if (joined.synced) ties.reloadMembers(hoodBase)
    }

    /** Also takes back an acceptance the neighborhood's founder has not approved yet. */
    fun declineFrontDoorInvite(invite: FrontDoorInvite) = actions.run({ copy(foundingError = it) }) { id ->
        val declined = withContext(Dispatchers.IO) {
            ties.clientAt(ties.primaryBase()).declineFrontDoorInvite(id, NeighborhoodFounding.declineBody(id, invite, nowSeconds()))
        }
        refuseIf(declined.error)
        declined.dataset?.let { given -> host.updateFamily { it.leaving(NeighborhoodUrls.hoodBase(ties.primaryBase(), given)) } }
        host.update { it.copy(foundingNotice = "Declined the invitation to “${invite.neighborhoodName}”.") }
        loadFrontDoorInboxInternal(id)
    }

    /**
     * The neighborhood founder's yes to a family that accepted first. A link
     * and its words may have been passed on, so the founder reads the name
     * and decides; a family whose own box took the invite is approved
     * without asking (`completePendingAdmissions`).
     */
    fun approveFamily(invite: FrontDoorInvite) = actions.run({ copy(foundingError = it) }) { id ->
        val family = invite.invitedHouseholdFounderPubkey?.trim()?.ifEmpty { null }
        val name = invite.invitedHouseholdName?.trim()?.ifEmpty { null }
        if (family == null || name == null) refuse("The box does not say which family accepted, so it cannot be approved.")
        val hoodBase = NeighborhoodUrls.hoodBase(ties.primaryBase(), invite.foundingDataset)
        refuseIf(withContext(Dispatchers.IO) {
            ties.clientAt(hoodBase).admitNeighborhoodMember(id, NeighborhoodFounding.admitBody(id, family, name, nowSeconds()))
        })
        host.update { it.copy(foundingNotice = "You approved $name for “${invite.neighborhoodName}”.") }
        loadFrontDoorInboxInternal(id)
        ties.reloadMembers(hoodBase)
    }

    /**
     * Adds an invitation that came by hand to this family's inbox, opened
     * with its three words: from the pasted link, the link the app was
     * opened with, or one already waiting in the inbox.
     */
    fun redeemFoundingInvite(rawLink: String, rawWords: String, onAdded: () -> Unit = {}) = actions.run({ copy(foundingError = it) }) { id ->
        val words = rawWords.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) refuse("Enter the three words from the invite.")
        if (words.size != 3) refuse("Enter exactly three words.")
        val link = if (rawLink.isBlank()) state.remoteJoinLink else try {
            RemoteInviteLinkCodec.parse(rawLink)
        } catch (e: Exception) {
            refuse("That is not a complete founding invite link. Paste the whole received link and try again.")
        }
        val stored = state.frontDoorInbox?.incoming?.firstOrNull { !it.sealedPayload.isNullOrEmpty() }
        val opened = when {
            link != null -> NeighborhoodFounding.openLink(link, words)
                ?: refuse("That link could not be opened with these words, or it does not carry the founding invite details. Paste the received founding link and check the three words.")
            stored != null -> NeighborhoodFounding.openStored(stored, words)
                ?: refuse("The stored invite is missing founding details, so it cannot be redeemed. Paste the received founding link instead.")
            else -> refuse("Paste the received founding invite link first, then the three words.")
        }
        refuseIf(withContext(Dispatchers.IO) {
            ties.clientAt(ties.primaryBase()).redeemFrontDoorInvite(id, opened.invite.body(opened.wordKeyHex))
        })
        host.update { it.copy(foundingNotice = "Invite landed in your Front Door inbox.") }
        onAdded()
        loadFrontDoorInboxInternal(id)
    }

    private var lastRosterUpdatedAt = 0L

    /** Who is in the family, asked of the box just now, and a time to sign it at that is newer than any before. */
    private suspend fun freshRoles(id: Identity): Pair<List<NodeFamilyRole>, Long> {
        val roles = withContext(Dispatchers.IO) { ties.clientAt(ties.primaryBase()).familyRoles(id) }
        ties.keepRoles(roles)
        lastRosterUpdatedAt = maxOf(nowSeconds(), lastRosterUpdatedAt + 1)
        return roles to lastRosterUpdatedAt
    }

    /** Tells this family's neighborhoods who is in the family now (founder only); Retry comes here too. */
    fun pushFamilyRoster() { host.scope.launch { pushFamilyRosterInternal() } }

    /**
     * The roles are fetched again first. If that fails nothing is signed: a
     * neighborhood believes any newer list, so a stale one would let people
     * in or keep them out wrongly. A failure never undoes the family change.
     */
    internal suspend fun pushFamilyRosterInternal() {
        val id = host.identity() ?: return
        val all = ties.neighborhoods()
        if (all.isEmpty() || !ties.isFamilyFounder()) return
        host.update { it.copy(isRosterPushing = true) }
        val failure = try {
            val (roles, rosterAt) = freshRoles(id)
            val body = NeighborhoodFounding.rosterBody(id, roles, rosterAt)
            all.mapNotNull {
                try { withContext(Dispatchers.IO) { ties.clientAt(it.hoodBaseUrl).pushNeighborhoodRoster(id, body) } }
                catch (e: FamilyStoreOpenException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { remoteBoxMessage(e) }
            }.firstOrNull()
        } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); return } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            remoteBoxMessage(e)
        }
        host.update {
            it.copy(
                isRosterPushing = false,
                rosterPushError = failure?.let { why -> "Your family changed, but the neighborhood roster could not be updated: $why Tap Retry to push it again." },
            )
        }
    }
}
