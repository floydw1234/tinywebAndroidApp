package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeAnnouncement

/**
 * Closing an intercom message must save. The box sends no announcement id, so
 * the app's id is "member|createdAt|text": it holds "|" always, and the text
 * may hold line breaks. Before Dec 26 every close was refused by the saved
 * families line, and the refused value then blocked every later save.
 */
class DismissedAnnouncementSaveTest {

    private fun family(dismissed: String?) = Family(
        identity = Identity(
            ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }, ByteArray(32) { 4 },
            "User", "android", enrolled = true, nodeBaseUrl = "https://box.test/api",
        ),
        recoverySecretHex = null,
        dismissedAnnouncementId = dismissed,
    )

    /** An id built the way the app builds it for what the box sends. */
    private val realId = NodeAnnouncement(
        text = "Dinner at 6 | bring forks\nand the salad\r\nthanks",
        memberPubkey = "ab".repeat(32),
        createdAt = 1_766_000_000L,
    ).id

    @Test
    fun aRealAnnouncementIdSavesAndLoadsBack() {
        assertEquals(true, realId.contains("|"))
        assertNull(familyEncodeRefusal(listOf(family(realId))))
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(family(realId)))
        assertEquals(realId, decoded.dismissedAnnouncementId)
    }

    @Test
    fun anyTextRoundTrips() {
        for (id in listOf("ann-9", "|", "a|b|c", "\n", "line\nbreak", "\r", "b64:not really", "x=y,z;w", "ünïcødé 🎉", " ")) {
            val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(family(id)))
            assertEquals("id '$id'", id, decoded.dismissedAnnouncementId)
        }
        assertNull(FamilyLineCodec.decode(FamilyLineCodec.encode(family(null))).dismissedAnnouncementId)
    }

    @Test
    fun linesSavedBeforeTheFixStillLoad() {
        val fields = FamilyLineCodec.encode(family(null)).split("|").toMutableList()
        fields[25] = "ann-9"
        assertEquals("ann-9", FamilyLineCodec.decode(fields.joinToString("|")).dismissedAnnouncementId)
        fields[25] = ""
        assertNull(FamilyLineCodec.decode(fields.joinToString("|")).dismissedAnnouncementId)
    }

    @Test
    fun aDamagedSavedValueRejectsTheLine() {
        val fields = FamilyLineCodec.encode(family("ok")).split("|").toMutableList()
        fields[25] = "b64:!!!not base64"
        assertThrows(FamilyStoreOpenException::class.java) { FamilyLineCodec.decode(fields.joinToString("|")) }
    }
}
