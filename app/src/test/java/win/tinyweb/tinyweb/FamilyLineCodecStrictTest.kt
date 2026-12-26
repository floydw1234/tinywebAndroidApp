package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

/**
 * Codec hardening: a present-but-malformed field rejects the whole line (decode
 * throws [FamilyStoreOpenException], never a dropped entry or a defaulted value);
 * encode refuses values that cannot round-trip. Absent trailing fields (legacy
 * lines) still load with defaults.
 */
class FamilyLineCodecStrictTest {

    private fun identity() = Identity(
        ByteArray(32) { 1 }, ByteArray(32) { 2 },
        ByteArray(32) { 3 }, ByteArray(32) { 4 },
        "User", "android", enrolled = true, nodeBaseUrl = "https://box.test/api",
    )

    private fun fullFamily() = Family(
        identity = identity(),
        recoverySecretHex = "cafe",
        lastEntered = mutableMapOf("room-a" to 1_700_000_000L, "__init__" to 42L),
        ownTexts = mutableMapOf("item-1" to "hi", "item-2" to "a longer own text"),
        pairingCode = "pair-1",
        pairingCertHex = "abcd",
        locationMode = LocationModes.WHILE_USING,
        locationPrecise = false,
        locationStamp = 99L,
        locLastLat = 51.5,
        locLastLon = -0.12,
        locLastPublishedAt = 1_700_000_100L,
        watchStamp = 7L,
        parentInviteId = "invite-1",
        parentInviteCreatedAt = 1_700_000_200L,
        missedCalls = mutableMapOf("peerff" to MissedCallNote("peerFF", 42L, isVideo = true)),
        tlsCertSha256 = "a".repeat(64),
        hasJoinedLobbyOnce = true,
        dismissedAnnouncementIds = setOf("ann-9"),
        kind = FamilyKind.HOSTED,
        householdName = "The House",
    )

    private fun fields(): MutableList<String> =
        FamilyLineCodec.encode(fullFamily()).split("|").toMutableList()

    private fun line(mutate: (MutableList<String>) -> Unit): String {
        val f = fields()
        mutate(f)
        return f.joinToString("|")
    }

    @Test
    fun validRecordRoundTripsEveryField() {
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(fullFamily()))
        assertEquals("User", decoded.identity.displayName)
        assertEquals("android", decoded.identity.deviceLabel)
        assertEquals(true, decoded.identity.enrolled)
        assertEquals("https://box.test/api", decoded.identity.nodeBaseUrl)
        assertEquals("cafe", decoded.recoverySecretHex)
        assertEquals(mapOf("room-a" to 1_700_000_000L, "__init__" to 42L), decoded.lastEntered)
        assertEquals(mapOf("item-1" to "hi", "item-2" to "a longer own text"), decoded.ownTexts)
        assertEquals("pair-1", decoded.pairingCode)
        assertEquals("abcd", decoded.pairingCertHex)
        assertEquals(LocationModes.WHILE_USING, decoded.locationMode)
        assertEquals(false, decoded.locationPrecise)
        assertEquals(99L, decoded.locationStamp)
        assertEquals(51.5, decoded.locLastLat)
        assertEquals(-0.12, decoded.locLastLon)
        assertEquals(1_700_000_100L, decoded.locLastPublishedAt)
        assertEquals(7L, decoded.watchStamp)
        assertEquals("invite-1", decoded.parentInviteId)
        assertEquals(1_700_000_200L, decoded.parentInviteCreatedAt)
        assertEquals(MissedCallNote("peerFF", 42L, true), decoded.missedCalls["peerff"])
        assertEquals("a".repeat(64), decoded.tlsCertSha256)
        assertEquals(true, decoded.hasJoinedLobbyOnce)
        assertEquals(setOf("ann-9"), decoded.dismissedAnnouncementIds)
        assertEquals(FamilyKind.HOSTED, decoded.kind)
        assertEquals("The House", decoded.householdName)
        assertEquals(28, fields().size)
    }

    @Test
    fun malformedPresentFieldsRejectTheLine() {
        val cases: List<Pair<String, (MutableList<String>) -> Unit>> = listOf(
            "short line" to { f: MutableList<String> -> f.subList(9, f.size).clear() },
            "extra 29th field" to { f: MutableList<String> -> f.add("extra") },
            "bad hex member pubkey" to { f: MutableList<String> -> f[0] = "zz" },
            "odd hex member pubkey" to { f: MutableList<String> -> f[0] = "abc" },
            "empty member secret" to { f: MutableList<String> -> f[1] = "" },
            "enrolled not 0/1" to { f: MutableList<String> -> f[6] = "true" },
            "enrolled blank" to { f: MutableList<String> -> f[6] = "" },
            "lastEntered entry without value" to { f: MutableList<String> -> f[9] = "room-a" },
            "lastEntered non-numeric value" to { f: MutableList<String> -> f[9] = "room-a=soon" },
            "lastEntered blank value" to { f: MutableList<String> -> f[9] = "room-a=" },
            "lastEntered negative value" to { f: MutableList<String> -> f[9] = "room-a=-1" },
            "lastEntered duplicate key" to { f: MutableList<String> -> f[9] = "room-a=1,room-a=2" },
            "ownTexts bad base64" to { f: MutableList<String> -> f[10] = "item-1=!!!" },
            "ownTexts entry without value" to { f: MutableList<String> -> f[10] = "item-1" },
            "ownTexts duplicate key" to { f: MutableList<String> -> f[10] = "item-1=aGk=,item-1=aGk=" },
            "unknown location mode" to { f: MutableList<String> -> f[13] = "sometimes" },
            "blank location mode" to { f: MutableList<String> -> f[13] = "" },
            "locationPrecise not 0/1" to { f: MutableList<String> -> f[14] = "2" },
            "locationStamp non-numeric" to { f: MutableList<String> -> f[15] = "abc" },
            "locationStamp negative" to { f: MutableList<String> -> f[15] = "-1" },
            "locationStamp blank" to { f: MutableList<String> -> f[15] = "" },
            "locLastLat NaN" to { f: MutableList<String> -> f[16] = "NaN" },
            "locLastLat non-numeric" to { f: MutableList<String> -> f[16] = "north" },
            "locLastLon infinite" to { f: MutableList<String> -> f[17] = "Infinity" },
            "watchStamp fractional" to { f: MutableList<String> -> f[19] = "1.5" },
            "parentInviteCreatedAt negative" to { f: MutableList<String> -> f[21] = "-5" },
            "missedCalls entry without equals" to { f: MutableList<String> -> f[22] = "peerff" },
            "missedCalls non-numeric at" to { f: MutableList<String> -> f[22] = "peerff=peerFF:soon:1" },
            "missedCalls video not 0/1" to { f: MutableList<String> -> f[22] = "peerff=peerFF:42:2" },
            "missedCalls video with extra segment" to { f: MutableList<String> -> f[22] = "peerff=peerFF:42:1:extra" },
            "missedCalls key mismatch" to { f: MutableList<String> -> f[22] = "other=peerFF:42:1" },
            "hasJoinedLobbyOnce not 0/1" to { f: MutableList<String> -> f[24] = "yes" },
            "unknown kind" to { f: MutableList<String> -> f[26] = "bogus" },
            "uppercase kind" to { f: MutableList<String> -> f[26] = "HOSTED" },
        )
        for ((name, mutate) in cases) {
            assertThrows("case '$name' must reject", FamilyStoreOpenException::class.java) { FamilyLineCodec.decode(line(mutate)) }
        }
    }

    @Test
    fun absentTrailingFieldsStillLoadWithLegacyDefaults() {
        val full = fields()
        // Through index 9 (the pre-hardening minimum): everything after defaults.
        val minimal = FamilyLineCodec.decode(full.subList(0, 10).joinToString("|"))
        assertEquals(LocationModes.OFF, minimal.locationMode)
        assertEquals(true, minimal.locationPrecise)
        assertEquals(0L, minimal.locationStamp)
        assertNull(minimal.locLastLat)
        assertEquals(FamilyKind.HOME, minimal.kind)
        assertNull(minimal.householdName)
        assertTrue(minimal.missedCalls.isEmpty())
        // Without only the household name (index 27).
        val noHousehold = FamilyLineCodec.decode(full.dropLast(1).joinToString("|"))
        assertNull(noHousehold.householdName)
        assertEquals(FamilyKind.HOSTED, noHousehold.kind)
        // Legacy blank kind slot still loads as home.
        val blankKind = FamilyLineCodec.decode(line { f -> f[26] = "" })
        assertEquals(FamilyKind.HOME, blankKind.kind)
    }

    @Test
    fun encodeRejectsValuesThatCannotRoundTrip() {
        fun bad(family: Family) {
            assertThrows(FamilyCodecException::class.java) { FamilyLineCodec.encode(family) }
        }
        val base = fullFamily()
        bad(base.copy(identity = base.identity.copy(displayName = "Bad|Name")))
        bad(base.copy(identity = base.identity.copy(deviceLabel = "line\nbreak")))
        bad(base.copy(householdName = "bad|house"))
        // A box address may hold "|" since Dec 26 (see SaveRefusalTest); it is stored as base64.
        bad(base.copy(locationMode = "sometimes"))
        bad(base.copy(locationStamp = -1L))
        bad(base.copy(watchStamp = -1L))
        bad(base.copy(locLastLat = Double.NaN))
        bad(base.copy(locLastLon = Double.POSITIVE_INFINITY))
        bad(base.copy(ownTexts = mutableMapOf("a,b" to "x")))
        bad(base.copy(ownTexts = mutableMapOf("a=b" to "x")))
        bad(base.copy(lastEntered = mutableMapOf("a=b" to 1L)))
        bad(base.copy(lastEntered = mutableMapOf("ok" to -1L)))
        bad(base.copy(identity = base.identity.copy(memberSecret = ByteArray(0))))
        bad(base.copy(missedCalls = mutableMapOf("x" to MissedCallNote("x", -1L, false))))
        bad(base.copy(missedCalls = mutableMapOf("x" to MissedCallNote("a:b", 1L, false))))
    }

    @Test
    fun missedCallCodecRejectsMalformedEntriesDirectly() {
        assertThrows(IllegalArgumentException::class.java) {
            MissedCallNotesCodec.decode("no-equals")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissedCallNotesCodec.decode("peerff=peerFF:soon:1")
        }
        assertEquals(1, MissedCallNotesCodec.decode("peerff=peerFF:42:1").size)
    }
}
