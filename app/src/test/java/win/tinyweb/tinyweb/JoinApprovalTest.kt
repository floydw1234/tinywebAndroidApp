package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JoinApprovalTest {

    private val codeHex = "00112233445566778899aabbccddeeff"

    private fun joined(vararg parts: String): String = parts.joinToString("")

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun section(source: String, name: String): String {
        val start = source.indexOf("private fun $name")
        assertTrue("missing composable $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    private fun vmFunction(source: String, name: String): String {
        val start = source.indexOf("fun $name")
        assertTrue("missing function $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n    fun ").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    private fun row(address: String, name: String, code: String = codeHex) = NearbyJoinerUi(
        address = address, code = code, displayName = name,
        bandLabel = "Nearby", isWeak = false, rssi = -65,
    )

    @Test
    fun allowButtonNamesThePersonBeingLetIn() {
        assertEquals("Allow Kid to join", allowButtonLabel("Kid"))
        assertEquals("Allow Sam to join", allowButtonLabel("Sam"))
    }

    @Test
    fun approvalFailureStaysOnItsRowAndClearsOnRetry() {
        val rows = listOf(row("AA:1", "Kid"), row("AA:2", "Sam", "00000000000000000000000000000018"))
        val failed = rows.withApprovalError("AA:1", "The box couldn't confirm you were together. Try again side by side.")
        assertEquals("The box couldn't confirm you were together. Try again side by side.", failed[0].approvalError)
        assertNull(failed[1].approvalError)
        val retrying = failed.clearingApprovalError("AA:1")
        assertNull(retrying[0].approvalError)
        assertEquals(rows[1], retrying[1])
    }

    @Test
    fun approvalOnlyFiresFromTheAllowButton() {
        val main = source("MainActivity.kt")
        val invite = section(main, "InviteSomeoneSection")
        assertTrue(invite.contains("allowButtonLabel(nearby.displayName)"))
        assertFalse(invite.contains(joined("Compare the ", "code on their screen")))
        assertFalse(invite.contains("tap their name"))
        assertEquals(1, Regex(joined("vm\\.approve", "Nearby")).findAll(main).count())
        val buttonAt = invite.indexOf("Button(")
        val approveAt = invite.indexOf(joined("vm.approve", "Nearby"))
        assertTrue(buttonAt >= 0 && approveAt > buttonAt)
        assertFalse(invite.contains("Card(onClick"))
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun approveNearby(address: String)"))
        assertEquals(1, Regex("fun approveNearby").findAll(vm).count())
    }

    @Test
    fun noRemovedCodeSymbolsRemainInAppOrWireSurface() {
        val bannedField = joined("compar", "ison", "Code")
        val bannedDerivation = joined("TW", "JOIN")
        val main = source("MainActivity.kt")
        val vm = source("AppViewModel.kt")
        assertFalse(main.contains(bannedField))
        assertFalse(vm.contains(bannedField))
        assertFalse(main.contains(bannedDerivation))
        assertFalse(vm.contains(bannedDerivation))
        // The wire helper is gone: no such method on Presence at runtime.
        val methodNames = win.tinyweb.wire.Presence::class.java.methods.map { it.name }
        assertFalse(methodNames.contains(joined("compar", "isonCode")))
        assertFalse(methodNames.contains(joined("compar", "isonCodeForCode")))
    }

    @Test
    fun joinerWaitingScreenHasOneStatusLineAndNoCode() {
        val pending = section(source("MainActivity.kt"), "PendingScreen")
        assertFalse(pending.contains(joined("Show this ", "code to the person")))
        assertFalse(pending.contains(joined("approve", "Nearby")))
        assertFalse(pending.contains("Allow "))
        // One live status line: the single waiting sentence below.
        assertTrue(pending.contains("Waiting to be let in"))
        assertTrue(pending.contains("keep this screen open"))
        assertEquals(1, Regex("Waiting to be let in").findAll(pending).count())
        assertFalse(pending.contains(joined("Waiting for a parent ", "nearby to approve you")))
        assertFalse(pending.contains(joined("This phone is letting ", "them know you are here")))
        // The waiting screen's existing actions stay.
        assertTrue(pending.contains("Check now"))
        assertTrue(pending.contains("Cancel"))
        assertTrue(pending.contains("Start over"))
    }

    @Test
    fun firstRunExposesNoBeginWithoutScanAction() {
        val main = source("MainActivity.kt")
        val firstRun = section(main, "FirstRunScreen")
        // The one first-run action is scanning, with its new label.
        assertTrue(firstRun.contains("IconText(Icons.Filled.QrCodeScanner, \"Scan a code\")"))
        assertFalse(firstRun.contains(joined("Scan the setup ", "code")))
        assertFalse(firstRun.contains(joined("Join a family ", "nearby")))
        // First-run never begins an enrollment directly; only the scanned
        // name step (submitScannedEntry) can, and only after a scan.
        assertFalse(firstRun.contains(joined("vm.begin", "Join")))
        assertTrue(firstRun.contains("Set up my family"))
        assertTrue(firstRun.contains("Join my family"))
        // ViewModel: no single-name overload, and the no-route branch of
        // submitScannedEntry begins nothing.
        val vm = source("AppViewModel.kt")
        assertFalse(vm.contains(joined("fun beginJoin(name: String) =")))
        assertFalse(vm.contains(joined("fun beginJoin(name: String)\n")))
        val submit = vmFunction(vm, "submitScannedEntry")
        assertTrue(submit.contains(joined("is EntryRoute.Join -> beginJoin(name, route.invite", "Code, null)")))
        assertTrue(submit.contains(joined("is EntryRoute.Invite -> beginJoin(name, null, route.invite", "Id)")))
        assertFalse(submit.contains(joined("null -> begin", "Join")))
        assertTrue(submit.contains("null -> Unit"))
        // The remaining enrollment entry point refuses a missing payload.
        val begin = vmFunction(vm, "beginJoin(name: String, inviteCode: String?, inviteId: String?)")
        assertTrue(begin.contains(joined("require(invite", "Code != null || inviteId != null)")))
    }
}
