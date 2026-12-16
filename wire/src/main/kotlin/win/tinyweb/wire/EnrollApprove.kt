package win.tinyweb.wire

/**
 * Enroll approve/begin selection logic, contract-checked against the box
 * (`~/TinyWebC/rust/src/api.rs` `handle_enroll_approve`,
 * `parse_approval_version`, `parse_enroll_member_role`,
 * `parse_membership_kind`, `parse_fledgling_marker`; identity.rs
 * v2/v3 digests) and iOS (`Digests.swift` v2, `Client.swift`
 * enrollBegin/enrollApprove, `FamilyPermissions.joinApproval*`).
 * iOS has no v3: the box and its `approve_v3_as_parent` test are the
 * spec for v3. Helper enrollments require v3 because v1/v2 do not
 * bind `membership_kind`.
 */
object EnrollApproval {
    const val ROLE_USER = "user"
    const val ROLE_SUPER_USER = "super_user"
    const val ROLE_FLEDGLING = "fledgling"
    const val KIND_RESIDENT = "resident"
    const val KIND_HELPER = "helper"

    /** Roles shown when letting someone join (iOS `joinApprovalOfferedRoles`). */
    val offeredRoles: List<String> = listOf(ROLE_USER, ROLE_SUPER_USER, ROLE_FLEDGLING)

    /** Kinds shown when letting someone join. Helper forces approval v3. */
    val offeredKinds: List<String> = listOf(KIND_RESIDENT, KIND_HELPER)

    /** Only the founder may enroll a super user (iOS `joinApprovalSelectableRoles`). */
    fun selectableRoles(approverIsFounder: Boolean): List<String> =
        if (approverIsFounder) offeredRoles else listOf(ROLE_USER, ROLE_FLEDGLING)

    fun normalizeRole(role: String?): String = role?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: ROLE_USER

    fun normalizeKind(kind: String?): String = kind?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: KIND_RESIDENT

    /** v3 when the kind is helper, else v2. Never v1 for a signed role/kind. */
    fun approvalVersionFor(role: String?, membershipKind: String?): Int {
        validate(role, membershipKind, sponsorPresent = true)
        return if (normalizeKind(membershipKind) == KIND_HELPER) 3 else 2
    }

    /** Role byte bound into the v2/v3 digest (box `enroll_role_byte`). */
    fun roleByte(role: String?): Byte = when (normalizeRole(role)) {
        ROLE_SUPER_USER -> 1
        ROLE_FLEDGLING -> 2
        ROLE_USER, "founder" -> 0
        else -> throw IllegalArgumentException("Unknown enroll role: $role")
    }

    /** Kind byte bound into the v3 digest (box `enroll_kind_byte`). */
    fun kindByte(membershipKind: String?): Byte = when (normalizeKind(membershipKind)) {
        KIND_HELPER -> 1
        KIND_RESIDENT -> 0
        else -> throw IllegalArgumentException("Unknown membership_kind: $membershipKind")
    }

    /**
     * Sponsor bytes bound into the digest: the sponsor only for a
     * fledgling, 32 zero bytes otherwise (box `sponsor_or_zero`).
     */
    fun sponsorOrZero(role: String?, sponsorHex: String?): ByteArray {
        if (normalizeRole(role) != ROLE_FLEDGLING) return ByteArray(32)
        val hex = sponsorHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("A fledgling needs a sponsor: pick a sponsor first.")
        val bytes = Hex.decode(hex)
        require(bytes.size == 32) { "A fledgling sponsor must be a 32-byte member pubkey." }
        return bytes
    }

    /**
     * Local refusals that mirror the box, so a bad pick never burns the
     * single-use presence challenge: unknown role/kind, helper+fledgling,
     * and a fledgling with no sponsor. The box stays the authority.
     */
    fun validate(role: String?, membershipKind: String?, sponsorPresent: Boolean) {
        roleByte(role)
        kindByte(membershipKind)
        val r = normalizeRole(role)
        val k = normalizeKind(membershipKind)
        require(!(r == ROLE_FLEDGLING && k == KIND_HELPER)) { "Helper members cannot be fledglings." }
        if (r == ROLE_FLEDGLING) {
            require(sponsorPresent) { "A fledgling needs a sponsor: pick a sponsor first." }
        }
    }

    fun validate(role: String?, membershipKind: String?, sponsorHex: String?) =
        validate(role, membershipKind, sponsorPresent = !sponsorHex.isNullOrBlank())

    /**
     * Plain-words refusal for one approval pick, or null when the pick
     * may be signed. The single UI-facing entry: the founder-only
     * super-user rule (box `handle_enroll_approve`: only the founder
     * may enroll a super_user) plus every [validate] rule. UI paths
     * pass their pick in and show the result; they own no copy.
     */
    fun pickError(
        role: String?, membershipKind: String?, sponsorHex: String?,
        approverIsFounder: Boolean,
    ): String? {
        if (normalizeRole(role) == ROLE_SUPER_USER && !approverIsFounder) {
            return "Only the founder can add a super user."
        }
        return try {
            validate(role, membershipKind, sponsorHex)
            null
        } catch (e: IllegalArgumentException) {
            e.message
        }
    }

    /** Default approve role for a pending: its fledgling marker wins, else plain user. */
    fun defaultRoleFor(pending: PendingInfo): String =
        if (pending.isFledgling) ROLE_FLEDGLING else ROLE_USER

    /** Default sponsor for a pending: the sponsor it began with, if any. */
    fun defaultSponsorFor(pending: PendingInfo): String? =
        pending.fledglingSponsorMemberPubkey?.takeIf { it.isNotBlank() }
}
