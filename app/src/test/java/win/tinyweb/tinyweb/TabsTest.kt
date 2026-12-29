package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The tabs in place of the house (Will, Dec 28, 2026): which there are, which is lit, and what they are called. */
class TabsTest {

    @Test
    fun fiveTabsWithPlainNames() {
        assertEquals(listOf("Chats", "Photos", "Calendar", "TV & games", "More"), UiState().visibleTabs().map { it.title })
    }

    @Test
    fun aTabGoesWithItsAppAndMoreAlwaysStays() {
        assertEquals(listOf(AppTab.CHATS, AppTab.GAMES, AppTab.MORE), UiState(enabledApps = listOf("messages")).visibleTabs())
        assertEquals(listOf(AppTab.GAMES, AppTab.MORE), UiState(enabledApps = emptyList()).visibleTabs())
    }

    @Test
    fun standingOnATabThatWentShowsTheFirstOneLeft() {
        val s = UiState(screen = Screen.PHOTO_WALL, enabledApps = listOf("messages", "calendar"))
        assertEquals(Screen.CHATS, s.shownScreen())
        assertEquals(AppTab.CHATS, s.shownTab())
        assertEquals(Screen.CALENDAR, s.copy(screen = Screen.CALENDAR).shownScreen())
    }

    @Test
    fun aNeighborhoodHasItsOwnPageAndNoTabs() {
        val s = UiState(screen = Screen.CHATS, neighborhoodUrl = "https://box.test/d/elm")
        assertEquals(Screen.NEIGHBORHOOD_HOME, s.shownScreen())
        assertNull(s.shownTab())
        assertEquals(Screen.PHOTO_WALL, s.copy(screen = Screen.PHOTO_WALL).shownScreen())
        assertNull(s.copy(screen = Screen.PHOTO_WALL).shownTab())
    }

    @Test
    fun theTabAScreenWasOpenedFromStaysLit() {
        fun tab(screen: Screen, from: Screen? = null) = UiState(screen = screen, cameFrom = from).shownTab()
        assertEquals(AppTab.CHATS, tab(Screen.ADD_SOMEONE, Screen.CHATS))
        assertEquals(AppTab.MORE, tab(Screen.ADD_SOMEONE, Screen.MORE))
        assertEquals(AppTab.CHATS, tab(Screen.FAMILY_MAP, Screen.PROFILE))
        assertEquals(AppTab.MORE, tab(Screen.FAMILY_MAP))
        assertEquals(AppTab.MORE, tab(Screen.PERSON))
        assertEquals(AppTab.PHOTOS, tab(Screen.PHOTO_DETAIL))
    }

    @Test
    fun theTabsMakeRoomForAChatAGameTheTvAndJoining() {
        for (screen in listOf(Screen.CHAT, Screen.GAME_MATCH, Screen.TV_PLAYER, Screen.SCAN_ENTRY, Screen.PENDING, Screen.FIRST_RUN, Screen.ADD_FAMILY)) {
            assertNull("$screen", UiState(screen = screen).shownTab())
        }
    }

    @Test
    fun everyScreenIsDrawn() {
        val main = screenSources()
        for (screen in Screen.entries) assertTrue("$screen", Regex("""Screen\.$screen\b[^\n]* -> \w+Screen\(""").containsMatchIn(main))
    }

    /** What a person reads never calls a screen a room of a house. */
    @Test
    fun noWordsOnScreenNameARoom() {
        val rooms = Regex("""\b(house|living room|kitchen|bedrooms?|game room|utility room|front door|intercom|bulletin|photo wall|fridge|chore chart|on the shelf|couch chat|voice lobby)\b""", RegexOption.IGNORE_CASE)
        // A yahtzee category, and two trivia lines.
        val games = setOf("Full House", "What do you call a house made of ice blocks?", "gingerbread house")
        val dirs = listOf("src/main/java/win/tinyweb/tinyweb", "app/src/main/java/win/tinyweb/tinyweb").map(::File).filter { it.isDirectory } +
            listOf("../wire/src/main/kotlin/win/tinyweb/wire", "wire/src/main/kotlin/win/tinyweb/wire").map(::File).filter { it.isDirectory }
        assertEquals(2, dirs.size)
        // Names of steps, requests and log lines, which nobody reads on screen.
        val inside = Regex("""HouseStep\(|Log\.|httpFailure\(|postJson\(|reread\(|BleLog|^\s*(\*|//|/\*)""")
        val said = dirs.flatMap { it.listFiles { f -> f.extension == "kt" }!!.toList() }.flatMap { file ->
            file.readLines().filterNot { inside.containsMatchIn(it) }.flatMap { line ->
                Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(line.substringBefore(" // ")).map { it.groupValues[1] }
                    .map { it.replace(Regex("""\$\{[^}]*\}"""), "") }.filter { rooms.containsMatchIn(it) && it.contains(' ') || it.matches(Regex("Kitchen|Intercom|Bedrooms|House")) }
                    .filterNot { it in games }.map { "${file.name}: $it" }
            }
        }
        assertEquals(emptyList<String>(), said)
        assertFalse(screenSources().contains("Text(app)"))
    }
}
