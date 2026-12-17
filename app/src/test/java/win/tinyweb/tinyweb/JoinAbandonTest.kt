package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

class JoinAbandonTest {

    private fun identity(name: String, enrolled: Boolean, seed: Byte): Identity = Identity(
        ByteArray(32) { seed }, ByteArray(32) { seed },
        ByteArray(32) { (seed + 1).toByte() }, ByteArray(32) { (seed + 1).toByte() },
        name, "android", enrolled, "https://dev.tinyweb.win/api",
    )

    private fun pendingFamily(seed: Byte = 1) =
        Family(identity("Joiner", enrolled = false, seed), null, pairingCode = "CODE-$seed", pairingCertHex = "ab")

    @Test
    fun expiredAndUnknownStatusesAreDead() {
        assertTrue(isDeadJoinStatus("expired"))
        assertTrue(isDeadJoinStatus("unknown"))
    }

    @Test
    fun liveStatusesAreNotDead() {
        assertFalse(isDeadJoinStatus("pending"))
        assertFalse(isDeadJoinStatus("approved"))
        assertFalse(isDeadJoinStatus(null))
    }

}
