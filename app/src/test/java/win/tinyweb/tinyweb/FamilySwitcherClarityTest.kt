package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Family switcher clarity (brief `BRIEF-switcher-android`); mirrors iOS tests. */
class FamilySwitcherClarityTest {

    private fun source(name: String): String {
        var dir = File(System.getProperty("user.dir"))
        while (true) {
            val f = File(dir, "app/src/main/java/win/tinyweb/tinyweb/$name")
            if (f.isFile) return f.readText()
            val parent = dir.parentFile ?: break
            dir = parent
        }
        error("could not find $name")
    }

    @Test
    fun bannerNamesTheActiveFamily() {
        assertEquals(
            "You're in The Smiths",
            FamilySwitcherClarity.currentFamilyBanner("The Smiths"),
        )
        assertEquals(
            "People, Messages and Events show this family.",
            FamilySwitcherClarity.bannerCaption,
        )
        assertEquals("Current family", FamilySwitcherClarity.currentFamilyLabel)
    }

    @Test
    fun bannerIsNilWithoutAnActiveFamily() {
        assertNull(FamilySwitcherClarity.currentFamilyBanner(null))
        assertNull(FamilySwitcherClarity.currentFamilyBanner(""))
        assertNull(FamilySwitcherClarity.currentFamilyBanner("   "))
    }

    @Test
    fun bannerTrimsSurroundingWhitespace() {
        assertEquals(
            "You're in The Smiths",
            FamilySwitcherClarity.currentFamilyBanner("  The Smiths \n"),
        )
    }

    @Test
    fun switchButtonNamesTheTargetFamily() {
        assertEquals(
            "Switch to The Joneses",
            FamilySwitcherClarity.switchButtonTitle("The Joneses"),
        )
        assertEquals(
            "Switch to The Joneses?",
            FamilySwitcherClarity.confirmationTitle("The Joneses"),
        )
    }

    @Test
    fun switchWordingNeverRendersANamelessAction() {
        assertEquals(
            "Switch to this family",
            FamilySwitcherClarity.switchButtonTitle(null),
        )
        assertEquals(
            "Switch to this family",
            FamilySwitcherClarity.switchButtonTitle("  "),
        )
        assertEquals(
            "Switch to this family?",
            FamilySwitcherClarity.confirmationTitle(null),
        )
        for (title in listOf(
            FamilySwitcherClarity.switchButtonTitle(null),
            FamilySwitcherClarity.confirmationTitle(""),
        )) {
            assertFalse(title, title.contains("  "))
            assertFalse(title, title.contains("(null)"))
        }
    }

    @Test
    fun confirmationNamesBothFamiliesAndTheConsequence() {
        val message = FamilySwitcherClarity.confirmationMessage(
            currentName = "The Smiths",
            targetName = "The Joneses",
        )
        assertEquals(
            "You'll leave The Smiths. People, Messages and Events will show "
                + "The Joneses instead. Nothing is deleted — you can switch back any time.",
            message,
        )
    }

    @Test
    fun confirmationWithoutACurrentFamilyStillStatesTheConsequence() {
        val message = FamilySwitcherClarity.confirmationMessage(
            currentName = null,
            targetName = "The Joneses",
        )
        assertTrue(message.contains("The Joneses"))
        assertTrue(message.contains("People, Messages and Events"))
        assertTrue(message.contains("Nothing is deleted"))
        assertTrue(message.contains("switch back"))
        assertFalse(message.contains("You'll leave"))
    }

    @Test
    fun confirmationFallsBackToThisFamilyForABlankTarget() {
        val message = FamilySwitcherClarity.confirmationMessage(
            currentName = "The Smiths",
            targetName = " ",
        )
        assertTrue(message.contains("this family"))
        assertFalse(message.contains("  "))
    }

    @Test
    fun activeFamilyIsNeverSwitchable() {
        assertFalse(FamilySwitcherClarity.isSwitchable(0, 0))
        assertTrue(FamilySwitcherClarity.isSwitchable(1, 0))
    }

    @Test
    fun switchControlsNeedSomewhereToGo() {
        assertFalse(FamilySwitcherClarity.showsSwitchControls(0))
        assertFalse(FamilySwitcherClarity.showsSwitchControls(1))
        assertTrue(FamilySwitcherClarity.showsSwitchControls(2))
        assertTrue(FamilySwitcherClarity.showsSwitchControls(3))
    }

    @Test
    fun yourFamiliesCardUsesExplicitSwitchNotRowTap() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("FamilySwitcherClarity"))
        assertTrue(main.contains("switchButtonTitle"))
        assertTrue(main.contains("confirmationMessage"))
        assertTrue(main.contains("currentFamilyBanner"))
        assertFalse(main.contains("Card(onClick = { vm.switchFamily"))
    }
}