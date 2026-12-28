package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.FamilyVisibilityResponse
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.FamilyPermissions
import win.tinyweb.wire.FamilyVisibilityPresentation
import win.tinyweb.wire.FamilyVisibilitySetting
import win.tinyweb.wire.FamilyVisibilityWriteResult
import win.tinyweb.wire.Monitoring
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.VisibilityLevel

/** What changing people touches beside them. */
internal interface BesideThePeople {
    fun keepRoles(roles: List<NodeFamilyRole>)
    /** The visibility settings this person may read. */
    fun visibilityReply(client: NodeClient, id: Identity): FamilyVisibilityResponse
    suspend fun loadFlagCounts(id: Identity)
}

/** Whose phone was taken off, and when their last backup was made (seconds). */
data class BackupAfterRevoke(val memberHex: String, val madeAt: Long)

/** The phone in hand is never offered: the box refuses it, and it would shut its own person out. */
internal fun canTakeOff(can: win.tinyweb.wire.Capabilities, device: win.tinyweb.wire.NodeDevice, thisPhoneHex: String): Boolean =
    win.tinyweb.wire.Capability.REVOKE_DEVICES in can && device.isActive && !device.devicePubkey.equals(thisPhoneHex, ignoreCase = true)

/** The people of the family: their roles, devices and what may be seen of them. */
class PeopleController internal constructor(private val host: FeatureHost, private val beside: BesideThePeople) {

    private val state: UiState get() = host.state.value

    /** Loads roles, monitoring, visibility and devices; last-good stays on failure. */
    fun loadPeoplePermissions() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            try {
                val roles = withContext(Dispatchers.IO) { host.client().familyRoles(id) }
                beside.keepRoles(roles)
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family roles fetch failed: ${HumanError.detail(e)}")
            }
            try {
                val monitoring = withContext(Dispatchers.IO) { host.client().familyMonitoring(id) }
                host.update { it.copy(familyMonitoring = monitoring, monitoringCan = monitoring.can, familyPermissionsError = null) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family monitoring fetch failed: ${HumanError.detail(e)}")
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            }
            // After monitoring: that answer says whether the whole family's may be read.
            try {
                val reply = withContext(Dispatchers.IO) { beside.visibilityReply(host.client(), id) }
                host.update {
                    it.copy(familyVisibility = reply.settings, familyVisibilityMonitoringEnabled = reply.monitoringEnabled, familyVisibilityError = null)
                }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "family visibility fetch failed: ${HumanError.detail(e)}")
                host.update { it.copy(familyVisibilityError = HumanError.forThrowable(e)) }
            }
            try {
                val devices = withContext(Dispatchers.IO) { host.client().householdDevices(id) }
                host.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
            } catch (e: Exception) {
                android.util.Log.w("TinyWeb", "household devices fetch failed: ${HumanError.detail(e)}")
            }
            beside.loadFlagCounts(id)
        }
    }

    fun openPerson(memberHex: String) {
        if (state.isClanSpace()) return
        host.update { it.copy(monitoringPersonHex = memberHex, screen = Screen.PERSON) }
        loadPeoplePermissions()
    }

    private fun applyVisibilityWrite(result: FamilyVisibilityWriteResult) {
        host.update { state ->
            val existing = state.familyVisibility.firstOrNull { it.member.equals(result.memberPubkey, ignoreCase = true) }
            val updated = if (existing == null) {
                state.familyVisibility + FamilyVisibilitySetting(result.memberPubkey, result.level, result.level, result.monitored)
            } else {
                state.familyVisibility.map {
                    if (it.member.equals(result.memberPubkey, ignoreCase = true)) it.copy(level = result.level, monitored = result.monitored) else it
                }
            }
            state.copy(familyVisibility = updated)
        }
    }

    private fun surfaceVisibilityRefusal(e: Exception) {
        if (e is NodeHttpException && e.serverError == "Monitoring is disabled") {
            host.update { it.copy(familyVisibilityNotice = FamilyVisibilityPresentation.dormantNote, familyVisibilityError = null) }
        } else {
            host.update { it.copy(familyVisibilityError = HumanError.forThrowable(e)) }
        }
    }

    /** Level change: PUT carries the level only (monitored omitted, box keeps the switch). Renders stored values. */
    fun setFamilyVisibilityLevel(memberHex: String, level: VisibilityLevel) {
        host.update { it.copy(familyVisibilityError = null, familyVisibilityNotice = null) }
        host.request(
            failing = { e ->
                surfaceVisibilityRefusal(e)
            },
        ) { id ->
            val written = withContext(Dispatchers.IO) { host.client().setFamilyVisibility(id, memberHex, level, null) }
            applyVisibilityWrite(written)
            loadPeoplePermissions()
        }
    }

    /** Sets a member's role, then re-fetches so the screen shows the box's state. */
    fun setFamilyRole(memberHex: String, role: String, sponsorHex: String? = null) {
        val pickError = win.tinyweb.wire.EnrollApproval.pickError(role, null, sponsorHex)
        if (pickError != null) {
            host.update { it.copy(familyPermissionsError = pickError) }
            return
        }
        host.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e), isFamilyAdminBusy = false) }
            },
            always = {
                host.update { it.copy(isFamilyAdminBusy = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) { host.client().setFamilyRole(id, memberHex, role, sponsorHex) }
            loadPeoplePermissions()
        }
    }

    /** Removes a member from the household (the box says who may remove whom). */
    fun removeFamilyMember(memberHex: String) {
        host.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e), isFamilyAdminBusy = false) }
            },
            always = {
                host.update { it.copy(isFamilyAdminBusy = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) { host.client().removeFamilyMember(id, memberHex) }
            host.update { it.copy(screen = Screen.SETTINGS) }
            loadPeoplePermissions()
        }
    }

    /** Revokes one device of a member. The box says whose may be revoked and by whom. */
    fun revokeDevice(memberHex: String, device: win.tinyweb.wire.NodeDevice) {
        host.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = revokeRefusalMessage(e), isFamilyAdminBusy = false) }
            },
            always = {
                host.update { it.copy(isFamilyAdminBusy = false) }
            },
        ) { id ->
            val result = withContext(Dispatchers.IO) { host.client().revokeDevice(id, memberHex, device.devicePubkey) }
            host.update { it.copy(backupAfterRevoke = result.backupKeyUpdatedAt?.let { at -> BackupAfterRevoke(memberHex, at) }) }
            loadPeoplePermissions()
        }
    }

    /** Leaves that person's backup as it is. */
    fun keepBackupAfterRevoke() = host.update { it.copy(backupAfterRevoke = null) }

    /** Clears that person's backup key on the box, so no saved file of theirs can set up a phone. */
    fun clearBackupAfterRevoke() {
        val memberHex = state.backupAfterRevoke?.memberHex ?: return
        host.update { it.copy(backupAfterRevoke = null, familyPermissionsError = null, isFamilyAdminBusy = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            },
            always = {
                host.update { it.copy(isFamilyAdminBusy = false) }
            },
        ) { id ->
            withContext(Dispatchers.IO) { host.client().clearBackupKey(id, memberHex) }
        }
    }

    /** The box's revoke refusal in plain words; the server's own reason wins when it sent one. */
    private fun revokeRefusalMessage(e: Exception): String {
        if (e is NodeHttpException) {
            when (e.serverError) {
                "Founder cannot be revoked" -> return "The founder's devices cannot be revoked."
                "Not the household founder", "Founder authorization required" ->
                    return "Only the founder can revoke a device."
            }
            e.serverError?.takeIf { it.isNotBlank() }?.let { return if (it.endsWith(".")) it else "$it." }
        }
        return HumanError.forThrowable(e)
    }

    /** Flips the monitoring master switch. */
    fun setFamilyMonitoring(enabled: Boolean) {
        host.update { it.copy(familyPermissionsError = null, isChangingFamilyMonitoring = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            },
            always = {
                host.update { it.copy(isChangingFamilyMonitoring = false) }
            },
        ) { id ->
            val stored = withContext(Dispatchers.IO) { host.client().setFamilyMonitoring(id, enabled) }
            host.update { it.copy(familyMonitoring = stored) }
            loadPeoplePermissions()
        }
    }

    /** Sets the household display name; empty names are refused here in plain words. */
    fun setHouseholdName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            host.update { it.copy(familyPermissionsError = "Give the household a name first.") }
            return
        }
        if (!FamilyLineCodec.isStorableText(trimmed)) {
            host.update { it.copy(familyPermissionsError = ENTERED_HOUSEHOLD_NAME_SEPARATOR_MESSAGE) }
            return
        }
        host.update { it.copy(familyPermissionsError = null, isFamilyAdminBusy = true) }
        host.request(
            failing = { e ->
                host.update { it.copy(familyPermissionsError = HumanError.forThrowable(e)) }
            },
            always = {
                host.update { it.copy(isFamilyAdminBusy = false) }
            },
        ) { id ->
            val stored = withContext(Dispatchers.IO) { host.client().setHouseholdConfigFull(id, null, trimmed) }
            when (val admission = householdNameAdmission(stored.householdName)) {
                is HouseholdNameAdmission.Accepted -> {
                    host.updateFamily { it.copy(householdName = admission.name) }
                    host.update { it.copy(householdName = admission.name, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                }
                is HouseholdNameAdmission.Absent ->
                    host.update { it.copy(householdName = null, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                is HouseholdNameAdmission.Refused -> {
                    android.util.Log.w("TinyWeb", "household name from the family box cannot be saved on this phone; keeping the last saved name")
                    host.update { it.copy(familyPermissionsError = BOX_HOUSEHOLD_NAME_SEPARATOR_MESSAGE, enabledApps = stored.enabledApps, datasetKind = stored.datasetKind) }
                }
            }
        }
    }

    /** Switch flip: PUT carries the kid's current level + the new monitored value. Renders stored values. */
    fun setFamilyMonitored(memberHex: String, monitored: Boolean) {
        val current = FamilyPermissions.setting(memberHex, state.familyVisibility)
        if (current == null) {
            host.update { it.copy(familyVisibilityError = "That person's settings have not loaded yet.") }
            return
        }
        host.update { it.copy(familyVisibilityError = null, familyVisibilityNotice = null) }
        host.request(
            failing = { e ->
                surfaceVisibilityRefusal(e)
            },
        ) { id ->
            val written = withContext(Dispatchers.IO) { host.client().setFamilyVisibility(id, memberHex, current.level, monitored) }
            applyVisibilityWrite(written)
            loadPeoplePermissions()
        }
    }
}
