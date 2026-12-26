package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Main-thread audit (Dec 26, 2026): `host.request { }` and `scope.launch`
 * run on the main thread, where Android refuses network calls. The loads
 * they reach switch to IO themselves, whoever calls them.
 */
class MainThreadNetworkTest {
    @Test
    fun theOpenChatReloadsOffTheMainThread() {
        // Called on the main thread after a photo or video is sent (direct and group).
        val chats = src("ChatsController.kt")
        assertTrue(chats.contains("private suspend fun loadChatInternal() = withContext(Dispatchers.IO) { readOpenChat() }"))
        val read = chats.substringAfter("private fun readOpenChat()").substringBefore("\n    fun ")
        assertTrue("the chat's network reads live in readOpenChat", read.contains("c.recentMessages(") && read.contains("c.conversation("))
    }

    @Test
    fun locationsReloadOffTheMainThread() {
        // Called from scope.launch after location sharing is turned off.
        val loc = src("LocationController.kt")
        assertTrue(loc.contains("val rows = withContext(Dispatchers.IO) { host.client().locations(id) }"))
    }

    private fun src(name: String): String =
        listOf("src/main/java/win/tinyweb/tinyweb/$name", "app/src/main/java/win/tinyweb/tinyweb/$name")
            .map { java.io.File(it) }.firstOrNull { it.isFile }?.readText()
            ?: error("source not found: $name")
}
