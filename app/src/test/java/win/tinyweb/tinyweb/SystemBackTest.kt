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
    ) = UiState(
        screen = screen,
        chatGroup = chatGroup,
        entryRoute = entryRoute,
        call = CallSnapshot(phase = callPhase),
    )

    private val group = NodeGroup("ab12", "Book club", "cd34", listOf("aa", "bb"))

    @Test
    fun houseHomeExitsTheApp() {
        assertEquals(BackAction.Exit, backActionFor(state(Screen.HOUSE)))
    }

    @Test
    fun firstRunWithoutScannedCodeExitsTheApp() {
        assertEquals(BackAction.Exit, backActionFor(state(Screen.FIRST_RUN)))
    }

    @Test
    fun subScreensGoUpOneLevelTowardHouse() {
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.LIVING_ROOM)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.KITCHEN)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.BEDROOM)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.SETTINGS)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.ADD_FAMILY)))
    }

    @Test
    fun chatBackMirrorsOnScreenBack() {
        // Group chat's on-screen Back goes to the Living Room; a direct
        // chat's on-screen Back goes straight to the House.
        assertEquals(BackAction.OpenLivingRoom, backActionFor(state(Screen.CHAT, chatGroup = group)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.CHAT, chatGroup = null)))
    }

    @Test
    fun playersCloseToTheLivingRoom() {
        assertEquals(BackAction.CloseTvPlayer, backActionFor(state(Screen.TV_PLAYER)))
    }

    @Test
    fun familyMapGoesBackToTheKitchen() {
        // The map's on-screen affordance is its "Kitchen" button.
        assertEquals(BackAction.OpenKitchen, backActionFor(state(Screen.FAMILY_MAP)))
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
    fun addFamilyWithScannedCodeStartsOverThenGoesHouse() {
        // First back clears the scan (Start over); with no scan left,
        // the next back follows the on-screen Back button to the House.
        val route = EntryRoute.Invite("https://dev.tinyweb.win/api", "0123456789abcdef0123456789abcdef")
        assertEquals(BackAction.ClearEntryRoute, backActionFor(state(Screen.ADD_FAMILY, entryRoute = route)))
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.ADD_FAMILY, entryRoute = null)))
    }

    @Test
    fun callOverlaySwallowsBackInEveryCallPhase() {
        for (phase in listOf(CallPhase.OUTGOING, CallPhase.INCOMING, CallPhase.CONNECTING, CallPhase.IN_CALL)) {
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.HOUSE, callPhase = phase)))
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.BEDROOM, callPhase = phase)))
            assertEquals(BackAction.Ignore, backActionFor(state(Screen.CHAT, chatGroup = group, callPhase = phase)))
        }
    }

    @Test
    fun idleCallDoesNotSwallowBack() {
        assertEquals(BackAction.GoHouse, backActionFor(state(Screen.BEDROOM, callPhase = CallPhase.IDLE)))
        assertEquals(BackAction.Exit, backActionFor(state(Screen.HOUSE, callPhase = CallPhase.IDLE)))
    }

    @Test
    fun everyScreenHasABackDecision() {
        // No screen may fall through to an unhandled case: each one is
        // listed here so adding a Screen forces a back decision.
        val expected = mapOf(
            Screen.FIRST_RUN to BackAction.Exit,
            Screen.PENDING to BackAction.AbandonJoin,
            Screen.HOUSE to BackAction.Exit,
            Screen.LIVING_ROOM to BackAction.GoHouse,
            Screen.KITCHEN to BackAction.GoHouse,
            Screen.BEDROOM to BackAction.GoHouse,
            Screen.CHAT to BackAction.GoHouse,
            Screen.SETTINGS to BackAction.GoHouse,
            Screen.FRONT_DOOR to BackAction.GoHouse,
            Screen.ADD_FAMILY to BackAction.GoHouse,
            Screen.SCAN_ENTRY to BackAction.CloseScanner,
            Screen.FAMILY_MAP to BackAction.OpenKitchen,
            Screen.TV_PLAYER to BackAction.CloseTvPlayer,
            Screen.GAME_ROOM to BackAction.GoHouse,
            Screen.GAME_MATCH to BackAction.OpenGameRoom,
            Screen.TROPHY_SHELF to BackAction.OpenGameRoom,
            Screen.PERSON to BackAction.OpenSettings,
            Screen.MONITORING_MEMBER to BackAction.OpenPerson,
            Screen.MONITORING_THREAD to BackAction.OpenMonitoringMember,
            Screen.PHOTO_WALL to BackAction.OpenLivingRoom,
            Screen.PHOTO_DETAIL to BackAction.OpenPhotoWall,
            Screen.STREET to BackAction.GoHouse,
            Screen.STREET_HOUSE to BackAction.OpenStreet,
            Screen.NEIGHBORHOODS to BackAction.GoHouse,
        )
        assertEquals(Screen.entries.toSet(), expected.keys)
        for ((screen, action) in expected) {
            assertEquals("screen $screen", action, backActionFor(state(screen)))
        }
    }
}
