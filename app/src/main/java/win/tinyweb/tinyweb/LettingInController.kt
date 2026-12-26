package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.Presence
import win.tinyweb.wire.PresenceFailure

/** What letting someone in needs from the rest of the family. */
internal interface BesideLettingIn {
    /** Null while this phone does not know its box. */
    fun boxUrl(): String?
    suspend fun loadHouseNow()
    fun askAgainIfRefused(e: Exception)
}

/** Letting someone nearby into this family: the code on screen, who is waiting, and the in-person approval. */
class LettingInController internal constructor(private val host: FeatureHost, private val beside: BesideLettingIn) {

    private val state: UiState get() = host.state.value

    private val bleScanner by lazy { PresenceScanner(host.app) }

    private var sightings: List<BleSighting> = emptyList()

    private val knownPending = LinkedHashMap<String, win.tinyweb.wire.PendingInfo>() // pending key (pairing code or code_hash) -> info

    /** QR the parent shows a joining person: the invite payload for the invite now on screen. */
    fun parentInvitePayload(): String? {
        val invite = state.parentInviteId ?: return null
        val node = beside.boxUrl() ?: return null
        return EntryCode.inviteString(node, invite)
    }

    private var invitePollJob: kotlinx.coroutines.Job? = null

    /**
     * "Let someone in" opened: reuse this family's current invite while it
     * is still fresh, minting a new one only when there is none or it has
     * aged past [PARENT_INVITE_LIFETIME_MS]. The invite is persisted per
     * family, so leaving and returning — or relaunching — keeps the same
     * invite while fresh. A successful approval does not consume it;
     * aging out is the only rotation.
     */
    fun openParentInvite() {
        val now = System.currentTimeMillis()
        val fam = host.family()
        val resolved = resolveParentInvite(fam?.parentInviteId, fam?.parentInviteCreatedAt ?: 0L, now) { EntryCode.newInviteId() }
        if (fam != null && (resolved.minted || fam.parentInviteId != resolved.id || fam.parentInviteCreatedAt != resolved.createdAtMillis)) {
            host.updateFamily { it.copy(parentInviteId = resolved.id, parentInviteCreatedAt = resolved.createdAtMillis) }
        }
        if (resolved.minted) {
            // Re-key the watched-pending set to the new invite: enrollments
            // tagged with the old invite can no longer be let in from here.
            val staleCodes = knownPending.filterValues { !it.inviteId.equals(resolved.id, ignoreCase = true) }.keys
            staleCodes.forEach { knownPending.remove(it) }
            host.update { it.copy(nearbyJoiners = emptyList(), expectedJoinerName = null) }
            bleScanner.setWatchedEnrollments(emptyList(), resolved.id)
        }
        host.update { it.copy(parentInviteId = resolved.id, parentInviteCreatedAt = resolved.createdAtMillis, joinApprovalStatus = null) }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent invite opened inviteIdPrefix=${resolved.id.take(8)} mintedNew=${resolved.minted} createdAt=${resolved.createdAtMillis}")
        startInvitePolling()
    }

    /** Plain-words caption for the invite now on screen, from its creation time. */
    fun parentInviteCaption(nowMillis: Long = System.currentTimeMillis()): String? {
        if (state.parentInviteId == null) return null
        return parentInviteCaption(state.parentInviteCreatedAt, nowMillis)
    }

    /**
     * "Let someone in" closed: stop polling and scanning only. The invite
     * and the watched-pending set keyed to it are kept, so a joiner who
     * scanned the code can still appear when the parent comes back.
     */
    fun closeParentInvite() {
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent invite closed, stopping pending poll and parent scanning")
        invitePollJob?.cancel(); invitePollJob = null
        stopParentPresence()
    }

    private fun startInvitePolling() {
        if (state.storeFatalMessage != null) return
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll started (ticks every 2 seconds) inviteIdPrefix=${state.parentInviteId?.take(8)}")
        invitePollJob?.cancel()
        invitePollJob = host.scope.launch {
            while (true) {
                try { refreshParentInvitePending() } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll tick failed, will retry on the next tick: ${e.message}", e) /* next tick retries */ }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    /** Key the pending list on the invite now shown: these are the enrollments the BLE matcher watches for. */
    private suspend fun refreshParentInvitePending() {
        val invite = state.parentInviteId
        if (invite == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll skipped, no parent invite on screen"); return }
        val approver = host.identity()
        if (approver == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending poll skipped, no approver identity inviteIdPrefix=${invite.take(8)}"); return }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll tick, fetching pending list from the family box inviteIdPrefix=${invite.take(8)}")
        val listed = withContext(Dispatchers.IO) { host.client().enrollPendingList(approver) }
        host.update { it.copy(approvalsCan = listed.can, joinRequests = listed.rows) }
        val entries = listed.rows
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll result count=${entries.size} total, statuses=${entries.map { it.status }} inviteIds=${entries.map { it.inviteId?.take(8) }} names=${entries.map { it.displayName }}")
        val matched = entries.filter { it.status == "pending" && it.inviteId?.equals(invite, ignoreCase = true) == true }
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent pending poll matched count=${matched.size} for this invite inviteIdPrefix=${invite.take(8)} names=${matched.map { it.displayName }} (these are now watched for BLE matching)")
        for (entry in matched) {
            val key = entry.pendingKey()
            if (key == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent pending entry has no code or code_hash, skipping it name=${entry.displayName} inviteIdPrefix=${entry.inviteId?.take(8)}"); continue }
            rememberPending(key, entry)
        }
        bleScanner.setWatchedEnrollments(
            matched.mapNotNull { entry -> entry.watchedEnrollment() },
            invite,
        )
        matched.firstOrNull()?.displayName?.let { name ->
            host.update { it.copy(expectedJoinerName = name) }
        }
    }

    /**
     * The house load's read of who is asking to join, so the Front Door
     * can show a dot before anyone opens it. A failed read says nothing
     * about who is waiting, so it leaves no requests rather than old ones.
     */
    internal suspend fun loadJoinRequests(id: Identity) {
        try {
            val listed = withContext(Dispatchers.IO) { host.client().enrollPendingList(id) }
            host.update { it.copy(approvalsCan = listed.can, joinRequests = listed.rows) }
        } catch (e: FamilyStoreOpenException) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "join requests not read: ${HumanError.detail(e)}")
            host.update { it.copy(joinRequests = emptyList()) }
        }
    }

    fun startParentPresence() {
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan start requested inviteIdPrefix=${state.parentInviteId?.take(8)} knownPendingCount=${knownPending.size}")
        bleScanner.onState = { state, detail ->
            android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence Bluetooth state changed state=$state detail=$detail message=${state.parentMessage(detail)}")
            host.update { it.copy(bleParentMessage = state.parentMessage(detail)) }
        }
        bleScanner.onSightings = { list ->
            android.util.Log.i(BLE_LOG_TAG, "join flow: parent sightings callback count=${list.size} sightings=${list.map { "${it.address} rssi=${it.rssi} name=${it.name} code=${it.code}" }}")
            sightings = list; refreshNearby()
        }
        bleScanner.startScanning()
        refreshNearby()
        android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan start call returned (scan callbacks will log results)")
    }

    fun stopParentPresence() { android.util.Log.i(BLE_LOG_TAG, "join flow: parent presence scan stop requested"); try { bleScanner.stopScanning(reason = "stopParentPresence() called (parent screen closed)") } catch (e: Exception) { android.util.Log.e(BLE_LOG_TAG, "join flow: parent presence scan stop threw: ${e.message}", e) } }

    private fun refreshNearby() {
        // Sightings arrive already identity-matched over GATT: each carries
        // the enrollment code its token matched. No advertisement bytes here.
        // A row's approval failure survives refreshes so it stays retryable.
        val previousErrors = state.nearbyJoiners.associate { it.address to it.approvalError }
        val previousRows = state.nearbyJoiners.associateBy { it.address }
        val matched = sightings.mapNotNull { s ->
            val key = s.pendingKey() ?: return@mapNotNull null
            val info = knownPending[key] ?: return@mapNotNull null
            val previous = previousRows[s.address]
            NearbyJoinerUi(
                address = s.address, code = s.code, codeHash = s.codeHash,
                displayName = s.name ?: info.displayName ?: "Someone nearby",
                bandLabel = s.band.label, isWeak = s.band.isWeak, rssi = s.rssi,
                approvalError = previousErrors[s.address],
                isFledgling = info.isFledgling,
                fledglingSponsorMemberPubkey = info.fledglingSponsorMemberPubkey,
                selectedRole = previous?.selectedRole ?: win.tinyweb.wire.EnrollApproval.defaultRoleFor(info),
                selectedMembershipKind = previous?.selectedMembershipKind ?: win.tinyweb.wire.EnrollApproval.KIND_RESIDENT,
                selectedSponsorHex = previous?.selectedSponsorHex
                    ?: win.tinyweb.wire.EnrollApproval.defaultSponsorFor(info),
                memberHex = info.memberHex,
            )
        }.sortedByDescending { it.rssi }
        android.util.Log.i(BLE_LOG_TAG, "join flow: nearby joiners refreshed count=${matched.size} joiners=${matched.map { "${it.address} name=${it.displayName} rssi=${it.rssi} band=${it.bandLabel}" }} sightingsCount=${sightings.size} knownPendingCount=${knownPending.size}")
        host.update { it.copy(nearbyJoiners = matched) }
    }

    private fun rememberPending(key: String, info: win.tinyweb.wire.PendingInfo) {
        android.util.Log.i(BLE_LOG_TAG, "join flow: remembering pending joiner name=${info.displayName} status=${info.status} inviteIdPrefix=${info.inviteId?.take(8)} expiresAt=${info.expiresAt} (code kept off the log)")
        knownPending[key] = info
        refreshNearby()
    }

    /**
     * The one approval action: pressing a row's Allow button. Running the
     * presence exchange and submitting the approval happens only from
     * here. A failure is said in plain words on that row, and the button
     * stays available to retry.
     */
    /** The approver picks this row's role before tapping Allow. */
    fun selectApprovalRole(address: String, role: String) =
        host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalRole(address, role)) }

    /** The approver picks this row's kind (`resident`/`helper`) before tapping Allow. */
    fun selectApprovalKind(address: String, kind: String) =
        host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalKind(address, kind)) }

    /** The approver picks this fledgling row's sponsor before tapping Allow. */
    fun selectApprovalSponsor(address: String, sponsorHex: String?) =
        host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalSponsor(address, sponsorHex)) }

    fun approveNearby(address: String) {
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve requested (Allow tapped) address=$address isPresenceApproving=${state.isPresenceApproving} nearbyCount=${state.nearbyJoiners.size}")
        if (state.isPresenceApproving) { android.util.Log.i(BLE_LOG_TAG, "join flow: approve ignored, another approval is already running address=$address"); return }
        val nearby = state.nearbyJoiners.firstOrNull { it.address == address }
        if (nearby == null) { android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed, no nearby joiner row for address=$address (row already gone)"); return }
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(
            nearby.selectedRole, nearby.selectedMembershipKind, nearby.selectedSponsorHex,
        )
        if (pickError != null) {
            host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, pickError)) }
            return
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approving nearby joiner address=$address name=${nearby.displayName} rssi=${nearby.rssi} band=${nearby.bandLabel}")
        val approver = host.identity()
        if (approver == null) {
            android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed, this phone has no finished identity yet address=$address")
            host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, "You need to finish joining before you can let someone else in.")) }
            return
        }
        host.update {
            it.copy(
                isPresenceApproving = true, approvingAddress = address, error = null,
                nearbyJoiners = it.nearbyJoiners.clearingApprovalError(address),
            )
        }
        host.scope.launch {
            try {
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve attempt 1 starting address=$address name=${nearby.displayName}")
                withContext(Dispatchers.IO) { presenceApproveAttempt(approver, nearby) }
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve succeeded address=$address name=${nearby.displayName}")
            } catch (e: Exception) {
                // Stale challenge: fetch a fresh one automatically, once.
                val msg = HumanError.serverText(e)
                android.util.Log.e(BLE_LOG_TAG, "join flow: approve attempt 1 failed address=$address error=${HumanError.detail(e)}", e)
                if (PresenceFailure.isStaleChallenge(msg)) {
                    android.util.Log.i(BLE_LOG_TAG, "join flow: approve failure was a stale challenge, fetching a fresh challenge and retrying once address=$address")
                    try {
                        withContext(Dispatchers.IO) { presenceApproveAttempt(approver, nearby) }
                        android.util.Log.i(BLE_LOG_TAG, "join flow: approve retry (fresh challenge) succeeded address=$address name=${nearby.displayName}")
                    } catch (e2: Exception) {
                        val plain = HumanError.forThrowable(e2)
                        android.util.Log.e(BLE_LOG_TAG, "join flow: approve retry failed address=$address error=$plain detail=${HumanError.detail(e2)}", e2)
                        host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, plain)) }
                        beside.askAgainIfRefused(e2)
                    }
                } else {
                    val plain = HumanError.forThrowable(e)
                    android.util.Log.e(BLE_LOG_TAG, "join flow: approve failed (not retrying) address=$address error=$plain detail=${HumanError.detail(e)}")
                    host.update { it.copy(nearbyJoiners = it.nearbyJoiners.withApprovalError(address, plain)) }
                    beside.askAgainIfRefused(e)
                }
            } finally {
                android.util.Log.i(BLE_LOG_TAG, "join flow: approve flow finished address=$address, clearing approving state")
                host.update { it.copy(isPresenceApproving = false, approvingAddress = null) }
            }
        }
    }

    private suspend fun presenceApproveAttempt(approver: Identity, nearby: NearbyJoinerUi) {
        val c = host.client()
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve attempt fetching pending info from the family box address=${nearby.address} name=${nearby.displayName}")
        val info = if (nearby.isHashIdentified) {
            knownPending[nearby.pendingKey()] ?: error("This join request is no longer open. Ask them to try again.")
        } else {
            withContext(Dispatchers.IO) { c.enrollPending(approver, nearby.code!!) }
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve pending info result address=${nearby.address} status=${info.status} name=${info.displayName} inviteIdPrefix=${info.inviteId?.take(8)} expiresAt=${info.expiresAt} hasCertHash=${info.certHashHex != null} (member/device pubkeys kept off the log)")
        check(info.status == "pending") { "This join request is no longer open. Ask them to try again." }
        val certHash = info.certHashHex ?: error("The family box sent an incomplete join request. Ask them to try again.")
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge fetch started address=${nearby.address}, asking the family box for a fresh challenge nonce now")
        val (nonceHex, challengeExpiresAt) = withContext(Dispatchers.IO) { c.presenceChallenge(approver, nearby.code, nearby.codeHash) }
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge fetch succeeded address=${nearby.address} noncePrefix=${nonceHex.take(16)}... nonceBytes=${nonceHex.length / 2} expiresAt=$challengeExpiresAt")
        val nonce = Hex.decode(nonceHex)
        require(nonce.size == Presence.NONCE_SIZE) { "The family box sent a short presence challenge. Try again." }
        android.util.Log.i(BLE_LOG_TAG, "join flow: presence challenge checked address=${nearby.address} nonceBytes=${nonce.size} expectedNonceBytes=${Presence.NONCE_SIZE}")
        val challengeValue = Presence.challengeWriteValue(nonce, approver.devicePubkey)
            ?: error("This phone could not start the in-person check. Try again.")
        android.util.Log.i(BLE_LOG_TAG, "join flow: running BLE presence exchange address=${nearby.address} challengeBytes=${challengeValue.size} challengePrefix=${Hex.encode(challengeValue.copyOf(minOf(8, challengeValue.size)))}...")
        val expectedToken = win.tinyweb.wire.WatchedEnrollment(nearby.code, codeHash = nearby.codeHash).expectedIdentityToken()
        val exchange = bleScanner.runExchange(nearby.address, challengeValue, expectedToken)
        android.util.Log.i(BLE_LOG_TAG, "join flow: BLE presence exchange succeeded address=${nearby.address} joinerName=${exchange.joinerName} signaturePrefix=${Hex.encode(exchange.signature.copyOf(minOf(8, exchange.signature.size)))}... signatureBytes=${exchange.signature.size}")
        if (exchange.joinerName != null) {
            sightings = sightings.map { if (it.address == nearby.address) it.copy(name = exchange.joinerName) else it }
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve submission started address=${nearby.address} name=${info.displayName ?: nearby.displayName} noncePrefix=${nonceHex.take(16)}... signaturePrefix=${Hex.encode(exchange.signature.copyOf(minOf(8, exchange.signature.size)))}..., sending approve to the family box now")
        val approveResult = withContext(Dispatchers.IO) {
            c.enrollApprove(
                approver, nearby.code, nearby.codeHash, info.memberHex ?: "", info.deviceHex ?: "", certHash, nonceHex, Hex.encode(exchange.signature),
                role = nearby.selectedRole,
                membershipKind = nearby.selectedMembershipKind,
                fledglingSponsorMemberPubkey = nearby.selectedSponsorHex ?: info.fledglingSponsorMemberPubkey,
            )
        }
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve submission succeeded address=${nearby.address} name=${info.displayName ?: nearby.displayName} result=$approveResult")
        android.util.Log.i(BLE_LOG_TAG, "join flow: approve done, removing this joiner from the watched pending list address=${nearby.address} remainingKnownPending=${knownPending.size - 1}")
        knownPending.remove(nearby.pendingKey())
        bleScanner.setWatchedEnrollments(
            knownPending.values.mapNotNull { info -> info.watchedEnrollment() },
            state.parentInviteId,
        )
        refreshNearby()
        host.update { it.copy(joinApprovalStatus = "${info.displayName ?: nearby.displayName} can now open the app on their phone.", expectedJoinerName = null) }
        beside.loadHouseNow()
    }
}
