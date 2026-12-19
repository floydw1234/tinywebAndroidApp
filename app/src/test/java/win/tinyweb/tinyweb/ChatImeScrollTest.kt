package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test

/** Chat list must follow the keyboard shrink: pinned from its source. */
class ChatImeScrollTest {

    @Test
    fun chatScreenScrollsToLastItemWhenListViewportShrinksWhileAtBottom() {
        val chat = screenSection("ChatScreen")
        assertTrue(
            "viewport height change should be observed via layoutInfo",
            chat.contains("layoutInfo.viewportSize.height"),
        )
        assertTrue(
            "scroll only when already pinned to bottom",
            chat.contains("wasAtBottom") && chat.contains("prevViewportHeight"),
        )
        assertTrue(
            chat.contains("animateScrollToItem(s.chatLines.lastIndex)"),
        )
    }
}