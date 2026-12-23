package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Capability
import win.tinyweb.wire.ClanConfig
import win.tinyweb.wire.NeighborhoodFounding
import win.tinyweb.wire.NeighborhoodMemberFamily
import win.tinyweb.wire.NeighborhoodMemberRow
import win.tinyweb.wire.NeighborhoodUrls
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Neighborhood
import win.tinyweb.wire.NeighborhoodGuestVisit
import win.tinyweb.wire.EntryCode

/** One neighborhood, seen from this family: its member families, its street, knocks and visits. */
class NeighborhoodController internal constructor(private val host: FeatureHost, private val ties: NeighborhoodTies, private val actions: NeighborhoodActions) {

    private val state: UiState get() = host.state.value

    fun neighborhoodName(): String? = state.cachedClanConfig?.neighborhoodName

    /** Whether this family may withdraw: the box grants it on an active member row. */
    fun canWithdrawFromNeighborhood(): Boolean =
        state.neighborhoodMembers.any { it.status == "active" && Capability.WITHDRAW in it.can }

    /** Local-forget wording: the neighborhood founder sees the dissolve wording; the behavior is identical. */
    fun forgetNeighborhoodButtonTitle(): String =
        if (Capability.APPROVE_FAMILIES in state.neighborhoodCan) "Dissolve neighborhood"
        else "Delete this neighborhood from this phone"

    /**
     * What one surface may show or do with the member families. The
     * neighborhood home only shows who is in the neighborhood; the
     * Front Door carries the management. The single owner of every
     * display gate (invite, remove, withdraw, dissolve/forget) is
     * [NeighborhoodMembersViewState.make]; views read it and
     * re-implement nothing.
     */
    fun membersViewState(surface: NeighborhoodMembersSurface): NeighborhoodMembersViewState =
        NeighborhoodMembersViewState.make(
            members = state.neighborhoodMembers,
            neighborhoodCan = state.neighborhoodCan,
            myPubkeyHex = state.identity?.memberHex(),
            canWithdraw = canWithdrawFromNeighborhood(),
            forgetButtonTitle = forgetNeighborhoodButtonTitle(),
            hasLocalNeighborhood = host.neighborhoodUrl != null,
            surface = surface,
        )

    fun streetHouses(): List<StreetHouse> {
        if (!state.isClanSpace()) return emptyList()
        val mine = ties.householdFounder()
        return StreetViewModel.houses(state.neighborhoodMembers, state.cachedClanConfig, mine)
    }

    fun streetHouse(forFounderPubkey: String): StreetHouse? =
        StreetViewModel.house(forFounderPubkey, streetHouses())

    fun loadNeighborhoodMembers() {
        if (!state.isClanSpace()) {
            host.update {
                it.copy(neighborhoodMembers = emptyList(), cachedClanConfig = null, neighborhoodMembersError = null)
            }
            return
        }
        val id = host.identity() ?: return
        val familyId = host.family()?.id ?: return
        fun currentFamily() = host.family()?.id == familyId
        host.scope.launch {
            host.update { it.copy(neighborhoodMembersError = null) }
            try {
                val membersReply = withContext(Dispatchers.IO) { host.client().neighborhoodMembers(id) }
                val clanReply = withContext(Dispatchers.IO) { host.client().neighborhoodClan(id) }
                // Both lists count: either one showing this family proves it is still in.
                val url = host.neighborhoodUrl
                if (url != null && NeighborhoodFounding.isGone(clanReply.clanConfig, membersReply.members + clanReply.members, ties.householdFounder())) {
                    ties.forgetHere(
                        url,
                        "That neighborhood is no longer on your box, so it has been removed from this phone. You can start a new neighborhood or join one again from the Front Door.",
                    )
                    return@launch
                }
                val members = if (membersReply.members.isEmpty()) {
                    clanReply.members.ifEmpty { membersReply.members }
                } else {
                    membersReply.members
                }
                if (!currentFamily()) return@launch
                host.update {
                    it.copy(
                        neighborhoodMembers = members,
                        neighborhoodCan = membersReply.can,
                        cachedClanConfig = clanReply.clanConfig ?: it.cachedClanConfig,
                        neighborhoodMembersError = null,
                    )
                }
                completePendingAdmissions(id, membersReply.can, members)
                refreshHostPendingVisits()
            } catch (e: Exception) {
                if (!currentFamily()) return@launch
                host.update {
                    it.copy(neighborhoodMembersError = remoteBoxMessage(e))
                }
            }
        }
    }

    /** Knocks waiting at this family's door that this person may answer. */
    internal fun refreshHostPendingVisits() {
        val id = host.identity() ?: return
        // Knocks at the door are addressed to the family by its founder's
        // key; with the founder unknown there is no door to ask about.
        val hostFounder = ties.householdFounder()
        if (hostFounder == null) {
            host.update { it.copy(hostPendingVisits = emptyList()) }
            return
        }
        host.scope.launch {
            try {
                val visits = withContext(Dispatchers.IO) {
                    host.client().neighborhoodVisitsByHost(id, hostFounder)
                }
                host.update {
                    it.copy(hostPendingVisits = visits.filter { v -> v.status == "pending" && Capability.DECIDE in v.can })
                }
            } catch (_: Exception) {
                host.update { it.copy(hostPendingVisits = emptyList()) }
            }
        }
    }

    fun openStreet() {
        host.update { it.copy(screen = Screen.STREET) }
        loadNeighborhoodMembers()
    }

    fun openStreetHouse(founderHex: String) {
        host.update {
            it.copy(screen = Screen.STREET_HOUSE, streetFounderHex = founderHex, streetVisit = null, streetVisitError = null)
        }
        loadNeighborhoodMembers()
        val house = streetHouse(founderHex)
        if (house != null && house.isVisitable) {
            knockOnHouse(founderHex)
        }
    }

    fun knockOnHouse(hostHouseholdFounderHex: String) {
        // The knock names this family by its founder's key, never this
        // phone's in its place: for a parent or kid that names no family
        // and the box refuses the knock.
        val visitorFounder = ties.householdFounder()
        if (visitorFounder == null) {
            host.update { it.copy(streetVisitError = FAMILY_NOT_LOADED_FOR_KNOCK) }
            return
        }
        if (hostHouseholdFounderHex.equals(visitorFounder, ignoreCase = true)) return
        host.update { it.copy(streetVisitBusy = true, streetVisitError = null) }
        host.request(
            failing = { e ->
                host.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitError = HumanError.forThrowable(e),
                    )
                }
            },
        ) { id ->
            val knockedAt = System.currentTimeMillis() / 1000
            val sig = withContext(Dispatchers.Default) {
                Neighborhood.signKnock(id, id.memberHex(), visitorFounder, hostHouseholdFounderHex, knockedAt)
            }
            val body = Neighborhood.knockBody(id.memberHex(), visitorFounder, hostHouseholdFounderHex, knockedAt, sig)
            val visit = withContext(Dispatchers.IO) { host.client().neighborhoodVisitKnock(id, body) }
            host.update { it.copy(streetVisit = visit, streetVisitBusy = false, streetVisitNotice = null) }
        }
    }

    fun admitHostVisit(visit: NeighborhoodGuestVisit) {
        host.update { it.copy(streetVisitBusy = true, streetVisitNotice = null) }
        host.request(
            failing = { e ->
                host.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitNotice = HumanError.forThrowable(e),
                    )
                }
            },
        ) { id ->
            val admittedAt = System.currentTimeMillis() / 1000
            val sig = withContext(Dispatchers.Default) { Neighborhood.signAdmit(id, visit, admittedAt, null) }
            val body = Neighborhood.admitBody(visit.visitId, admittedAt, sig, null)
            withContext(Dispatchers.IO) { host.client().neighborhoodVisitAdmit(id, body) }
            host.update { it.copy(streetVisitBusy = false, streetVisitNotice = "Guest admitted for the day.") }
            loadNeighborhoodMembers()
        }
    }

    fun denyHostVisit(visit: NeighborhoodGuestVisit) {
        host.update { it.copy(streetVisitBusy = true, streetVisitNotice = null) }
        host.request(
            failing = { e ->
                host.update {
                    it.copy(
                        streetVisitBusy = false,
                        streetVisitNotice = HumanError.forThrowable(e),
                    )
                }
            },
        ) { id ->
            withContext(Dispatchers.IO) { host.client().neighborhoodVisitDeny(id, visit.visitId) }
            host.update { it.copy(streetVisitBusy = false, streetVisitNotice = "Knock declined.") }
            loadNeighborhoodMembers()
        }
    }

    /**
     * The founder-approval half of the join, owned by this phone (the
     * only holder of the neighborhood founder's member key): sign the
     * admit digest and POST it to the hood dataset's
     * `/neighborhood/admit`, the only writer of the pending admission
     * row. Re-issuing is safe: the endpoint refreshes a still-pending
     * row (mirrors iOS `admitHousehold`).
     */
    private suspend fun admitHousehold(id: Identity, neighborhoodId: String, householdFounderHex: String) {
        refuseIf(withContext(Dispatchers.IO) {
            host.client().admitNeighborhoodMember(id, NeighborhoodFounding.admitBody(id, neighborhoodId, householdFounderHex, nowSeconds()))
        })
    }

    /**
     * Completion on load: an outgoing invite to THIS neighborhood that
     * the family's own box took, naming a household with no member row
     * here yet, is a half-finished invite action (the admission step is
     * the retry, same owner, same step — not a second mechanism),
     * whether or not that family has accepted already. An invite sent as
     * a link waits for the founder ([FrontDoorController.approveFamily]).
     * Only the neighborhood founder's phone attempts it.
     */
    private suspend fun completePendingAdmissions(id: Identity, can: win.tinyweb.wire.Capabilities, members: List<NeighborhoodMemberRow>) {
        if (Capability.APPROVE_FAMILIES !in can) return
        val inbox = try {
            withContext(Dispatchers.IO) { ties.clientAt(ties.primaryBase()).frontDoorInbox(id) }
        } catch (_: Exception) {
            return
        }
        val here = NeighborhoodUrls.datasetOf(ties.baseUrl()) ?: NeighborhoodUrls.DEFAULT_DATASET
        var admittedAny = false
        for (invite in inbox.outgoing) {
            // A founder may have several neighborhoods, and all their invites are in one list.
            if (invite.foundingDataset != here) continue
            val founderHex = invite.invitedHouseholdFounderPubkey?.trim()?.ifEmpty { null } ?: continue
            val name = invite.invitedHouseholdName?.trim()?.ifEmpty { null } ?: continue
            if (invite.status != "delivered" && !(invite.awaitsFounder && invite.transport == "direct")) continue
            if (members.any { it.householdFounderPubkey.equals(founderHex, ignoreCase = true) }) continue
            try {
                admitHousehold(id, invite.neighborhoodId, founderHex)
                admittedAny = true
            } catch (e: Exception) {
                host.update {
                    it.copy(foundingError = "An invite you sent names $name, but its admission did not complete, so that family is not in yet. ${e.message ?: remoteBoxMessage(e)}")
                }
                return
            }
        }
        if (admittedAny) {
            try {
                val reply = withContext(Dispatchers.IO) { host.client().neighborhoodMembers(id) }
                host.update { it.copy(neighborhoodMembers = reply.members, neighborhoodCan = reply.can) }
            } catch (_: Exception) {
                // The admission landed; the roster refresh can lag.
            }
        }
    }

    /**
     * Invites the family whose box is [rawTarget] to THIS neighborhood. Only
     * the address is asked for. The neighborhood is asked first who may
     * invite: the family's own box, which sends it, does not know.
     */
    fun inviteFamilyToNeighborhood(rawTarget: String) = actions.run({ copy(foundingError = it) }) { id ->
        val target = NeighborhoodUrls.normalize(rawTarget).ifEmpty { refuse("Enter the other family’s box address.") }
        if (!EntryCode.isValidNodeUrl(target)) refuse("That box address is not an https:// box address. Check the address and try again.")
        if (!state.isClanSpace()) refuse("Choose which neighborhood to invite them to.")
        val hoodBase = ties.baseUrl()
        host.update { it.copy(foundingInvite = null) }
        val clan = withContext(Dispatchers.IO) { host.client().neighborhoodClan(id) }
        val config = clan.clanConfig ?: refuse("Found a neighborhood on your box first.")
        if (Capability.APPROVE_FAMILIES !in clan.can) throw BoxRefusal("Only the neighborhood founder can send invites.")
        host.update { it.copy(cachedClanConfig = config) }
        val (built, reply) = withContext(Dispatchers.IO) {
            val members = clan.members.ifEmpty { host.client().neighborhoodMembers(id).members }
            val built = NeighborhoodFounding.buildInvite(
                id, config.neighborhoodName, config.neighborhoodId, NeighborhoodUrls.datasetOf(hoodBase) ?: NeighborhoodUrls.DEFAULT_DATASET,
                foundingBoxUrl = ties.primaryBase(), targetBoxUrl = target,
                memberFamilies = members.filter { it.isCurrent }.map { NeighborhoodMemberFamily(it.householdFounderPubkey, it.householdName) },
                nowSeconds = nowSeconds(),
            )
            built to ties.clientAt(ties.primaryBase()).inviteToNeighborhood(id, built.body)
        }
        refuseIf(reply.error)
        // Founder admission, in the same action (mirrors iOS): when
        // the invite reply names the invited household (the founding
        // box learned it from the delivery response), this phone
        // completes the approval the household's accept will check
        // for. An invite naming no household (direct delivery
        // failed; words transport) admits nobody and the words UX
        // below stands unchanged. A failed admission after a sent
        // invite is an honest error, never the success notice.
        val invitedFounder = reply.invitedHouseholdFounderPubkey?.trim()?.ifEmpty { null }
        if (invitedFounder != null) {
            try {
                admitHousehold(id, config.neighborhoodId, invitedFounder)
            } catch (e: Exception) {
                throw BoxRefusal("The invite was sent to $target, but the admission did not complete, so that family is not in yet. ${e.message ?: remoteBoxMessage(e)}")
            }
        }
        if (reply.transport == "direct" && reply.delivered) {
            host.update { it.copy(foundingNotice = "Invite sent to $target. Delivered to their Front Door inbox. They can accept or decline there.") }
        } else {
            host.update { it.copy(foundingInvite = built, foundingNotice = "Could not deliver directly. Share the link and three words below.") }
        }
        // The sent list is on the family's own door.
        ties.reloadFrontDoor()
        loadNeighborhoodMembers()
    }

    fun removeNeighborhoodFamily(row: NeighborhoodMemberRow) = actions.run({ copy(neighborhoodMembersError = it) }) { id ->
        val peerNode = withContext(Dispatchers.IO) { peerNodePubkey(id, row) }
        val hood = loadedNeighborhood()
        refuseIf(withContext(Dispatchers.IO) {
            host.client().removeNeighborhoodFamily(id, NeighborhoodFounding.removeBody(id, hood.neighborhoodId, row.householdFounderPubkey, nowSeconds(), peerNode))
        })
        if (peerNode == null) host.update {
            it.copy(neighborhoodMembersNotice = "Removed ${row.householdName}. This phone does not know that family’s box node key, so the founding box could not unpair it directly; the removal still applies and the removed box drops itself when it sees it.")
        }
        loadNeighborhoodMembers()
    }

    /** The key of a member family's box, asked of the box its invitation went to; null when unknown. */
    private fun peerNodePubkey(id: Identity, row: NeighborhoodMemberRow): String? = try {
        val target = ties.clientAt(ties.primaryBase()).frontDoorInbox(id).outgoing
            .firstOrNull { it.invitedHouseholdFounderPubkey.equals(row.householdFounderPubkey, ignoreCase = true) }?.targetBoxUrl
        // Another family's box: unsigned, and not under this box's pin.
        target?.ifEmpty { null }?.let { NodeClient(it, BuildConfig.TW_DEV_KEY).nodeInfo().nodePubkey?.ifEmpty { null } }
    } catch (e: Exception) {
        android.util.Log.w("TinyWeb", "neighborhood: the other family's box key is not known: ${HumanError.detail(e)}")
        null
    }

    /** Which neighborhood this is: what leaving it or removing a family is signed for. */
    private fun loadedNeighborhood(): ClanConfig = state.cachedClanConfig
        ?: refuse("The neighborhood's details are still loading. Try again in a moment.")

    fun withdrawFromNeighborhood() = actions.run({ copy(neighborhoodMembersError = it) }) { id ->
        val hood = loadedNeighborhood()
        refuseIf(withContext(Dispatchers.IO) {
            host.client().withdrawFromNeighborhood(id, NeighborhoodFounding.withdrawBody(id, hood.neighborhoodFounderPubkey, hood.neighborhoodId, nowSeconds()))
        })
        host.update { it.copy(neighborhoodMembersNotice = "Your family withdrew from the neighborhood.") }
        loadNeighborhoodMembers()
    }

    /**
     * Takes this neighborhood off this phone, box or no box. The box is
     * told afterwards if it can be; its answer changes nothing here.
     */
    fun forgetNeighborhoodLocally() {
        val url = host.neighborhoodUrl ?: return
        val id = host.identity() ?: return
        val named = (state.cachedClanConfig?.neighborhoodName ?: ties.savedName(url))
            ?.let { "“$it”" } ?: "The neighborhood"
        val hood = state.cachedClanConfig
        val box = try { host.client() } catch (e: Exception) { null }
        ties.forgetHere(url, "$named has been removed from this phone. You can start a new neighborhood or join one again from the Front Door.")
        if (hood != null && box != null) ties.phoneScope.launch(Dispatchers.IO) {
            try { box.withdrawFromNeighborhood(id, NeighborhoodFounding.withdrawBody(id, hood.neighborhoodFounderPubkey, hood.neighborhoodId, nowSeconds())) }
            catch (e: Exception) { android.util.Log.w("TinyWeb", "neighborhood: the box was not told it was forgotten: ${HumanError.detail(e)}") }
        }
    }
}

/** Where a member-families list is being shown (mirrors iOS `NeighborhoodMembersSurface`). */
enum class NeighborhoodMembersSurface {
    NEIGHBORHOOD_HOME,
    FRONT_DOOR,
}

/**
 * What one surface may show or do with the member families (mirrors
 * iOS `NeighborhoodMembersViewState`). Pure and total: the gates that
 * used to live inline in the Front Door view body (per-row remove,
 * withdraw, invite, dissolve/forget title) live here, owned by the
 * neighborhood model surface, so the home and the Front Door cannot
 * drift apart. The actions themselves stay on [NeighborhoodController]
 * (`inviteFamilyToNeighborhood`, `removeNeighborhoodFamily`,
 * `withdrawFromNeighborhood`, `forgetNeighborhoodLocally`) — this
 * state only decides which controls a surface exposes. Hex keys are
 * compared case-insensitively, as everywhere else on Android.
 */
data class NeighborhoodMembersViewState(
    val members: List<NeighborhoodMemberRow>,
    val removableMembers: List<NeighborhoodMemberRow>,
    val canInvite: Boolean,
    val canWithdraw: Boolean,
    val forgetButtonTitle: String?,
    val showsManagement: Boolean,
) {
    fun canRemove(row: NeighborhoodMemberRow): Boolean = removableMembers.contains(row)

    companion object {
        fun make(
            members: List<NeighborhoodMemberRow>,
            neighborhoodCan: win.tinyweb.wire.Capabilities,
            myPubkeyHex: String?,
            canWithdraw: Boolean,
            forgetButtonTitle: String,
            hasLocalNeighborhood: Boolean,
            surface: NeighborhoodMembersSurface,
        ): NeighborhoodMembersViewState {
            // Removed families are hidden everywhere the member list is
            // shown; their tombstone stays in the stored roster.
            val displayMembers = members.filter { it.status != "removed" }
            if (surface != NeighborhoodMembersSurface.FRONT_DOOR) {
                return NeighborhoodMembersViewState(
                    members = displayMembers,
                    removableMembers = emptyList(),
                    canInvite = false,
                    canWithdraw = false,
                    forgetButtonTitle = null,
                    showsManagement = false,
                )
            }
            return NeighborhoodMembersViewState(
                members = displayMembers,
                removableMembers = displayMembers.filter { row ->
                    Capability.REMOVE in row.can &&
                        !row.householdFounderPubkey.equals(myPubkeyHex, ignoreCase = true) &&
                        row.isCurrent
                },
                canInvite = Capability.APPROVE_FAMILIES in neighborhoodCan,
                canWithdraw = canWithdraw,
                forgetButtonTitle = forgetButtonTitle.takeIf { hasLocalNeighborhood },
                showsManagement = true,
            )
        }
    }
}
