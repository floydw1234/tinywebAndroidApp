package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import win.tinyweb.wire.Identity

class FamilyKindTest {

    private fun identity(seed: Byte) = Identity(
        ByteArray(32) { seed }, ByteArray(32) { seed },
        ByteArray(32) { (seed + 1).toByte() }, ByteArray(32) { (seed + 1).toByte() },
        "User", "android", enrolled = true, "https://dev.tinyweb.win/api",
    )

    private fun family(kind: FamilyKind = FamilyKind.HOME) =
        Family(identity(1), recoverySecretHex = null, kind = kind)

    @Test
    fun fromWireIsTolerant() {
        assertEquals(FamilyKind.HOME, FamilyKind.fromWire("home"))
        assertEquals(FamilyKind.HOSTED, FamilyKind.fromWire("hosted"))
        assertEquals(FamilyKind.CLAN, FamilyKind.fromWire("clan"))
        assertEquals(FamilyKind.HOME, FamilyKind.fromWire(null))
        assertEquals(FamilyKind.HOME, FamilyKind.fromWire(""))
        assertEquals(FamilyKind.HOME, FamilyKind.fromWire("  "))
        assertEquals(FamilyKind.HOME, FamilyKind.fromWire("something-else"))
    }

    @Test
    fun kindCaptionStringsMatchIos() {
        assertNull(family(FamilyKind.HOME).kindCaption)
        assertEquals("Hosted family", family(FamilyKind.HOSTED).kindCaption)
        assertEquals("Clan", family(FamilyKind.CLAN).kindCaption)
    }

    @Test
    fun kindDefaultsToHome() {
        assertEquals(FamilyKind.HOME, Family(identity(2), recoverySecretHex = null).kind)
    }

    @Test
    fun legacyLineWithoutKindLoadsAsHome() {
        val encoded = FamilyLineCodec.encode(family(FamilyKind.CLAN))
        val fields = encoded.split("|")
        assertEquals(28, fields.size)
        // Drop kind (26) and household name (27): a legacy row loads unchanged, as home.
        val legacy = fields.dropLast(2).joinToString("|")
        val decoded = FamilyLineCodec.decode(legacy)!!
        assertEquals(FamilyKind.HOME, decoded.kind)
        assertEquals(null, decoded.householdName)
        assertEquals("User", decoded.identity.displayName)
        assertEquals("https://dev.tinyweb.win/api", decoded.identity.nodeBaseUrl)
    }

    @Test
    fun kindRoundTripsForAllValuesAtIndex26() {
        for (kind in FamilyKind.entries) {
            val encoded = FamilyLineCodec.encode(family(kind))
            val fields = encoded.split("|")
            assertEquals(28, fields.size)
            assertEquals(kind.wire, fields[26])
            val decoded = FamilyLineCodec.decode(encoded)!!
            assertEquals(kind, decoded.kind)
            assertEquals(family(kind).id, decoded.id)
            assertEquals("User", decoded.identity.displayName)
        }
    }

    @Test
    fun blankKindFieldLoadsAsHome() {
        val fields = FamilyLineCodec.encode(family(FamilyKind.HOSTED)).split("|").toMutableList()
        fields[26] = ""
        val decoded = FamilyLineCodec.decode(fields.joinToString("|"))!!
        assertEquals(FamilyKind.HOME, decoded.kind)
    }
}
