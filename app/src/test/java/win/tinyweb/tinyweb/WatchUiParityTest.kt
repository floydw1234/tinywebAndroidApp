package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Watch UI parity (brief android-watch-ui-parity): the Android
 * living-room TV card, library picker, shelf rows and player chrome
 * mirror iOS WatchViews.swift wording and layout. Pure helpers are
 * asserted directly; Compose wiring follows the repo's existing
 * source-assertion style (see WatchPlayerTests).
 */
class WatchUiParityTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
    }

    private fun section(src: String, startMarker: String, endMarker: String): String {
        val start = src.indexOf(startMarker)
        assertTrue("missing $startMarker", start >= 0)
        val end = src.indexOf(endMarker, start)
        assertTrue("missing $endMarker", end > start)
        return src.substring(start, end)
    }

    // MARK: Pure display helpers (iOS wording)

    @Test
    fun tvStatusAndStandbyWording() {
        assertEquals("Standing by", tvStatusLabel(standingBy = true, status = "playing"))
        assertEquals("Playing", tvStatusLabel(standingBy = false, status = "playing"))
        assertEquals("Paused", tvStatusLabel(standingBy = false, status = "paused"))
        assertEquals("Standing by — Goldilocks finished", tvStandingByText("Goldilocks"))
        assertEquals("Standing by", tvStandingByText(null))
        assertEquals("Standing by", tvStandingByText(""))
    }

    @Test
    fun pickerSubtitleWording() {
        assertEquals("Movie", watchItemSubtitle("movie", "", 0, 0))
        assertEquals("Bluey · S2 E3", watchItemSubtitle("episode", "Bluey", 2, 3))
        assertEquals("Bluey · S2 · E3", watchEpisodeLine("Bluey", 2, 3))
    }

    @Test
    fun couchChatDisplayTextWording() {
        assertEquals("Alice asked for the remote", couchChatDisplayText("remote_request", "Can I have the remote?", "Alice"))
        assertEquals("hello couch", couchChatDisplayText("text", "hello couch", "Alice"))
    }

    // MARK: TV card (iOS TVCardView)

    @Test
    fun tvCardMirrorsIosCard() {
        val card = section(source("MainActivity.kt"), "private fun TvCard", "private fun LivingRoomScreen")
        assertTrue(card.contains("\"Living Room TV\""))
        assertTrue(card.contains("\"TV is off\""))
        assertTrue(card.contains("\"Put something on\""))
        assertTrue(card.contains("\"Tap to join the TV\""))
        assertTrue(card.contains("\"On the couch: "))
        assertTrue(card.contains("\"Remote: "))
        // One tappable now-playing row joins the player; the card no
        // longer duplicates the player's transport/chat controls.
        assertTrue(card.contains("vm.openTvPlayer()"))
        assertFalse(card.contains("Parent:"))
        assertFalse(card.contains("Nobody is on the couch yet."))
        assertFalse(card.contains("Couch chat"))
        assertFalse(card.contains("tvPlayPause"))
        assertFalse(card.contains("Forward30"))
    }

    @Test
    fun tvCardOffStateOpensPutOnTheTvPicker() {
        val card = section(source("MainActivity.kt"), "private fun TvCard", "private fun LivingRoomScreen")
        assertTrue(card.contains("\"Put on the TV\""))
        assertTrue(card.contains("\"Cancel\""))
        assertTrue(card.contains("vm.turnOnTv(pickerItem)"))
        assertTrue(card.contains("WatchPickerRow"))
    }

    @Test
    fun livingRoomPutsTvFirst() {
        val room = section(source("MainActivity.kt"), "private fun LivingRoomScreen", "private fun PhotoImageView")
        val tv = room.indexOf("TvCard(vm, s)")
        val photo = room.indexOf("Photo Wall")
        val groups = room.indexOf("\"Other groups\"")
        val shelf = room.indexOf("ShelfList(vm, s)")
        assertTrue(tv >= 0 && photo > tv && groups > photo && shelf > groups)
    }

    // MARK: Picker row + player chrome

    @Test
    fun pickerRowMirrorsIosRow() {
        val player = source("TvPlayerScreen.kt")
        val row = section(player, "fun WatchPickerRow", "private fun PlayerRoundButton")
        assertTrue(row.contains("\"Watched\""))
        assertTrue(row.contains("Icons.Filled.CheckCircle"))
        assertTrue(row.contains("Icons.Filled.PlayCircle"))
        assertTrue(row.contains("watchItemSubtitle"))
        assertTrue(row.contains("\" left\"") || row.contains("} left"))
        assertFalse(row.contains("✓ Watched"))
    }

    @Test
    fun playerChromeMirrorsIosWording() {
        val player = source("TvPlayerScreen.kt")
        assertTrue(player.contains("\"Change what's on\""))
        assertTrue(player.contains("\"Cancel\""))
        assertTrue(player.contains("\"Ask for the remote\""))
        // Offered only to whoever the box says may take it.
        assertTrue(player.substringBefore("\"Take the remote\"").substringAfterLast("if (").startsWith("Capability.TAKE_REMOTE in tv.can)"))
        assertTrue(player.contains("\"Nothing said yet.\""))
        assertTrue(player.contains("\"Say something…\""))
        assertTrue(player.contains("\"Gestures unlocked\""))
        assertTrue(player.contains("\"Lock gestures\""))
        assertTrue(player.contains("couchChatDisplayText"))
        assertFalse(player.contains("🙋"))
        assertFalse(player.contains("👑"))
        assertFalse(player.contains("No lines yet"))
    }

    @Test
    fun crashGuardsIntact() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("launchTvAction"))
        val player = source("TvPlayerScreen.kt")
        assertTrue(player.contains("seekThumbStartDp"))
    }
}
