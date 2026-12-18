package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import java.io.File

/**
 * Adding a second family talks to the box its code names. It used to
 * resolve the active family's saved address first, so a phone already in
 * one family set up, joined or recovered against that family's box.
 */
class ScannedBoxTest {
    private val enrolled = UiState(
        families = listOf(Family(
            Identity.generate("Me").copy(enrolled = true, nodeBaseUrl = "https://first.test/api"), null)),
        activeFamily = 0, screen = Screen.SETTINGS, nodeUrl = "https://first.test/api",
    )

    @Test
    fun everyScannedCodeKeepsItsOwnBoxWhileAFamilyIsActive() {
        val box = "https://second.test/api"
        for (route in listOf(EntryRoute.Setup(box), EntryRoute.Join(box, "code"), EntryRoute.Invite(box, "inv"))) {
            assertEquals(box, enrolled.withScannedEntryRoute(route).entryRoute?.nodeUrl)
        }
    }

    @Test
    fun setupJoinAndRecoveryUseTheScannedBoxOnly() {
        val vm = listOf("src/main", "app/src/main")
            .map { File("$it/java/win/tinyweb/tinyweb/AppViewModel.kt") }.first { it.isFile }.readText()
        for (name in listOf("fun setupFounder(", "fun beginJoin(", "fun recoverWithBackup(")) {
            val body = vm.substringAfter(name).substringBefore("\n    }\n")
            assertTrue(name, body.contains("scannedBoxUrl()"))
            assertFalse(name, body.contains("nodeUrlFor()"))
        }
        assertTrue(vm.contains("private fun scannedBoxUrl(): String? = _state.value.entryRoute?.nodeUrl"))
    }
}
