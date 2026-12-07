package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import java.io.File

class NameStepSheetTest {

    private fun identity(name: String, enrolled: Boolean, seed: Byte) = Identity(
        ByteArray(32) { seed }, ByteArray(32) { seed },
        ByteArray(32) { (seed + 1).toByte() }, ByteArray(32) { (seed + 1).toByte() },
        name, "android", enrolled, "https://dev.tinyweb.win/api",
    )

    private fun enrolledState(screen: Screen) = UiState(
        families = listOf(Family(identity("Parent", enrolled = true, 7), null)),
        activeFamily = 0,
        screen = screen,
    )

    @Test
    fun enrolledSettingsScanAcceptsRawUnencodedSetupPayload() {
        // The exact payload a real box's setup code carried: the node
        // value is NOT percent-encoded (iOS 675eff2 regression).
        val route = EntryCode.parse("tinyweb://v1/setup?node=https://home.tinyweb.win")
        assertEquals(EntryRoute.Setup("https://home.tinyweb.win"), route)

        val before = enrolledState(Screen.SETTINGS)
        val next = before.withScannedEntryRoute(route)

        assertEquals(route, next.entryRoute)
        assertNull(next.scanMessage)
        // Nothing is added or moved until the name step completes; the
        // model is still enrolled on the original family, on its screen.
        assertEquals(before.families, next.families)
        assertEquals(0, next.activeFamily)
        assertEquals(before.identity, next.identity)
        assertEquals("https://dev.tinyweb.win/api", next.identity!!.nodeBaseUrl)
        assertTrue(next.identity!!.enrolled)
        assertEquals(Screen.SETTINGS, next.screen)
        assertTrue(next.showsNameStepSheet())
    }

    @Test
    fun enrolledFrontDoorAndAddFamilyScansAlsoShowSheetOnSameScreen() {
        val join = EntryRoute.Join("https://home.tinyweb.win", "invite-code")
        val frontDoor = enrolledState(Screen.FRONT_DOOR).withScannedEntryRoute(join)
        assertEquals(Screen.FRONT_DOOR, frontDoor.screen)
        assertTrue(frontDoor.showsNameStepSheet())
        assertEquals("invite-code", frontDoor.scannedJoinInvite)

        val addFamily = enrolledState(Screen.ADD_FAMILY)
            .withScannedEntryRoute(EntryRoute.Invite("https://home.tinyweb.win", "0123456789abcdef0123456789abcdef"))
        assertEquals(Screen.ADD_FAMILY, addFamily.screen)
        assertTrue(addFamily.showsNameStepSheet())
    }

    @Test
    fun enrolledScannerScanReturnsToSettingsWithSheet() {
        val next = enrolledState(Screen.SCAN_ENTRY)
            .withScannedEntryRoute(EntryRoute.Setup("https://home.tinyweb.win"))
        assertEquals(Screen.SETTINGS, next.screen)
        assertTrue(next.showsNameStepSheet())
    }

    @Test
    fun unenrolledScanKeepsFullScreenFirstRunFlow() {
        val noFamily = UiState(screen = Screen.FIRST_RUN)
            .withScannedEntryRoute(EntryRoute.Setup("https://home.tinyweb.win"))
        assertEquals(Screen.FIRST_RUN, noFamily.screen)
        assertFalse(noFamily.showsNameStepSheet())

        val pending = UiState(
            families = listOf(Family(identity("Joiner", enrolled = false, 1), null)),
            activeFamily = 0,
            screen = Screen.PENDING,
        ).withScannedEntryRoute(EntryRoute.Join("https://home.tinyweb.win", "invite-code"))
        assertEquals(Screen.FIRST_RUN, pending.screen)
        assertFalse(pending.showsNameStepSheet())
    }

    @Test
    fun noRouteMeansNoSheet() {
        assertFalse(enrolledState(Screen.SETTINGS).showsNameStepSheet())
    }

    @Test
    fun dismissingSheetClearsEntryRoute() {
        val shown = enrolledState(Screen.SETTINGS)
            .withScannedEntryRoute(EntryRoute.Setup("https://home.tinyweb.win"))
            .copy(scanMessage = "That code did not work.")
        val dismissed = shown.afterEntryRouteCleared()
        assertNull(dismissed.entryRoute)
        assertNull(dismissed.scanMessage)
        assertNull(dismissed.scannedJoinInvite)
        assertNull(dismissed.scannedInviteId)
        assertFalse(dismissed.showsNameStepSheet())
        assertEquals(Screen.SETTINGS, dismissed.screen)
        assertEquals(shown.families, dismissed.families)
    }

    @Test
    fun systemBackDismissesSheetBeforeLeavingScreen() {
        val shown = enrolledState(Screen.FRONT_DOOR)
            .withScannedEntryRoute(EntryRoute.Setup("https://home.tinyweb.win"))
        assertEquals(BackAction.ClearEntryRoute, backActionFor(shown))
    }

    @Test
    fun sheetIsPresentedAtRootWithErrorInsideAndDismissClearingRoute() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("ModalBottomSheet"))
        assertTrue(main.contains("showsNameStepSheet()"))
        val sheetStart = main.indexOf("private fun NameStepSheet")
        assertTrue("missing NameStepSheet", sheetStart >= 0)
        val sheet = main.substring(sheetStart)
        val sheetBody = sheet.substring(0, Regex("\n@Composable").find(sheet, 1)?.range?.first ?: sheet.length)
        assertTrue(sheetBody.contains("onDismissRequest = { vm.clearEntryRoute() }"))
        assertTrue(sheetBody.contains("scanMessage"))
        assertTrue(sheetBody.contains("s.error"))
        assertTrue(sheetBody.contains("ScannedNameStepContent"))
    }

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }
}
