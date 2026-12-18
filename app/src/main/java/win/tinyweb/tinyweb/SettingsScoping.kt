package win.tinyweb.tinyweb

import win.tinyweb.wire.NeighborhoodUrls

/**
 * Scoping rule for Settings and the Front Door (brief
 * `BRIEF-settings-android` / iOS `BRIEF-settings-frontdoor-scoping-ios`):
 * both surfaces show the ACTIVE family/neighborhood only. The family
 * switcher itself and device-level items stay global — the one documented
 * exception. Pure value logic: no Compose, no storage, unit-testable.
 */
enum class SettingsScope {
    /** Data of the active [Family] (its box, roster, config). */
    ACTIVE_FAMILY,
    /** Data of the active neighborhood (the active record is a clan). */
    ACTIVE_NEIGHBORHOOD,
    /** This phone as a whole, across every family on it. */
    GLOBAL,
}

/** One row of the Utility Room (see [SettingsScreen] in MainActivity). */
enum class SettingsItem {
    FAMILY_SWITCHER,
    YOUR_DEVICES,
    BACKUP_KEY,
    BOX_SYNC,
    PEOPLE_PERMISSIONS,
    LOCATION_SHARING,
    PENDING,
    JOIN_OR_SET_UP;

    val scope: SettingsScope
        get() = when (this) {
            FAMILY_SWITCHER, YOUR_DEVICES, JOIN_OR_SET_UP -> SettingsScope.GLOBAL
            BACKUP_KEY, BOX_SYNC, PEOPLE_PERMISSIONS, LOCATION_SHARING, PENDING -> SettingsScope.ACTIVE_FAMILY
        }
}

/** One row of the Front Door (see [FrontDoorScreen] in MainActivity). */
enum class FrontDoorItem {
    FAMILY_SWITCHER,
    JOIN_OR_SET_UP,
    REMOTE_INVITE,
    FOUND_NEIGHBORHOOD,
    NEIGHBORHOOD_INVITE,
    NEIGHBORHOOD_MEMBERS,
    FOUNDER_INBOX,
    APPROVE_JOIN,
    PENDING;

    val scope: SettingsScope
        get() = when (this) {
            FAMILY_SWITCHER, JOIN_OR_SET_UP -> SettingsScope.GLOBAL
            NEIGHBORHOOD_INVITE, NEIGHBORHOOD_MEMBERS -> SettingsScope.ACTIVE_NEIGHBORHOOD
            REMOTE_INVITE, FOUND_NEIGHBORHOOD, FOUNDER_INBOX, APPROVE_JOIN, PENDING -> SettingsScope.ACTIVE_FAMILY
        }
}

/**
 * Whether one family's box is the same box as another's: the primary base
 * matches. A clan record only counts as the active home family's own
 * neighborhood when it lives on that family's box.
 */
object FamilyBoxScope {
    fun isSameBox(lhs: Family, rhs: Family): Boolean =
        NeighborhoodUrls.primaryBase(lhs.identity.nodeBaseUrl) ==
            NeighborhoodUrls.primaryBase(rhs.identity.nodeBaseUrl)

    /** True when [active] is a home family that belongs to a neighborhood, or has its own clan sibling on its box. */
    fun activeFamilyHasOwnNeighborhood(active: Family?, families: List<Family>): Boolean {
        if (active == null || active.kind == FamilyKind.CLAN) return false
        if (active.neighborhoods.isNotEmpty()) return true
        return families.any { it.kind == FamilyKind.CLAN && isSameBox(it, active) }
    }

    /** The active record's own clan sibling on the same box, if any. */
    fun ownClanRecord(active: Family?, families: List<Family>): Family? {
        if (active == null) return null
        if (active.kind == FamilyKind.CLAN) return active
        return families.firstOrNull { it.kind == FamilyKind.CLAN && isSameBox(it, active) }
    }
}

/** Front Door card visibility, scoped to the active family (pure gates for tests and UI). */
object FrontDoorScoping {
    /** "Start a neighborhood": home founders only, active family has no own neighborhood. */
    fun showsFoundNeighborhood(
        isFamilyFounder: Boolean,
        isClanFamily: Boolean,
        activeFamilyHasOwnNeighborhood: Boolean,
    ): Boolean = isFamilyFounder && !isClanFamily && !activeFamilyHasOwnNeighborhood

    fun showsNeighborhoodInviteTools(
        isClanFamily: Boolean,
        isNeighborhoodFounder: Boolean,
        activeFamilyHasOwnNeighborhood: Boolean,
    ): Boolean {
        if (isClanFamily) return isNeighborhoodFounder
        return activeFamilyHasOwnNeighborhood
    }

    fun showsNeighborhoodMembers(isClanFamily: Boolean): Boolean = isClanFamily

    /** Founder inbox: active home founder only; never inside a neighborhood. */
    fun showsFounderInbox(isFamilyFounder: Boolean, isClanFamily: Boolean): Boolean =
        isFamilyFounder && !isClanFamily
}
