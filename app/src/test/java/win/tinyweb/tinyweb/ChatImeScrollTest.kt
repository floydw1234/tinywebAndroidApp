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
            // The list is the box's lines plus texts still on their way (OneTapOneMessageTest).
            chat.contains("scrollToItem(shown.lastIndex)") && chat.contains("chatLinesWithOutbox(s.chatLines, s.outbox, s.chatContext)"),
        )
    }

    /** The messages come a moment after the chat opens. They must not count as having scrolled up. */
    @Test
    fun onlyScrollingLeavesTheBottom() {
        assertTrue(screenSection("ChatScreen").contains("if (atBottom) wasAtBottom = true else if (moving) wasAtBottom = false"))
    }
}