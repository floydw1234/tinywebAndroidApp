package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * CL-2: the dev API key comes only from the gitignored local.properties
 * (tw.dev.key) and only into debug builds. The Gradle build script is
 * the sole owner of build configuration; release/CI keep the existing
 * no-key behavior (empty BuildConfig.TW_DEV_KEY).
 */
class DevKeyBuildConfigTest {

    private fun buildScript(): String {
        val candidates = listOf(
            File("build.gradle.kts"),
            File("app/build.gradle.kts"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("app/build.gradle.kts not found from ${File("").absolutePath}")
    }

    private fun localProperties(): File? {
        val candidates = listOf(
            File("local.properties"),
            File("../local.properties"),
            File("app/local.properties"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    @Test
    fun buildScriptHasNoMachineSpecificPath() {
        val text = buildScript()
        assertFalse("build script must not anchor on user.home", text.contains("user.home"))
        assertFalse("build script must not borrow the webui .env.local", text.contains(".env.local"))
        assertFalse("build script must not name another checkout", text.contains("TinyWebC"))
    }

    @Test
    fun buildScriptReadsLocalPropertiesWithEmptyDefault() {
        val text = buildScript()
        assertTrue(text.contains("local.properties"))
        assertTrue(text.contains("java.util.Properties"))
        assertTrue(text.contains("tw.dev.key"))
        // defaultConfig pins the no-key value inherited by release/CI.
        assertTrue(
            text.contains("buildConfigField(\"String\", \"TW_DEV_KEY\", \"\\\"\\\"\")"),
        )
        // Only the debug build type specializes it from local.properties.
        assertTrue(text.contains("getByName(\"debug\")"))
        assertTrue(
            text.contains(
                "buildConfigField(\"String\", \"TW_DEV_KEY\", twDevKey.asJavaStringLiteral())",
            ),
        )
    }

    /** The key that signs releases is named by local.properties and never written here. */
    @Test
    fun releaseSigningKeepsItsSecretsOutOfTheScript() {
        val text = buildScript()
        for (name in listOf("storePassword", "keyPassword")) {
            assertTrue(name, Regex(name + """ = releaseSigning\.getProperty\("tw\.release\.[a-z.]+"\)""").containsMatchIn(text))
        }
        assertTrue(text.contains("isDebuggable = false"))
        assertTrue(text.contains("versionCode = commitCount"))
        val ignored = listOf(File(".gitignore"), File("../.gitignore")).first { it.isFile }.readLines()
        for (file in listOf("local.properties", "*.jks", "*.keystore", "*.p12")) assertTrue(file, file in ignored)
    }

    @Test
    fun generatedKeyMatchesLocalPropertiesInDebugAndIsEmptyElsewhere() {
        val expected = localProperties()?.let { file ->
            val properties = Properties()
            file.inputStream().use { properties.load(it) }
            (properties.getProperty("tw.dev.key") ?: "").trim()
        } ?: ""
        if (BuildConfig.BUILD_TYPE == "debug") {
            assertEquals(expected, BuildConfig.TW_DEV_KEY)
        } else {
            assertEquals("", BuildConfig.TW_DEV_KEY)
        }
    }
}
