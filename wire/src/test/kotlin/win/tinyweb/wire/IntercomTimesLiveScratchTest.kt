package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Dec 26 intercom times, against a FRESH scratch box only
 * (TW_LIVE_BASE_URL, optional TW_LIVE_TLS_SHA256). The poster picks 4
 * hours, 1 day or 1 week; a message naming no time shows for 1 day; a
 * message whose time is up leaves GET /announcements and /content/recent.
 */
class IntercomTimesLiveScratchTest {

    @Test
    fun intercomTimesAgainstScratchBox() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!, tlsCertSha256 = System.getenv("TW_LIVE_TLS_SHA256")?.ifBlank { null })
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch box must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val me = founder.copy(enrolled = true)
        val now = System.currentTimeMillis() / 1000

        fun post(text: String, at: Long, showFor: Long) =
            client.submitAnnouncement(me, Announcements.buildEnvelope(me, text, at, showFor))
        post("four hours, fresh", now - 60, Announcements.FOUR_HOURS)
        post("one day, fresh", now - 30, Announcements.ONE_DAY)
        post("a week, two days in", now - 2 * 86_400, Announcements.ONE_WEEK)
        post("four hours, five in", now - 5 * 3_600, Announcements.FOUR_HOURS)
        post("a day, 25 hours in", now - 25 * 3_600, Announcements.ONE_DAY)

        val rows = client.announcements(me).rows
        assertEquals(setOf("four hours, fresh", "one day, fresh", "a week, two days in"), rows.map { it.text }.toSet())
        val ends = rows.associate { it.text to (it.endsAt - it.createdAt) }
        assertEquals(mapOf("four hours, fresh" to 14_400L, "one day, fresh" to 86_400L, "a week, two days in" to 604_800L), ends)

        val recent = client.contentRecent(me, me.deviceHex(), ContentTypes.ANNOUNCEMENT, 20)
            .mapNotNull { Announcements.nodeAnnouncement(it.envelope) }
        assertEquals(rows.map { it.text }.toSet(), recent.map { it.text }.toSet())
        assertTrue(recent.all { it.showsAt(now) })

        // The banner: newest still showing, and the week one once the others are closed.
        val list = rows.sortedByDescending { it.createdAt }
        assertEquals("one day, fresh", HouseAnnouncements.bannerCandidate(list, emptySet(), now)?.text)
        val closed = list.filter { it.text != "a week, two days in" }.map { it.id }.toSet()
        assertEquals("a week, two days in", HouseAnnouncements.bannerCandidate(list, closed, now)?.text)

        // A time nobody may pick is refused by the box.
        val odd = Announcements.buildEnvelope(me, "x", now, Announcements.ONE_DAY).let { env ->
            val payload = "{\"text\":\"an hour\",\"show_for_seconds\":3600}".toByteArray()
            val header = env.header
            val sig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), me.deviceSecret)
            Envelope(header, ByteArray(24), me.devicePubkey, payload, emptyList(), sig)
        }
        try {
            client.submitAnnouncement(me, odd)
            fail("an hour must be refused")
        } catch (e: NodeHttpException) {
            assertTrue("refused with 4xx, got ${e.statusCode}", e.statusCode in 400..499)
        }
        println("INTERCOM TIMES OK listed=${rows.size} recent=${recent.size}")
    }
}
