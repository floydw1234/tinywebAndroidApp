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
            chat.contains("animateScrollToItem(shown.lastIndex)") && chat.contains("chatLinesWithOutbox(s.chatLines, s.outbox, s.chatContext)"),
        )
    }
}