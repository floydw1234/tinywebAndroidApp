package win.tinyweb.tinyweb

/**
 * P5 clan (neighborhood) spaces scoping.
 *
 * Governing rule: social life crosses, household operations stay home.
 * A clan family is the same house screens re-aimed at the clan dataset
 * (its node base is the clan `/d/<name>` base, so every existing
 * NodeClient call already reads and writes the clan dataset). This file
 * is the single place that decides what crosses and what stays home.
 *
 * Box ground truth (~/TinywebRust/rust/src/api.rs):
 * `neighborhood_refuses_route` refuses Chores, Locations,
 * LocationUpdate, Location, LocationHistory, HouseholdDevices,
 * Monitoring* and FamilyMonitoring/FamilyVisibility on a neighborhood
 * dataset, and `handle_content_submit` refuses content types
 * 181/182 (chores) and 164 (location) there. The client mirrors that
 * refusal here so house-only screens never even open in a clan.
 */
object ClanSpaces {
    /** `dataset_kind` value the box sends for a neighborhood dataset. */
    const val DATASET_KIND_NEIGHBORHOOD: String = "neighborhood"

    /** Features that cross into the clan view (brief scope 2). */
    val CROSSED_FEATURES: List<String> = listOf(
        "bulletin chat",
        "messages",
        "photo wall",
        "events",
        "announcements",
    )

    /** Features that must not appear in the clan view (brief scope 3). */
    val EXCLUDED_FEATURES: List<String> = listOf(
        "chores",
        "shopping",
        "bedrooms",
        "parent controls",
        "monitoring",
        "utility room",
        "game room",
    )

    /** True when this family/dataset is a clan (neighborhood) space. */
    fun isClan(kind: FamilyKind?, datasetKind: String?): Boolean =
        kind == FamilyKind.CLAN ||
            datasetKind?.trim()?.equals(DATASET_KIND_NEIGHBORHOOD, ignoreCase = true) == true

    /** Kind implied by a box `dataset_kind`; neighborhood maps to CLAN, anything else keeps [fallback]. */
    fun kindForDatasetKind(datasetKind: String?, fallback: FamilyKind): FamilyKind =
        if (datasetKind?.trim()?.equals(DATASET_KIND_NEIGHBORHOOD, ignoreCase = true) == true) {
            FamilyKind.CLAN
        } else {
            fallback
        }

    /** House-only loaders refuse to run at all on a clan (neighborhood) model:
     *  the box refuses those routes on the hood dataset by design, so the
     *  loader early-returns instead of issuing a call that cannot succeed. */
    fun houseLoaderMayRun(isClan: Boolean): Boolean = !isClan

    // Excluded-feature gates: every one is false in a clan.
    fun showsBedrooms(isClan: Boolean): Boolean = !isClan
    fun showsChores(isClan: Boolean): Boolean = !isClan
    fun showsShopping(isClan: Boolean): Boolean = !isClan
    fun showsFamilyMap(isClan: Boolean): Boolean = !isClan
    fun showsMonitoring(isClan: Boolean): Boolean = !isClan
    fun showsParentControls(isClan: Boolean): Boolean = !isClan
    fun showsUtilityRoom(isClan: Boolean): Boolean = !isClan
    fun showsGames(isClan: Boolean): Boolean = !isClan
    fun showsWatchTv(isClan: Boolean): Boolean = !isClan
    /** The board is a group space: no list of private chats on it. */
    fun showsDirectChats(isClan: Boolean): Boolean = !isClan

    // Crossed-feature gates: every one stays available in a clan.
    fun showsPhotoWall(isClan: Boolean): Boolean = true
    fun showsEvents(isClan: Boolean): Boolean = true

    /** House hub title in a clan; the home wording otherwise. */
    fun houseTitle(isClan: Boolean): String = if (isClan) "Neighborhood" else "House"

    /** The shared bulletin's room: a board in a neighborhood, a room at home. */
    fun livingRoomTitle(isClan: Boolean): String = if (isClan) "Bulletin Board" else "Living Room"

    /** Calendar hub title in a clan (events without the chore chart / family map). */
    fun kitchenTitle(isClan: Boolean): String =
        if (isClan) "Neighborhood — Clan events" else "Kitchen — Family calendar"

    /**
     * In a neighborhood the Bulletin Board is the room and the chat in
     * it is the Group Chat (Will, Dec 26), whatever name an older box
     * still gives it. Every other chat goes by its own name.
     */
    const val NEIGHBORHOOD_CHAT = "Group Chat"

    fun groupChatName(isClan: Boolean, group: win.tinyweb.wire.NodeGroup): String =
        if (isClan && group.isBulletin) NEIGHBORHOOD_CHAT else group.name

    /** Bulletin card label: the Group Chat in a clan, the family's chat by its name at home. */
    fun bulletinLabel(isClan: Boolean, groupName: String): String =
        if (isClan) "📋 $NEIGHBORHOOD_CHAT" else "📋 Family bulletin — $groupName"
}

/** True when [state]'s active family is a clan space. */
fun UiState.isClanSpace(): Boolean =
    ClanSpaces.isClan(families.getOrNull(activeFamily)?.kind, datasetKind)

/** Bedrooms for a viewer, with the clan gate applied on top of the helper gate. */
fun bedroomsForClanViewer(
    members: List<win.tinyweb.wire.NodeUser>,
    myMemberHex: String?,
    isHelper: Boolean,
    isClan: Boolean,
): List<win.tinyweb.wire.NodeUser> =
    if (isClan) emptyList() else bedroomsForViewer(members, myMemberHex, isHelper)
