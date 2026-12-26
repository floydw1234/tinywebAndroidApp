package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeAnnouncement

/**
 * Closing an intercom message must save. The box sends no announcement id, so
 * the app's id is "member|createdAt|text": it holds "|" always, and the text
 * may hold line breaks. Before Dec 26 every close was refused by the saved
 * families line, and the refused value then blocked every later save. A
 * phone keeps every message it closed (an older 1-week one can come back
 * after a newer one ends), so the field holds a set.
 */
class DismissedAnnouncementSaveTest {

    private fun family(closed: Set<String>, hoods: List<NeighborhoodMembership> = emptyList()) = Family(
        identity = Identity(
            ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(32) { 4 },
            "User", "android", enrolled = true, nodeBaseUrl = "https://box.test/api",
        ),
        recoverySecretHex = null,
        dismissedAnnouncementIds = closed,
        neighborhoods = hoods,
    )

    /** Ids built the way the app builds them for what the box sends. */
    private val realId = NodeAnnouncement(
        text = "Dinner at 6 | bring forks\nand the salad\r\nthanks",
        memberPubkey = "ab".repeat(32),
        createdAt = 1_766_000_000L,
    ).id
    private val otherId = NodeAnnouncement(text = "a,b;c=d b64:x", memberPubkey = "cd".repeat(32), createdAt = 1_766_000_100L).id

    private fun roundTrip(f: Family) = FamilyLineCodec.decode(FamilyLineCodec.encode(f))

    @Test
    fun realAnnouncementIdsSaveAndLoadBack() {
        assertTrue(realId.contains("|"))
        assertNull(familyEncodeRefusal(listOf(family(setOf(realId, otherId)))))
        assertEquals(setOf(realId, otherId), roundTrip(family(setOf(realId, otherId))).dismissedAnnouncementIds)
        assertEquals(setOf(realId), roundTrip(family(setOf(realId))).dismissedAnnouncementIds)
    }

    @Test
    fun anyTextRoundTrips() {
        val all = setOf("ann-9", "|", "a|b|c", "\n", "line\nbreak", "\r", "b64:not really", "x=y,z;w", "ünïcødé 🎉", " ")
        assertEquals(all, roundTrip(family(all)).dismissedAnnouncementIds)
        for (id in all) assertEquals(setOf(id), roundTrip(family(setOf(id))).dismissedAnnouncementIds)
        assertTrue(roundTrip(family(emptySet())).dismissedAnnouncementIds.isEmpty())
    }

    @Test
    fun aNeighborhoodKeepsItsClosedMessagesToo() {
        val hood = NeighborhoodMembership("https://box.test/api/d/hood", "Elm", mutableMapOf(), setOf(realId, otherId))
        val back = roundTrip(family(emptySet(), listOf(hood, hood.copy(hoodBaseUrl = "https://box.test/api/d/elm", dismissedAnnouncementIds = emptySet()))))
        assertEquals(listOf(setOf(realId, otherId), emptySet()), back.neighborhoods.map { it.dismissedAnnouncementIds })
    }

    @Test
    fun linesSavedBeforeStillLoad() {
        val fields = FamilyLineCodec.encode(family(emptySet())).split("|").toMutableList()
        // Before Dec 26: one plain id.
        fields[25] = "ann-9"
        assertEquals(setOf("ann-9"), FamilyLineCodec.decode(fields.joinToString("|")).dismissedAnnouncementIds)
        // Dec 26's first fix (fcfa3c0): "b64:" and one id.
        fields[25] = "b64:" + java.util.Base64.getEncoder().encodeToString(realId.toByteArray(Charsets.UTF_8))
        assertEquals(setOf(realId), FamilyLineCodec.decode(fields.joinToString("|")).dismissedAnnouncementIds)
        fields[25] = ""
        assertTrue(FamilyLineCodec.decode(fields.joinToString("|")).dismissedAnnouncementIds.isEmpty())
    }

    @Test
    fun aDamagedSavedValueRejectsTheLine() {
        val fields = FamilyLineCodec.encode(family(setOf("ok"))).split("|").toMutableList()
        for (bad in listOf("b64:!!!not base64", "b64:", "b64:aGk=,,aGk=")) {
            fields[25] = bad
            assertThrows(bad, FamilyStoreOpenException::class.java) { FamilyLineCodec.decode(fields.joinToString("|")) }
        }
    }
}
