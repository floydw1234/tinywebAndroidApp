package win.tinyweb.wire

/**
 * Family admin (Utility Room), mirroring the iPhone's
 * `FamilyPermissions.swift` + the family calls in `Client.swift`:
 * flat roles from `GET /family/roles`, role writes via
 * `POST /family/roles`, the founder-only monitoring master switch
 * (`GET|PUT /family/monitoring`), member removal
 * (`POST /family/remove`), the read-only device lists
 * (`GET /household/devices`, `GET /devices?member=`) and the
 * household config (`GET|POST /household/config`).
 * Field names are the box's exact names (api.rs handlers
 * `handle_family_roles_get/set`, `handle_family_monitoring_get/put`,
 * `handle_family_remove`, `handle_household_devices`,
 * `handle_list_devices`, `handle_household_config_get/set`,
 * `handle_revoke_device`);
 * no fallback keys are accepted. Device revoke follows the settled
 * rule: the founder is the only revoker, and never of the phone that
 * signs (a box older than Dec 2026 refuses all of the founder's phones).
 */

/** Household monitoring switch, from `GET /family/monitoring`: `{enabled, set_by, updated_at}`. */
data class FamilyMonitoring(
    val enabled: Boolean,
    val setBy: String? = null,
    val updatedAt: Long = 0L,
    val can: Capabilities = Capabilities.NONE,
)

/** Reply of `POST /family/remove`: `{status, member_pubkey, removed_at, removed_by}`. */
data class FamilyRemoveResult(
    val status: String,
    val memberHex: String,
    val removedAt: Long = 0L,
    val removedBy: String = "",
) {
    val isAlreadyRemoved: Boolean get() = status == "already_removed"
}

/** One device from `device_json` on the box. */
data class NodeDevice(
    val devicePubkey: String,
    val label: String,
    val status: String,
    val issuedAt: Long = 0L,
    val expiresAt: Long = 0L,
    val revokedAt: Long? = null,
) {
    val isActive: Boolean get() = status == "active"
}

/** One member with their devices, from `GET /household/devices`. */
data class HouseholdMemberDevices(
    val memberHex: String,
    val username: String? = null,
    val parents: List<String> = emptyList(),
    val devices: List<NodeDevice> = emptyList(),
)

/** Reply of `GET /household/devices`: the founder rides along so clients gate founder actions. */
data class HouseholdDevices(
    val founderMemberPubkey: String? = null,
    val members: List<HouseholdMemberDevices> = emptyList(),
)

/** Reply of `POST /devices/revoke`: `{status, member_pubkey, device_pubkey, backup_key_updated_at}`. */
data class RevokeDeviceResult(
    val status: String,
    val memberHex: String,
    val deviceHex: String,
    /** When that person's last backup was made, or null: its file can still bring them back on a new phone. */
    val backupKeyUpdatedAt: Long? = null,
) {
    val isAlreadyRevoked: Boolean get() = status == "already_revoked"
}

/** Household config from `GET /household/config`: `{enabled_apps, household_name, dataset_kind}`. */
data class HouseholdConfig(
    val enabledApps: List<String> = emptyList(),
    val householdName: String? = null,
    val datasetKind: String? = null,
    val can: Capabilities = Capabilities.NONE,
)

/** Decoders + body builders for the family-admin routes, in the Chores.kt house style. */
object FamilyAdmin {

    /** One `/family/roles` row, decoded with the box's exact field names. */
    fun parseFamilyRole(obj: String): NodeFamilyRole? {
        val member = NodeClient.extractJsonString(obj, "member_pubkey") ?: return null
        return NodeFamilyRole(
            memberHex = member,
            role = NodeClient.extractJsonString(obj, "role") ?: "",
            membershipKind = NodeClient.extractJsonString(obj, "membership_kind") ?: "resident",
            sponsorHex = NodeClient.extractJsonString(obj, "fledgling_sponsor_member_pubkey"),
            remoteAdded = NodeClient.extractJsonBool(obj, "remote_added") ?: false,
            remoteClearedAt = NodeClient.extractJsonLong(obj, "remote_cleared_at"),
            can = Capabilities.parse(obj),
        )
    }

    /** Rows of a `GET /family/roles` reply (`members`). */
    fun parseFamilyRoles(json: String): List<NodeFamilyRole> =
        NodeClient.extractJsonObjects(json, "members").mapNotNull { parseFamilyRole(it) }

    /** Resident rows of a `GET /family/roles` reply (`residents`: helpers excluded). */
    fun parseFamilyResidents(json: String): List<NodeFamilyRole> =
        NodeClient.extractJsonObjects(json, "residents").mapNotNull { parseFamilyRole(it) }

    /**
     * Body for `POST /family/roles`: `{member_pubkey, role}`, plus
     * `fledgling_sponsor_member_pubkey` when the role is fledgling
     * (the box requires it then and rejects a sponsor otherwise),
     * plus `membership_kind` only when the caller means to change it.
     */
    fun familyRoleSetBody(
        memberHex: String, role: String, sponsorHex: String? = null, membershipKind: String? = null,
    ): String = buildString {
        EnrollApproval.validate(role, membershipKind, sponsorHex)
        append("{")
        append("\"member_pubkey\":\"${memberHex.trim().lowercase()}\"")
        append(",\"role\":\"${NodeClient.jsonEscapeValue(role.trim().lowercase())}\"")
        if (role.trim().lowercase() == "fledgling" && !sponsorHex.isNullOrBlank()) {
            append(",\"fledgling_sponsor_member_pubkey\":\"${sponsorHex.trim().lowercase()}\"")
        }
        if (!membershipKind.isNullOrBlank()) {
            append(",\"membership_kind\":\"${NodeClient.jsonEscapeValue(membershipKind.trim().lowercase())}\"")
        }
        append("}")
    }

    /** `GET /family/monitoring` reply: `{enabled, set_by, updated_at}`; defaults off, as the box. */
    fun parseFamilyMonitoring(json: String): FamilyMonitoring = FamilyMonitoring(
        enabled = NodeClient.extractJsonBool(json, "enabled") ?: false,
        setBy = NodeClient.extractJsonString(json, "set_by"),
        updatedAt = NodeClient.extractJsonLong(json, "updated_at") ?: 0L,
        can = Capabilities.parse(json),
    )

    /** Body for `PUT /family/monitoring`: exactly `{"enabled": <bool>}` (founder only on the box). */
    fun familyMonitoringPutBody(enabled: Boolean): String = "{\"enabled\":$enabled}"

    /** Body for `POST /family/remove`: exactly `{"member_pubkey": "<hex>"}`. */
    fun familyRemoveBody(memberHex: String): String =
        "{\"member_pubkey\":\"${memberHex.trim().lowercase()}\"}"

    /** `POST /family/remove` reply. */
    fun parseFamilyRemoveResult(json: String): FamilyRemoveResult = FamilyRemoveResult(
        status = NodeClient.extractJsonString(json, "status") ?: "",
        memberHex = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
        removedAt = NodeClient.extractJsonLong(json, "removed_at") ?: 0L,
        removedBy = NodeClient.extractJsonString(json, "removed_by") ?: "",
    )

    /** One `device_json` object. */
    fun parseDevice(obj: String): NodeDevice? {
        val pubkey = NodeClient.extractJsonString(obj, "device_pubkey") ?: return null
        return NodeDevice(
            devicePubkey = pubkey,
            label = NodeClient.extractJsonString(obj, "label") ?: "",
            status = NodeClient.extractJsonString(obj, "status") ?: "",
            issuedAt = NodeClient.extractJsonLong(obj, "issued_at") ?: 0L,
            expiresAt = NodeClient.extractJsonLong(obj, "expires_at") ?: 0L,
            revokedAt = NodeClient.extractJsonLong(obj, "revoked_at"),
        )
    }

    /** `GET /devices?member=` reply: `{member, devices}`. */
    fun parseDeviceList(json: String): List<NodeDevice> =
        NodeClient.extractJsonObjects(json, "devices").mapNotNull { parseDevice(it) }

    /**
     * The member behind a sender device, from the household device
     * list (iOS `PhotoComments.memberHex(forDeviceHex:in:)`). Only
     * active devices map; anything else returns null and the caller
     * must drop the record, never attribute it to the raw device hex.
     */
    fun memberHexForDevice(deviceHex: String, members: List<HouseholdMemberDevices>): String? {
        val needle = deviceHex.trim().lowercase()
        if (needle.isEmpty()) return null
        for (member in members) {
            for (device in member.devices) {
                if (device.isActive && device.devicePubkey.lowercase() == needle) {
                    return member.memberHex.lowercase()
                }
            }
        }
        return null
    }

    /** `GET /household/devices` reply: `{founder_member_pubkey, members}`. */
    fun parseHouseholdDevices(json: String): HouseholdDevices = HouseholdDevices(
        founderMemberPubkey = NodeClient.extractJsonString(json, "founder_member_pubkey"),
        members = NodeClient.extractJsonObjects(json, "members").mapNotNull { obj ->
            val member = NodeClient.extractJsonString(obj, "member") ?: return@mapNotNull null
            HouseholdMemberDevices(
                memberHex = member,
                username = NodeClient.extractJsonString(obj, "username"),
                parents = NodeClient.extractJsonStringArrayGeneric(obj, "parents"),
                devices = NodeClient.extractJsonObjects(obj, "devices").mapNotNull { parseDevice(it) },
            )
        },
    )

    /**
     * Body for `POST /devices/revoke`, field-for-field with
     * `handle_revoke_device`: the target `member_pubkey`/`device_pubkey`,
     * `reason`, and the founder authorization `founder_member_pubkey`,
     * `founder_device_pubkey`, `timestamp`, `signature` (hex). The
     * signature is over [Digests.deviceRevocationDigest] for the same
     * member, device, timestamp and reason, by the founder device key.
     */
    fun revokeDeviceBody(
        memberHex: String, deviceHex: String,
        founderMemberHex: String, founderDeviceHex: String,
        timestamp: Long, signatureHex: String, reason: String = "",
    ): String = buildString {
        append("{")
        append("\"member_pubkey\":\"${memberHex.trim().lowercase()}\"")
        append(",\"device_pubkey\":\"${deviceHex.trim().lowercase()}\"")
        append(",\"reason\":\"${NodeClient.jsonEscapeValue(reason)}\"")
        append(",\"founder_member_pubkey\":\"${founderMemberHex.trim().lowercase()}\"")
        append(",\"founder_device_pubkey\":\"${founderDeviceHex.trim().lowercase()}\"")
        append(",\"timestamp\":$timestamp")
        append(",\"signature\":\"${signatureHex.trim().lowercase()}\"")
        append("}")
    }

    /** `POST /devices/revoke` reply. */
    fun parseRevokeDeviceResult(json: String): RevokeDeviceResult = RevokeDeviceResult(
        status = NodeClient.extractJsonString(json, "status") ?: "",
        memberHex = NodeClient.extractJsonString(json, "member_pubkey") ?: "",
        deviceHex = NodeClient.extractJsonString(json, "device_pubkey") ?: "",
        backupKeyUpdatedAt = NodeClient.extractJsonLong(json, "backup_key_updated_at"),
    )

    /** `GET /household/config` reply: `{enabled_apps, household_name, dataset_kind}`. */
    fun parseHouseholdConfig(json: String): HouseholdConfig = HouseholdConfig(
        enabledApps = NodeClient.extractJsonStringArrayGeneric(json, "enabled_apps"),
        householdName = NodeClient.extractJsonString(json, "household_name"),
        datasetKind = NodeClient.extractJsonString(json, "dataset_kind"),
        can = Capabilities.parse(json),
    )

    /**
     * Body for `POST /household/config`: `enabled_apps` and/or
     * `household_name`; the box requires at least one field.
     */
    fun householdConfigSetBody(apps: List<String>?, householdName: String?): String = buildString {
        append("{")
        var first = true
        if (apps != null) {
            append("\"enabled_apps\":[")
            append(apps.joinToString(",") { "\"${NodeClient.jsonEscapeValue(it)}\"" })
            append("]")
            first = false
        }
        if (householdName != null) {
            if (!first) append(",")
            append("\"household_name\":\"${NodeClient.jsonEscapeValue(householdName.trim())}\"")
        }
        append("}")
    }
}
