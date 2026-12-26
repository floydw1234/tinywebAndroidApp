package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No group call button in a group chat (Will, Dec 26, 2026): the iPhone's
 * group chat has none, so nobody there could join. One-to-one calls and
 * the game room's voice lobby stay.
 */
class NoGroupCallButtonTest {
    @Test
    fun groupChatsHaveNoCallButtonButOneToOneCallsStay() {
        val chat = src("ChatScreen.kt")
        assertFalse(chat.contains("GroupCallSection("))
        assertFalse(src("CallScreens.kt").contains("fun GroupCallSection("))
        assertTrue(chat.contains("contentDescription = \"Voice call\""))
        assertTrue(chat.contains("contentDescription = \"Video call\""))
        assertTrue(chat.contains("s.chatPartner != null && vm.canCall"))
    }

    @Test
    fun aCallNoteInAGroupStillShowsAsAPlainLine() {
        val chat = src("ChatScreen.kt")
        assertTrue(chat.contains("s.chatGroup?.let { g -> s.groupCallSummaries[g.groupIdHex.lowercase()] }"))
        assertTrue(src("LivingRoomScreen.kt").contains("s.groupCallSummaries[g.groupIdHex.lowercase()]"))
    }

    @Test
    fun theGameRoomVoiceLobbyIsUntouched() {
        assertTrue(src("LobbyController.kt").contains("fun joinLobby()"))
    }

    private fun src(name: String): String =
        listOf("src/main/java/win/tinyweb/tinyweb/$name", "app/src/main/java/win/tinyweb/tinyweb/$name")
            .map { java.io.File(it) }.firstOrNull { it.isFile }?.readText()
            ?: error("source not found: $name")
}
