package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Chat list must follow the keyboard shrink: pinned from MainActivity.kt. */
class ChatImeScrollTest {

    private fun mainActivitySource(): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/MainActivity.kt"),
            File("app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("MainActivity.kt not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun section(source: String, name: String): String {
        val start = source.indexOf("private fun $name")
        assertTrue("missing composable $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    @Test
    fun chatScreenScrollsToLastItemWhenListViewportShrinksWhileAtBottom() {
        val chat = section(mainActivitySource(), "ChatScreen")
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