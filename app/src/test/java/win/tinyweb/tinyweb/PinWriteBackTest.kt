package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File

/** Shim pin lifecycle (CS-1): verified TLS rotation writes back through the one pin record owner. */
class PinWriteBackTest {

    private fun source(path: String): String {
        val candidates = listOf(
            File(path),
            File("app/$path"),
            File("../$path"),
            File(path.removePrefix("app/")),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$path not found from ${File("").absolutePath}")
    }

    private fun vmSource(): String = modelSources()

    private fun sampleFamily(pin: String?) = Family(
        identity = Identity(
            byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
            "Bee", "Phone", enrolled = true, nodeBaseUrl = "https://home.tinyweb.win/api",
        ),
        recoverySecretHex = null,
        tlsCertSha256 = pin,
    )

    @Test
    fun clientRegistersVerifiedRotationWriteBackThroughPersist() {
        val vm = vmSource()
        val phone = source("app/src/main/java/win/tinyweb/tinyweb/PhoneModel.kt")
        assertTrue(vm.contains("c.onVerifiedPinRotation = { newPin -> phone.persistVerifiedPin(famId, newPin) }"))
        // A family saved without a pin learns one too, so none stays without.
        assertFalse(vm.contains("fam.tlsCertSha256 != null"))
        assertTrue(phone.contains("fun persistVerifiedPin(familyId: String, newPin: String)"))
        assertTrue(phone.contains("updateFamily(familyId) { it.copy(tlsCertSha256 = newPin) }"))
        // No re-persist when the record already carries the rotated pin,
        // and no second writer: the update goes through persist().
        assertTrue(phone.contains("if (family(familyId)?.tlsCertSha256 == newPin) return"))
        assertTrue(phone.contains("store.enqueueSave(savable, "))
    }

    @Test
    fun clientSeamComputesCandidateOnlyThroughWireRuleInAllPinnedPaths() {
        val client = source("wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt")
        assertTrue(client.contains("var onVerifiedPinRotation: ((String) -> Unit)? = null"))
        assertTrue(client.contains("NodeTlsPin.verifiedRotationPin("))
        // Every request goes through one pinned path, which surfaces the candidate.
        assertEquals(1, client.split("notifyVerifiedPinRotation()").size - 1 - 1)
    }

    @Test
    fun rotatedPinRoundTripsThroughTheOneFamilyRecord() {
        val rotated = "b".repeat(64)
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(sampleFamily(rotated)))
        assertEquals(rotated, decoded.tlsCertSha256)
        assertEquals(rotated, FamilyLineCodec.encode(decoded).split("|")[23])
    }
}
