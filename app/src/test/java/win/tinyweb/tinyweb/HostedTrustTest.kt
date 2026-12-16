package win.tinyweb.tinyweb

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File

/** Hosted trust brief: forget-family store semantics and per-family TLS pins. */
class HostedTrustTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    private fun sampleFamily(pin: String?) = Family(
        identity = Identity(
            byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
            "Bee", "Phone", enrolled = true, nodeBaseUrl = "https://home.tinyweb.win/api",
        ),
        recoverySecretHex = null,
        tlsCertSha256 = pin,
    )

    @Test
    fun forgetFamilyRemovesPinFromStoredLine() {
        val pin = "a".repeat(64)
        val encoded = FamilyLineCodec.encode(sampleFamily(pin))
        assertTrue(encoded.split("|")[23].isNotEmpty())
        val cleared = FamilyLineCodec.encode(sampleFamily(null))
        assertTrue(cleared.split("|")[23].isEmpty())
        assertNull(FamilyLineCodec.decode(cleared)?.tlsCertSha256)
    }

    @Test
    fun wiringUsesPerFamilyPinAndForgetAction() {
        val vm = source("AppViewModel.kt")
        val main = source("MainActivity.kt")
        assertTrue(vm.contains("NodeClient(url, BuildConfig.TW_DEV_KEY, fam?.tlsCertSha256)"))
        assertTrue(vm.contains("NodeUrlGate.resolvedBaseUrl"))
        assertTrue(vm.contains("fun forgetFamily(index: Int)"))
        assertTrue(main.contains("Forget this family"))
        assertTrue(main.contains("vm.forgetFamily"))
    }
}