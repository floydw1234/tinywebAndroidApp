package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Digests
import win.tinyweb.wire.Hex
import win.tinyweb.wire.NeighborhoodUrls
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.RemoteInvite
import win.tinyweb.wire.RemoteInviteLinkCodec
import win.tinyweb.wire.RemoteInviteRefusal
import win.tinyweb.wire.RemoteInviteWords
import win.tinyweb.wire.BackupBlessing
import win.tinyweb.wire.TinyWebBackupFile
import win.tinyweb.wire.NodeUrlGate
import win.tinyweb.wire.NodeUrlMissingException
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryCodeException
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.PendingPresenceEnrollment
import win.tinyweb.wire.Presence

/** What joining needs from the rest of the app. */
internal interface BesideJoining {
    suspend fun loadHouseNow()
    /** Drops this family from the phone, if it never got in. */
    fun abandon()
    fun closeNeighborhood()
}

/** Getting this phone into a family: starting one, joining in person or by link, or coming back with a backup. */
class JoiningController internal constructor(private val host: FeatureHost, private val phone: PhoneModel, private val beside: BesideJoining) {

    private val state: UiState get() = host.state.value

    private var pollJob: kotlinx.coroutines.Job? = null

    private val bleAdvertiser by lazy { PresenceAdvertiser(host.app) }

    /**
     * The pending enrollment that owns this join's presence answer (its
     * pairing code and the device key that began it). Written at
     * enroll-begin and re-read by the BLE signer at answer time, so a
     * re-begin after advertising started cannot leave the signer holding
     * the first begin's key and code.
     */
    private val pendingPresence = PendingPresenceEnrollment()

    /**
     * The box a family is being added at: the one the scanned code names.
     * Never [nodeUrlFor], which answers with the active family's own box and
     * would send a second family's setup, join or recovery to the first one.
     */
    private fun scannedBoxUrl(): String? = state.entryRoute?.nodeUrl

    fun setupFounder(name: String, code: String = "") = host.run {
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        require(displayNameRefusal(trimmed) == null) { DISPLAY_NAME_SEPARATOR_MESSAGE }
        val nodeUrl = scannedBoxUrl() ?: throw NodeUrlMissingException()
        val id = Identity.generate(trimmed)
        val bootstrap = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
        val status = bootstrap.setupStatus()
        check(status.fresh && status.memberCount == 0) { "This box is already set up. Joining happens in person — ask a parent in the family to let you in." }
        if (status.needsCode && code.isBlank()) {
            host.update { it.copy(setupNeedsCode = true) }
            throw IllegalArgumentException(SETUP_CODE_MISSING)
        }
        // First join: the founder POST below must not go to an unvetted box.
        // The shared probe (also used before a remote redeem consumes its
        // invite) learns a trusted leaf or the published fingerprint.
        var pin = bootstrap.requireSetupPin(bootstrap.learnSetupPin())
        val c = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, pin)
        val (recoveryPub, recoverySec) = Crypto.generateEd25519Keypair()
        c.setupFounder(id, recoveryPub, code)
        pin = c.tlsPinFromResponse(null) ?: pin
        val fam = Family(
            id.copy(enrolled = true, nodeBaseUrl = nodeUrl), Hex.encode(recoverySec), tlsCertSha256 = pin,
            kind = FamilyKind.fromNodeBase(nodeUrl),
        )
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        phone.addFamily(fam, notice = "Founder setup complete. You are the first member.")
    }

    fun beginJoin(name: String, inviteCode: String?, inviteId: String?) = host.run {
        BleLog.i("join flow: enroll begin requested name=${name.trim()} inviteIdPrefix=${inviteId?.take(8)} hasInviteCode=${inviteCode != null} inviteCodePrefix=${inviteCode?.take(8)}")
        require(inviteCode != null || inviteId != null) { "Scan a code first." }
        val trimmed = name.trim(); require(trimmed.isNotEmpty()) { "Enter your name first." }
        require(displayNameRefusal(trimmed) == null) { DISPLAY_NAME_SEPARATOR_MESSAGE }
        val nodeUrl = scannedBoxUrl() ?: throw NodeUrlMissingException()
        val id = Identity.generate(trimmed)
        val c = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
        BleLog.i("join flow: calling enroll begin on the family box now inviteIdPrefix=${inviteId?.take(8)} hasInviteCode=${inviteCode != null} name=$trimmed")
        val result = c.enrollBegin(id, inviteId = inviteId)
        // This begin's enrollment now owns the presence answer: a challenge
        // is signed with this identity's device key over this pairing code,
        // even if advertising started under an earlier begin.
        pendingPresence.begin(id, result.code)
        BleLog.i("join flow: enroll begin succeeded inviteIdPrefix=${inviteId?.take(8)} status=${result.status} expiresAt=${result.expiresAt} (pairing code kept off the log)")
        // BeginResult's pin is already the owner's learned pin for this
        // handshake; a reply hash alone never creates one here.
        val pin = c.requireSetupPin(result.tlsCertSha256)
        val fam = Family(
            id.copy(enrolled = false, nodeBaseUrl = nodeUrl),
            null,
            pairingCode = result.code,
            pairingCertHex = result.certHex,
            tlsCertSha256 = pin,
            kind = FamilyKind.fromNodeBase(nodeUrl),
        )
        fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
        BleLog.i("join flow: enroll begin finished, showing pending waiting screen and starting pending poll (every 2 seconds)")
        phone.addFamily(fam, notice = "Keep this screen open. A parent nearby will let you in.")
    }

    fun pollEnrollment() = host.run { pollEnrollmentInternal() }

    private suspend fun pollEnrollmentInternal() {
        val code = state.pairingCode ?: host.family()?.pairingCode ?: error("No pairing in progress.")
        val id = host.identity() ?: error("No identity.")
        BleLog.i("join flow: pending poll tick, asking the family box for this join's status now")
        val status = host.client().enrollStatus(code)
        BleLog.i("join flow: pending poll result status=${status.status} expiresAt=${status.expiresAt} (count=1 join checked)")
        host.update { it.copy(enrollmentStatus = status.status) }
        if (status.status == "approved") {
            BleLog.i("join flow: pending poll says APPROVED, stopping poll and joiner advertising and opening the house")
            stopPolling(); stopJoinerPresence()
            host.updateFamily { it.copy(identity = id.copy(enrolled = true)) }
            host.update { it.copy(screen = Screen.CHATS, notice = "Approved — welcome to the family.", pairingCode = null) }
            if (status.parentsReadChats) phone.tellParentsReadChats()
            PushRegistrar.registerCurrentToken(host.app); beside.loadHouseNow()
        } else if (status.status == "expired" || status.status == "unknown") {
            BleLog.i("join flow: pending poll says ${status.status}, stopping poll and joiner advertising")
            stopPolling(); stopJoinerPresence()
            host.update { it.copy(notice = if (status.status == "expired") "This join request has expired. Join again to get a fresh one." else "This join request is no longer open. Join again to try once more.") }
        } else {
            BleLog.i("join flow: pending poll says ${status.status}, still waiting for a parent to approve")
        }
    }

    private fun startPolling() {
        if (state.storeFatalMessage != null) return
        BleLog.i("join flow: pending poll started (ticks every 2 seconds)")
        pollJob?.cancel()
        pollJob = host.scope.launch {
            while (true) {
                kotlinx.coroutines.delay(2000)
                try { withContext(Dispatchers.IO) { pollEnrollmentInternal() } } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break } catch (e: Exception) { BleLog.e("join flow: pending poll tick failed, will retry on the next tick: ${e.message}", e) /* next tick retries; Check now surfaces errors */ }
                if (state.identity?.enrolled == true) break
            }
        }
    }

    private fun stopPolling() { BleLog.i("join flow: pending poll stopped"); pollJob?.cancel(); pollJob = null }

    /**
     * Escape from a pending join at any stage (live, expired or unknown):
     * stop polling and BLE presence, drop the persisted pending family
     * (pairing code + enrollment state), and return to the first-run
     * screen — or to an enrolled family's house if one remains.
     * Scoped to the pending join, unlike [resetAll]: no enrolled
     * family's data is wiped.
     */
    fun abandonJoin() {
        BleLog.i("join flow: abandon join requested, stopping pending poll and joiner advertising")
        stopPolling(); stopJoinerPresence()
        if (state.identity?.enrolled == true) return
        beside.abandon()
    }

    fun openEntryScanner() = host.update { it.copy(screen = Screen.SCAN_ENTRY, scanMessage = null) }

    fun closeScanner() = host.update {
        it.copy(screen = if (it.identity?.enrolled == true) Screen.SETTINGS else if (it.families.isEmpty() || it.identity == null) Screen.FIRST_RUN else if (it.identity?.enrolled == true) Screen.CHATS else Screen.PENDING)
    }

    fun clearEntryRoute() = host.update { it.afterEntryRouteCleared() }

    fun handleScannedEntryCode(raw: String) {
        val route = try { EntryCode.parse(raw) } catch (e: EntryCodeException) {
            host.update { it.copy(scanMessage = e.error.plainMessage, entryRoute = null, screen = if (it.identity?.enrolled == true) Screen.SETTINGS else Screen.FIRST_RUN) }
            return
        }
        // Enrolled users keep their screen and get the name step as a sheet;
        // unenrolled users keep the full-screen first-run flow (see JoinFlow).
        host.update { it.withScannedEntryRoute(route) }
        if (route is EntryRoute.Setup) {
            host.run {
                val status = NodeClient(route.nodeUrl, BuildConfig.TW_DEV_KEY).setupStatus()
                val fresh = status.fresh
                host.update {
                    it.copy(setupFresh = fresh, setupNeedsCode = fresh && status.needsCode, notice = if (fresh) "This box is ready to set up your family." else "This box is already set up. Joining happens in person — ask a parent in the family to let you in.", entryRoute = if (fresh) route else null)
                }
            }
        }
    }

    /** [setupCode] is what was scanned or typed for a new box that asks for its code. */
    fun submitScannedEntry(name: String, setupCode: String = "") {
        when (val route = state.entryRoute) {
            is EntryRoute.Setup -> setupFounder(name, setupCode.ifBlank { route.setupCode.orEmpty() })
            is EntryRoute.Join -> beginJoin(name, route.inviteCode, null)
            is EntryRoute.Invite -> beginJoin(name, null, route.inviteId)
            null -> Unit // No scanned payload: there is no enrollment to begin.
        }
    }

    fun startJoinerPresence() {
        val id = host.identity()
        if (id == null) { BleLog.e("join flow: joiner presence start skipped, no identity yet"); return }
        val code = state.pairingCode ?: host.family()?.pairingCode
        if (code == null) { BleLog.e("join flow: joiner presence start skipped, no pairing code (enroll begin has not happened)"); return }
        val identityToken = Presence.serviceDataForCode(code)
        BleLog.i("join flow: joiner presence start requested name=${id.displayName} identityTokenHex=${Hex.encode(identityToken)}")
        bleAdvertiser.onState = { state, detail ->
            BleLog.i("join flow: joiner presence Bluetooth state changed state=$state detail=$detail message=${state.joinerMessage(detail)}")
            host.update { it.copy(bleJoinerMessage = state.joinerMessage(detail)) }
        }
        bleAdvertiser.onError = { msg -> BleLog.e("join flow: joiner presence error: $msg"); host.update { it.copy(bleJoinerMessage = msg) } }
        // Advertising starts for the enrollment pending now; the signer
        // below asks that same owner again at answer time, so a re-begin
        // between start and challenge signs the current enrollment.
        pendingPresence.begin(id, code)
        bleAdvertiser.start(id.displayName, identityToken) { nonce, parentPubkey ->
            val answerCode = pendingPresence.currentPairingCode()
            BleLog.i("join flow: joiner signing presence challenge nonceHex=${Hex.encode(nonce)} nonceBytes=${nonce.size} parentPubkeyHex=${Hex.encode(parentPubkey)} pairingCodeHashHex=${answerCode?.let { Hex.encode(Digests.pairingCodeHash(it)) } ?: "<no pending enrollment>"}")
            val signature = pendingPresence.sign(nonce, parentPubkey)
            if (signature == null) {
                BleLog.e("join flow: joiner presence challenge not signed, no pending enrollment at answer time nonceBytes=${nonce.size}")
                ByteArray(0)
            } else {
                BleLog.i("join flow: joiner presence signature created signatureBytes=${signature.size}")
                signature
            }
        }
        BleLog.i("join flow: joiner presence start call returned (advertising/GATT callbacks will log what happens next)")
    }

    fun stopJoinerPresence() { BleLog.i("join flow: joiner presence stop requested"); pendingPresence.clear(); try { bleAdvertiser.stop(reason = "stopJoinerPresence() called (join approved, expired, abandoned, or screen closed)") } catch (e: Exception) { BleLog.e("join flow: joiner presence stop threw: ${e.message}", e) } }

    /** The box's refusal in plain words, with who to ask; other failures as usual. */
    private fun remoteJoinMessage(error: Exception): String {
        val said = (error as? NodeHttpException)?.serverError?.trim().orEmpty()
        return if (said.isNotEmpty()) RemoteInviteRefusal.plain(said) else remoteBoxMessage(error)
    }

    fun handleRemoteInviteText(raw: String) {
        beside.closeNeighborhood() // Links are answered at the family's own door.
        try {
            val link = RemoteInviteLinkCodec.parse(raw)
            host.update { it.copy(remoteJoinLink = link, remoteJoinError = null) }
        } catch (e: Exception) {
            host.update {
                it.copy(
                    remoteJoinLink = null,
                    remoteJoinError = "That link is not a complete invite link. Paste the whole link and try again.",
                )
            }
        }
    }

    fun handleRemoteInviteUrl(url: String) = handleRemoteInviteText(url)

    /**
     * A tapped invite link (Will, Dec 26): the join screen with the link
     * filled in, ready for the words, whether this phone has no family yet
     * (the start gate) or has some (Add another family). Only the screen
     * changes: nothing is sent to the box until the person taps Join.
     */
    fun openInviteLink(raw: String) {
        handleRemoteInviteText(raw)
        host.update {
            it.copy(screen = if (it.identity == null) Screen.FIRST_RUN else Screen.ADD_FAMILY, cameFrom = null, remoteJoinOpen = true)
        }
    }

    /** "Join with a link" at the door: the card for pasting one. */
    fun startLinkJoin() = host.update { it.copy(remoteJoinOpen = true) }

    fun clearRemoteJoin() = host.update {
        it.copy(remoteJoinLink = null, remoteJoinError = null)
    }

    /** [wordsText] is the words as typed: capitals, commas and extra spaces don't count. */
    fun submitRemoteRedeem(wordsText: String, displayName: String) {
        val link = state.remoteJoinLink ?: return
        val name = displayName.trim()
        if (name.isEmpty()) {
            host.update { it.copy(remoteJoinError = "Enter your name.") }
            return
        }
        if (displayNameRefusal(name) != null) {
            host.update { it.copy(remoteJoinError = DISPLAY_NAME_SEPARATOR_MESSAGE) }
            return
        }
        val trimmedWords = RemoteInviteWords.split(wordsText)
        if (trimmedWords.size != 3) {
            host.update { it.copy(remoteJoinError = "Enter all three words.") }
            return
        }
        val nodeBase = link.nodeBase
        if (nodeBase == null || !EntryCode.isValidNodeUrl(nodeBase)) {
            host.update {
                it.copy(remoteJoinError = "That link does not say where the family box is. Paste the whole link and try again.")
            }
            return
        }
        host.scope.launch {
            host.update { it.copy(busy = true, remoteJoinError = null) }
            try {
                val (fam, parentsReadChats) = withContext(Dispatchers.IO) {
                    val joiner = Identity.generate(name)
                    val c = NodeClient(nodeBase, BuildConfig.TW_DEV_KEY)
                    val wordKey = RemoteInvite.wordKey(link.inviteId, trimmedWords)
                    val result = c.remoteRedeem(joiner, link.inviteId, Hex.encode(wordKey))
                    if (!result.isEnrolled) throw IllegalStateException("The family box sent an incomplete reply. Try again.")
                    // remoteRedeem learned and required this pin before its
                    // POST consumed the invite; the reply itself carries none.
                    val pin = c.requireSetupPin(result.tlsCertSha256)
                    Family(joiner.copy(enrolled = true, nodeBaseUrl = nodeBase), null, tlsCertSha256 = pin, kind = FamilyKind.fromNodeBase(nodeBase)) to
                        result.parentsReadChats
                }
                fam.lastEntered["__init__"] = System.currentTimeMillis() / 1000
                phone.addFamily(fam)
                if (parentsReadChats) phone.tellParentsReadChats()
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "remote redeem failed: ${HumanError.detail(e)}")
                host.update { it.copy(remoteJoinError = remoteJoinMessage(e)) }
            } finally {
                host.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Recovers this member on a new phone, step for step as iOS: decrypt
     * the file, fresh device keypair (label "android"), backup-signed
     * blessing POSTed unsigned to the current node URL, and ONLY on box
     * acceptance persist the restored family and land on the House.
     * Nothing is written to FamilyStore before acceptance.
     */
    fun recoverWithBackup(fileBytes: ByteArray, passphrase: String, displayName: String) {
        val guard = backupRecoveryGuardError(displayName, passphrase)
        if (guard != null) { host.update { it.copy(backupRecoveryError = guard) }; return }
        if (state.isRecoveringWithBackup) return
        val name = displayName.trim()
        val nodeUrl = scannedBoxUrl()
        if (nodeUrl == null) {
            host.update { it.copy(backupRecoveryError = NodeUrlGate.MISSING_MESSAGE) }
            return
        }
        host.scope.launch {
            host.update { it.copy(isRecoveringWithBackup = true, backupRecoveryError = null) }
            try {
                val fam = withContext(Dispatchers.IO) {
                    val keys = TinyWebBackupFile.decoded(fileBytes).decrypt(passphrase)
                    val (devicePub, deviceSec) = Crypto.generateEd25519Keypair()
                    val now = System.currentTimeMillis() / 1000
                    val blessing = BackupBlessing.make(keys.memberPubkey, devicePub, "android", now, keys.backupSeed)
                    val c = NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
                    c.backupApprove(blessing)
                    // Positional Identity(member, memberSeed, device, deviceSeed, name, label, enrolled, nodeUrl).
                    val restored = Identity(keys.memberPubkey, keys.memberSeed, devicePub, deviceSec, name, "android", true, nodeUrl)
                    Family(restored, null, tlsCertSha256 = c.tlsPinFromResponse(null), kind = FamilyKind.fromNodeBase(nodeUrl))
                }
                phone.addFamily(fam)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "backup recovery failed: ${HumanError.detail(e)}")
                host.update { it.copy(backupRecoveryError = backupPlainMessage(e)) }
            } finally {
                host.update { it.copy(isRecoveringWithBackup = false) }
            }
        }
    }

    /**
     * A pending family comes back on screen. It is its pending enrollment:
     * hand its code and device key to this family's presence owner, so a
     * challenge after a relaunch or a switch signs for the enrollment the
     * box still holds (main 32addbf; was restoreFromStore before the
     * per-family models).
     */
    internal fun resume() {
        val pending = host.family() ?: return
        val code = pending.pairingCode ?: return
        pendingPresence.begin(pending.identity, code)
        startPolling()
    }

    /** This family goes off screen. */
    internal fun stop() { stopJoinerPresence(); stopPolling() }
}
