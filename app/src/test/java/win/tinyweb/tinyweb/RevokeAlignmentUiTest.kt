package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.FamilyPermissions
import win.tinyweb.wire.NodeDevice
import win.tinyweb.wire.NodeFamilyRole
import java.io.File

/** Revoke alignment (settled rule): founder only, founder never a target, no self-revoke. */
class RevokeAlignmentUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun wireSource(fileName: String): String {
        val candidates = listOf(
            File("../wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
            File("wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun wireExposesFounderRevokeRouteOnly() {
        val client = wireSource("NodeClient.kt")
        assertTrue(client.contains("fun revokeDevice("))
        assertTrue(client.contains("\"POST\", \"/devices/revoke\""))
        // Body-signed founder authorization, like enroll/approve: no TWREQUEST identity.
        assertTrue(client.contains("Digests.deviceRevocationDigest"))
        assertTrue(client.contains("identity.deviceSecret"))
        val digests = wireSource("Digests.kt")
        assertTrue(digests.contains("fun deviceRevocationDigest"))
        assertTrue(digests.contains("TWDEVREVOKE"))
    }

    @Test
    fun viewModelAndUiGateRevokeToFounderAndSurfaceRefusals() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun revokeDevice("))
        assertTrue(vm.contains("canRevokeDeviceFor"))
        assertTrue(vm.contains("Only the founder can revoke a device."))
        assertTrue(vm.contains("The founder's devices cannot be revoked."))
        // A server refusal is surfaced, never swallowed.
        assertTrue(vm.contains("familyPermissionsError = revokeRefusalMessage(e)"))
        assertTrue(vm.contains("\"Founder cannot be revoked\""))
        assertTrue(vm.contains("\"Not the household founder\""))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("Revoke device"))
        assertTrue(main.contains("vm.revokeDevice(target.memberHex, device)"))
        assertTrue(main.contains("vm.canRevokeDeviceFor(target, device)"))
    }

    @Test
    fun noSelfRevokeOrSuperUserRevokePathExists() {
        val founder = "aa".repeat(32)
        val kid = "cc".repeat(32)
        val active = NodeDevice("22".repeat(32), "android", "active")
        val kidRow = NodeFamilyRole(kid, "user")
        assertFalse(FamilyPermissions.canRevokeDevice("user", kid, kidRow, active))
        assertFalse(FamilyPermissions.canRevokeDevice("super_user", kid, kidRow, active))
        assertFalse(FamilyPermissions.canRevokeDevice("founder", founder, NodeFamilyRole(founder, "founder"), active))
        // The app sources must not offer a revoke-own-device entry point.
        val main = source("MainActivity.kt")
        assertFalse(main.contains("revokeMyDevice"))
        assertFalse(main.contains("Revoke this phone"))
    }
}
