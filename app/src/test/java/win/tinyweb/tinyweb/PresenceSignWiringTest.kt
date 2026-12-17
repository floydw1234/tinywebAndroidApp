package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The presence signer must read the pending enrollment at answer time,
 * never a snapshot captured when advertising started (wt-presence-sign).
 * These checks pin the wiring the wire-level PresenceTest exercises.
 */
class PresenceSignWiringTest {

    @Test
    fun enrollBeginHandsTheNewEnrollmentToThePresenceOwner() {
        val vm = appViewModelSource()
        assertTrue(vm.contains("pendingPresence.begin(id, result.code)"))
    }

    @Test
    fun joinerSignerAsksTheOwnerAtAnswerTime() {
        val vm = appViewModelSource()
        assertTrue(vm.contains("pendingPresence.sign(nonce, parentPubkey)"))
        // The old captured-snapshot signer is gone: no signing with the
        // identity or code frozen when advertising started.
        assertFalse(vm.contains("nodeClient.presenceSign(id"))
        assertFalse(vm.contains("presenceSign(id, Hex.encode(nonce), code"))
    }

    @Test
    fun advertiserReplacesTheSignerOnEveryStart() {
        val ble = bleSource()
        // The GATT callback outlives one start, so it must read the
        // current signer field, not the first start's captured lambda.
        assertTrue(ble.contains("this@PresenceAdvertiser.signer"))
        assertTrue(ble.contains("this.signer = signer"))
    }

    private fun appViewModelSource(): String = readSource(
        "src/main/java/win/tinyweb/tinyweb/AppViewModel.kt",
        "app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt",
    )

    private fun bleSource(): String = readSource(
        "src/main/java/win/tinyweb/tinyweb/Ble.kt",
        "app/src/main/java/win/tinyweb/tinyweb/Ble.kt",
    )

    private fun readSource(vararg candidates: String): String {
        val file = candidates.map { java.io.File(it) }.firstOrNull { it.isFile }
            ?: error("source not found from ${java.io.File("").absolutePath}")
        return file.readText()
    }
}
