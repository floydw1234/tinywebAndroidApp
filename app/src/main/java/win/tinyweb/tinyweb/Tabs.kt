package win.tinyweb.tinyweb

/**
 * The tabs along the bottom, in the order they stand there. What a tab
 * is called and the screen it starts with are decided here, when it is
 * hidden in [visibleTabs], and its picture in TabBar.kt.
 */
enum class AppTab(val title: String, val first: Screen) {
    CHATS("Chats", Screen.CHATS),
    PHOTOS("Photos", Screen.PHOTO_WALL),
    CALENDAR("Calendar", Screen.CALENDAR),
    GAMES("TV & games", Screen.GAMES),
    MORE("More", Screen.MORE),
}

/** False once the family switched [name] off. Nothing is hidden before the box has said. */
fun UiState.appOn(name: String): Boolean = enabledApps?.contains(name) ?: true

/** A tab goes with its app: the family may have switched one off. */
fun UiState.visibleTabs(): List<AppTab> = AppTab.entries.filter {
    when (it) {
        AppTab.CHATS -> appOn("messages")
        AppTab.PHOTOS -> appOn("photos")
        AppTab.CALENDAR -> appOn("calendar")
        AppTab.GAMES, AppTab.MORE -> true
    }
}

/** Where this family opens: its first tab, or a neighborhood's own first page. */
fun UiState.frontScreen(): Screen =
    if (isClanSpace() || neighborhoodUrl != null) Screen.NEIGHBORHOOD_HOME else visibleTabs().first().first

/**
 * The screen to draw. It is [UiState.screen], unless that is the first
 * screen of a tab that is not there: the family switched it off, or this
 * is a neighborhood, which has a page of its own in place of the tabs.
 */
fun UiState.shownScreen(): Screen {
    val inNeighborhood = frontScreen() == Screen.NEIGHBORHOOD_HOME
    val stands = when (screen) {
        Screen.CHATS, Screen.GAMES, Screen.MORE -> !inNeighborhood && screen in visibleTabs().map { it.first }
        Screen.PHOTO_WALL, Screen.CALENDAR -> screen in visibleTabs().map { it.first }
        Screen.NEIGHBORHOOD_HOME -> inNeighborhood
        else -> true
    }
    return if (stands) screen else frontScreen()
}

/**
 * The tab a screen belongs to, lit while it is open; null for the
 * screens that come before the tabs, a neighborhood's, and those that
 * need the whole height (a chat, a game, the TV, the scanner).
 */
fun UiState.shownTab(): AppTab? {
    fun tabOf(screen: Screen): AppTab? = when (screen) {
        Screen.CHATS -> AppTab.CHATS
        Screen.PHOTO_WALL, Screen.PHOTO_DETAIL -> AppTab.PHOTOS
        Screen.CALENDAR -> AppTab.CALENDAR
        Screen.GAMES, Screen.TROPHY_SHELF -> AppTab.GAMES
        Screen.MORE, Screen.SETTINGS, Screen.PERSON, Screen.MONITORING_MEMBER, Screen.MONITORING_THREAD,
        Screen.NEIGHBORHOODS -> AppTab.MORE
        Screen.PROFILE -> AppTab.CHATS
        Screen.ADD_SOMEONE, Screen.FAMILY_MAP -> if (cameFrom == Screen.CHATS || cameFrom == Screen.PROFILE) AppTab.CHATS else AppTab.MORE
        Screen.FIRST_RUN, Screen.PENDING, Screen.ADD_FAMILY, Screen.SCAN_ENTRY, Screen.CHAT, Screen.GAME_MATCH,
        Screen.TV_PLAYER, Screen.NEIGHBORHOOD_HOME, Screen.MEMBER_FAMILIES, Screen.STREET -> null
    }
    if (frontScreen() == Screen.NEIGHBORHOOD_HOME) return null
    return tabOf(shownScreen())?.takeIf { it in visibleTabs() }
}

/** True on the screens where the TV and the tables are asked for news every few seconds. */
internal fun Screen.asksForGames(): Boolean =
    this == Screen.GAMES || this == Screen.GAME_MATCH || this == Screen.TROPHY_SHELF || this == Screen.TV_PLAYER

/**
 * The number on a tab: how much is new there, or how many things wait
 * for this person. What is new goes once it is seen, what waits goes
 * once it is done.
 */
fun UiState.badge(tab: AppTab, attention: Attention = attention()): Int = when (tab) {
    AppTab.CHATS -> chatRows().sumOf { it.unread }
    AppTab.PHOTOS -> unseenPhotoCount
    AppTab.CALENDAR -> attention.calendar
    AppTab.GAMES -> attention.games
    AppTab.MORE -> attention.more
}
