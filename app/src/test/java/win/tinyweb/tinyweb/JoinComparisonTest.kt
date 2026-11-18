package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Presence
import java.io.File

class JoinComparisonTest {

    private val codeHex = "00112233445566778899aabbccddeeff"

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

    private fun row(address: String, name: String, code: String = codeHex) = NearbyJoinerUi(
        address = address, code = code, displayName = name,
        bandLabel = "Nearby", isWeak = false, rssi = -65,
        comparisonCode = Presence.comparisonCodeForCode(code),
    )

    @Test
    fun joinerAndParentDerivationsAgreeForSameEnrollment() {
        // Joiner side: the pairing code stored on the waiting phone.
        val joinerShown = Presence.comparisonCodeForCode(codeHex)
        // Parent side: the code carried by that enrollment's pending entry.
        val parentShown = Presence.comparisonCode(Hex.decode(codeHex))
        assertEquals("420702", joinerShown)
        assertEquals(joinerShown, parentShown)
        // The pending entry's hex may arrive in another case; still agrees.
        assertEquals(joinerShown, Presence.comparisonCodeForCode(codeHex.uppercase()))
        // A different enrollment shows a different code.
        assertFalse(joinerShown == Presence.comparisonCodeForCode("00000000000000000000000000000018"))
    }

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
        // Each row keeps its own code through the failure.
        assertEquals(Presence.comparisonCodeForCode(codeHex), failed[0].comparisonCode)
        assertEquals("039911", failed[1].comparisonCode)
        val retrying = failed.clearingApprovalError("AA:1")
        assertNull(retrying[0].approvalError)
        assertEquals(rows[1], retrying[1])
    }

    @Test
    fun approvalOnlyFiresFromTheAllowButton() {
        val main = source("MainActivity.kt")
        val invite = section(main, "InviteSomeoneSection")
        // The Allow button is the one approval action, labelled for the named person.
        assertTrue(invite.contains("allowButtonLabel(nearby.displayName)"))
        assertTrue(invite.contains("Compare the code on their screen"))
        assertFalse(invite.contains("tap their name"))
        // approveNearby is called exactly once in the UI: from that button.
        assertEquals(1, Regex("vm\\.approveNearby").findAll(main).count())
        val buttonAt = invite.indexOf("Button(")
        val approveAt = invite.indexOf("vm.approveNearby")
        assertTrue(buttonAt >= 0 && approveAt > buttonAt)
        // The row itself is not an approval gesture: no row-level click approves.
        assertFalse(invite.contains("Card(onClick"))
        assertFalse(invite.contains("TextButton(onClick = { vm.approveNearby"))
        // The view model runs the exchange only inside the button's entry point.
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun approveNearby(address: String)"))
        assertEquals(1, Regex("fun approveNearby").findAll(vm).count())
    }

    @Test
    fun joinerShowsCodeWithNoApprovalButtonOfItsOwn() {
        val pending = section(source("MainActivity.kt"), "PendingScreen")
        assertTrue(pending.contains("Show this code to the person letting you in"))
        assertTrue(pending.contains("comparisonCodeForCode"))
        assertFalse(pending.contains("approveNearby"))
        assertFalse(pending.contains("Allow "))
        // The waiting screen's existing actions stay.
        assertTrue(pending.contains("Check now"))
        assertTrue(pending.contains("Cancel"))
        assertTrue(pending.contains("Start over"))
    }
}
