package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.NodeGroup

class SystemBackTest {

    private fun state(
        screen: Screen,
        chatGroup: NodeGroup? = null,
        entryRoute: EntryRoute? = null,
        callPhase: CallPhase = CallPhase.IDLE,
        cameFrom: Screen? = null,
        enabledApps: List<String>? = null,
        neighborhoodUrl: String? = null,
    ) = UiState(
        screen = screen,
        chatGroup = chatGroup,
        entryRoute = entryRoute,
        call = CallSnapshot(phase = callPhase),
        cameFrom = cameFrom,
        enabledApps = enabledApps,
        neighborhoodUrl = neighborhoodUrl,
    )

    private fun shows(screen: Screen) = BackAction.Show(screen)

    private val group = NodeGroup("ab12", "Book club", "cd34", listOf("aa", "bb"))

    @Test
    fun theFirstTabExitsTheAppAndTheOthersGoThereFirst() {
        assertEquals(BackAction.Exit, backActionFor(state(Screen.CHATS)))
        for (screen in listOf(Screen.PHOTO_WALL, Screen.CALENDAR, Screen.GAMES, Screen.MORE)) {
            assertEquals(shows(Screen.CHATS), backActionFor(state(screen)))
        }
    }

    @Test
    fun withChatsSwitchedOffTheNextTabIsTheFirst() {
        val apps = listOf("photos", "calendar")
        assertEquals(BackAction.Exit, backActionFor(state(Screen.PHOTO_WALL, enabledApps = apps)))
        assertEquals(shows(Screen.PHOTO_WALL), backActionFor(state(Screen.MORE, enabledApps = apps)))
        // Standing on the tab that went is standing on the first one left.
        assertEquals(BackAction.Exit, backActionFor(state(Screen.CHATS, enabledApps = apps)))
    }

    @Test
    fun aNeighborhoodsPageGoesBackToTheFamilyAndItsScreensToThatPage() {
        val url = "https://box.test/d/elm"
        assertEquals(BackAction.LeaveNeighborhood, backActionFor(state(Screen.NEIGHBORHOOD_HOME, neighborhoodUrl = url)))
        assertEquals(BackAction.LeaveNeighborhood, backActionFor(state(Screen.CHATS, neighborhoodUrl = url)))
        for (screen in listOf(Screen.PHOTO_WALL, Screen.CALENDAR, Screen.STREET, Screen.MEMBER_FAMILIES)) {
            assertEquals(shows(Screen.NEIGHBORHOOD_HOME), backActionFor(state(screen, neighborhoodUrl = url)))
        }
    }

    @Test
    fun firstRunWithoutScannedCodeExitsTheApp() {
        assertEquals(BackAction.Exit, backActionFor(state(Screen.FIRST_RUN)))
    }

    @Test
    fun everyChatGoesBackToTheListOfChats() {
        assertEquals(shows(Screen.CHATS), backActionFor(state(Screen.CHAT, chatGroup = group)))
        assertEquals(shows(Screen.CHATS), backActionFor(state(Screen.CHAT, chatGroup = null)))
    }

    @Test
    fun aScreenWithMoreThanOneWayInGoesBackToWhereItWasOpened() {
        assertEquals(shows(Screen.CHATS), backActionFor(state(Screen.ADD_SOMEONE, cameFrom = Screen.CHATS)))
        assertEquals(shows(Screen.MORE), backActionFor(state(Screen.ADD_SOMEONE, cameFrom = Screen.MORE)))
        assertEquals(shows(Screen.PROFILE), backActionFor(state(Screen.FAMILY_MAP, cameFrom = Screen.PROFILE)))
        assertEquals(shows(Screen.CHAT), backActionFor(state(Screen.PROFILE, cameFrom = Screen.CHAT)))
        assertEquals(shows(Screen.FAMILY_MAP), backActionFor(state(Screen.PROFILE, cameFrom = Screen.FAMILY_MAP)))
        assertEquals(shows(Screen.SETTINGS), backActionFor(state(Screen.NEIGHBORHOODS, cameFrom = Screen.SETTINGS)))
    }

    @Test
    fun thePlayerClosesOnItsOwnWay() {
        assertEquals(BackAction.CloseTvPlayer, backActionFor(state(Screen.TV_PLAYER)))
    }

    @Test
    fun scannerBackClosesTheScanner() {
        assertEquals(BackAction.CloseScanner, backActionFor(state(Screen.SCAN_ENTRY)))
    }

    @Test
    fun waitingScreenBackAbandonsTheJoin() {
        assertEquals(BackAction.AbandonJoin, backActionFor(state(Screen.PENDING)))
    }

    @Test
    fun scannedEntryBackStartsOverBeforeLeaving() {
        val route = EntryRoute.Join("https://dev.tinyweb.win/api", "invite-code")
        assertEquals(BackAction.ClearEntryRoute, backActionFor(state(Screen.FIRST_RUN, entryRoute = route)))
        assertEquals(BackAction.ClearEntryRoute, backActionFor(state(Screen.ADD_FAMILY, entryRoute = route)))
    }

    @Test
    fun addFamilyWithScannedCodeStartsOverThenGoesBack() {
        // First back clears the scan (Start over); with no scan left, the
        // next goes to Settings, or where a tapped link found this person.
        val route = EntryRoute.Invite("https://dev.tinyweb.win/api", "0123456789abcdef0123456789abcdef")
        assertEquals(BackAction.ClearEntryRoute, backActionFor(state(Screen.ADD_FAMILY, entryRoute = route, cameFrom = Screen.SETTINGS)))
        assertEquals(shows(Screen.SETTINGS), backActionFor(state(Screen.ADD_FAMILY, cameFrom = Screen.SETTINGS)))
        assertEquals(BackAction.GoHome, backActionFor(state(Screen.ADD_FAMILY)))
    }

    @Test
    fun callOverlaySwallowsBackInEveryCallPhase() {
        for (phase in listOf(CallPhase.OUTGOING, CallPhase.INCOMING, CallPhase.CONNECTING, CallPhase.IN_CALL)) {
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.CHATS, callPhase = phase)))
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.PROFILE, callPhase = phase)))
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.CHAT, chatGroup = group, callPhase = phase)))
        }
    }

    @Test
    fun everyScreenHasABackDecision() {
        // No screen may fall through to an unhandled case: each one is
        // listed here so adding a Screen forces a back decision.
        val expected = mapOf<Screen, BackAction>(
            Screen.FIRST_RUN to BackAction.Exit,
            Screen.PENDING to BackAction.AbandonJoin,
            Screen.ADD_FAMILY to BackAction.GoHome,
            Screen.SCAN_ENTRY to BackAction.CloseScanner,
            Screen.CHATS to BackAction.Exit,
            Screen.PHOTO_WALL to shows(Screen.CHATS),
            Screen.CALENDAR to shows(Screen.CHATS),
            Screen.GAMES to shows(Screen.CHATS),
            Screen.MORE to shows(Screen.CHATS),
            Screen.CHAT to shows(Screen.CHATS),
            Screen.PROFILE to shows(Screen.CHATS),
            Screen.PHOTO_DETAIL to shows(Screen.PHOTO_WALL),
            Screen.GAME_MATCH to shows(Screen.GAMES),
            Screen.TROPHY_SHELF to shows(Screen.GAMES),
            Screen.TV_PLAYER to BackAction.CloseTvPlayer,
            Screen.ADD_SOMEONE to shows(Screen.MORE),
            Screen.FAMILY_MAP to shows(Screen.MORE),
            Screen.SETTINGS to shows(Screen.MORE),
            Screen.PERSON to shows(Screen.SETTINGS),
            Screen.MONITORING_MEMBER to shows(Screen.PERSON),
            Screen.MONITORING_THREAD to shows(Screen.MONITORING_MEMBER),
            Screen.NEIGHBORHOODS to shows(Screen.MORE),
            // A family has no neighborhood page: it is standing on its first tab.
            Screen.NEIGHBORHOOD_HOME to BackAction.Exit,
            Screen.MEMBER_FAMILIES to shows(Screen.NEIGHBORHOOD_HOME),
            Screen.STREET to shows(Screen.NEIGHBORHOOD_HOME),
        )
        assertEquals(Screen.entries.toSet(), expected.keys)
        for ((screen, action) in expected) {
            assertEquals("screen $screen", action, backActionFor(state(screen)))
        }
    }

    @Test
    fun goingBackAlwaysEndsAtTheWayOut() {
        // From any screen, however it was opened, back never goes in circles.
        for (screen in Screen.entries) for (from in Screen.entries + null) {
            var at = state(screen, cameFrom = from)
            var steps = 0
            while (true) {
                val next = backActionFor(at) as? BackAction.Show ?: break
                at = at.copy(screen = next.screen, cameFrom = null)
                check(++steps < 8) { "$screen opened from $from goes round" }
            }
        }
    }
}
