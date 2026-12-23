package win.tinyweb.tinyweb

import win.tinyweb.wire.FamilyNeighborhood
import win.tinyweb.wire.NeighborhoodUrls

/**
 * One neighborhood a family belongs to (iOS `NeighborhoodMembership`).
 * It is stored on the family's own record, never as another family: the
 * family is the same people with the same keys, on the same box.
 */
data class NeighborhoodMembership(
    /** The neighborhood's own base on this family's box (`<box>/d/<name>`); also its id. */
    val hoodBaseUrl: String,
    val name: String? = null,
    val lastEntered: MutableMap<String, Long> = mutableMapOf(),
    val dismissedAnnouncementId: String? = null,
) {
    val displayLabel: String get() = name?.trim()?.ifEmpty { null } ?: "Neighborhood"
    val dataset: String get() = NeighborhoodUrls.datasetOf(hoodBaseUrl) ?: NeighborhoodUrls.DEFAULT_DATASET
}

/** This family's record as its neighborhood at [hoodBaseUrl] sees it; null once it has left. */
fun Family.inNeighborhood(hoodBaseUrl: String): Family? {
    val membership = neighborhoods.firstOrNull { it.hoodBaseUrl == hoodBaseUrl } ?: return null
    return copy(
        identity = identity.copy(nodeBaseUrl = hoodBaseUrl),
        kind = FamilyKind.CLAN,
        householdName = membership.displayLabel,
        lastEntered = membership.lastEntered,
        dismissedAnnouncementId = membership.dismissedAnnouncementId,
    )
}

/**
 * Applies a change made inside a neighborhood. Only what belongs to the
 * neighborhood is taken from it; nothing a neighborhood does can change
 * the family's own box, name or settings.
 */
fun Family.updatedInNeighborhood(hoodBaseUrl: String, transform: (Family) -> Family): Family {
    val changed = transform(inNeighborhood(hoodBaseUrl) ?: return this)
    return copy(
        neighborhoods = neighborhoods.map {
            if (it.hoodBaseUrl != hoodBaseUrl) it
            else it.copy(lastEntered = changed.lastEntered, dismissedAnnouncementId = changed.dismissedAnnouncementId)
        },
    )
}

/** This family with [hoodBaseUrl] among its neighborhoods; a known one only learns its new [name]. */
fun Family.joining(hoodBaseUrl: String, name: String?): Family =
    if (neighborhoods.any { it.hoodBaseUrl == hoodBaseUrl }) {
        copy(neighborhoods = neighborhoods.map { if (it.hoodBaseUrl == hoodBaseUrl) it.copy(name = name ?: it.name) else it })
    } else {
        copy(neighborhoods = neighborhoods + NeighborhoodMembership(hoodBaseUrl, name))
    }

fun Family.leaving(hoodBaseUrl: String): Family =
    copy(neighborhoods = neighborhoods.filterNot { it.hoodBaseUrl == hoodBaseUrl })

/**
 * This family with exactly the neighborhoods its box lists. One the phone
 * already had keeps what the phone knows about it (read marks, dismissed
 * notes); one the box does not list is gone.
 */
fun Family.withNeighborhoods(boxUrl: String, listed: List<FamilyNeighborhood>): Family = copy(
    neighborhoods = listed.distinctBy { it.dataset }.map { given ->
        val url = NeighborhoodUrls.hoodBase(boxUrl, given.dataset)
        val known = neighborhoods.firstOrNull { it.hoodBaseUrl == url } ?: NeighborhoodMembership(url)
        known.copy(name = given.name.ifBlank { null } ?: known.name)
    },
)

/** The family name to start a neighborhood under (iOS `FoundingNamePlan`). */
sealed interface FoundingName {
    data class Saved(val name: String) : FoundingName
    data class SaveFirst(val name: String) : FoundingName
    data class Refused(val message: String) : FoundingName

    companion object {
        fun plan(currentName: String?, typedName: String?): FoundingName {
            currentName?.trim()?.ifEmpty { null }?.let { return Saved(it) }
            val typed = typedName?.trim().orEmpty()
            return when {
                typed.isEmpty() -> Refused("Give your family a name below, then found the neighborhood.")
                !FamilyLineCodec.isStorableText(typed) -> Refused(ENTERED_HOUSEHOLD_NAME_SEPARATOR_MESSAGE)
                else -> SaveFirst(typed)
            }
        }
    }
}
