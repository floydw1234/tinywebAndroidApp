package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** CB-7: no silent dev.tinyweb.win fallback in production glue. */
class ShimNoDevUrlTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    @Test
    fun appGlueDoesNotInventDevDefaultUrl() {
        val files = listOf(
            "PushRegistrar.kt",
            "TinyWebMessagingService.kt",
            "LocationSharing.kt",
        )
        assertFalse("no model may fall back to dev.tinyweb.win", modelSources().contains("dev.tinyweb.win"))
        for (file in files) {
            val text = source(file)
            assertFalse("$file must not fall back to dev.tinyweb.win", text.contains("dev.tinyweb.win"))
        }
    }

    @Test
    fun pushAndVmUseNodeUrlGate() {
        assertTrue(source("PushRegistrar.kt").contains("NodeUrlGate.resolvedBaseUrl"))
        assertTrue(modelSources().contains("NodeUrlGate.resolvedBaseUrl"))
        assertTrue(modelSources().contains("NodeUrlMissingException"))
    }
}