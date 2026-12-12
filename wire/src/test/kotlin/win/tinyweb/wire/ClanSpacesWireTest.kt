package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 clan spaces wire contract, verified against ~/TinywebRust parsers:
 * photoposts.rs (184), events.rs (162), rsvp.rs (180 {event,status}),
 * intercom.rs (179 {text}), games.rs (174/175). Same record shapes as
 * home; the clan dataset is carried only by the NodeClient base
 * (`/d/<name>`), never inside a record.
 */
class ClanSpacesWireTest {

    private val clanBase = "https://box.test/d/clan"

    @Test
    fun contentTypesMatchBoxParsers() {
        assertEquals(184, ContentTypes.PHOTO_POST)
        assertEquals(162, ContentTypes.CALENDAR_EVENT)
        assertEquals(180, ContentTypes.EVENT_RSVP)
        assertEquals(179, ContentTypes.ANNOUNCEMENT)
        assertEquals(174, ContentTypes.GAME_RECORD)
        assertEquals(175, ContentTypes.GAME_CHAT)
    }

    @Test
    fun crossedRoutesAimAtClanDatasetBase() {
        // Every crossed feature reuses its home route on the clan base.
        assertEquals("$clanBase/groups", NodeClient.requestUrl(clanBase, "/groups"))
        assertEquals("$clanBase/messages/submit", NodeClient.requestUrl(clanBase, "/messages/submit"))
        assertEquals("$clanBase/photo-posts", NodeClient.requestUrl(clanBase, "/photo-posts"))
        assertEquals("$clanBase/events", NodeClient.requestUrl(clanBase, "/events"))
        assertEquals("$clanBase/events/rsvps", NodeClient.requestUrl(clanBase, "/events/rsvps"))
        assertEquals("$clanBase/announcements", NodeClient.requestUrl(clanBase, "/announcements"))
        assertEquals("$clanBase/games", NodeClient.requestUrl(clanBase, "/games"))
        assertEquals("$clanBase/game-chat", NodeClient.requestUrl(clanBase, "/game-chat"))
        assertEquals("$clanBase/household/config", NodeClient.requestUrl(clanBase, "/household/config"))
    }

    @Test
    fun announcementEnvelopeIsType179WithExactlyText() {
        val admin = Identity.generate("Clan Admin")
        val env = Announcements.buildEnvelope(admin, "BBQ Sunday", 1_700_000_000L)
        assertEquals(179, env.header.contentType)
        assertEquals("""{"text":"BBQ Sunday"}""", String(env.payloadCiphertext, Charsets.UTF_8))
        assertTrue(Announcements.verifyEnvelope(env))
        assertEquals("BBQ Sunday", Announcements.payloadInEnvelope(env).text)
    }

    @Test
    fun rsvpEnvelopeIsType180WithExactlyEventAndStatus() {
        val member = Identity.generate("Cousin")
        val eventHex = "ab".repeat(16)
        val env = EventRsvps.buildEnvelope(member, eventHex, "yes", 1_700_000_000L)
        assertEquals(180, env.header.contentType)
        assertEquals("""{"event":"$eventHex","status":"yes"}""", String(env.payloadCiphertext, Charsets.UTF_8))
        assertEquals("yes", EventRsvps.payloadInEnvelope(env).status)
    }

    @Test
    fun photoPostEnvelopeIsType184WithBoxFields() {
        val poster = Identity.generate("Cousin")
        val blobHex = "11".repeat(32)
        val payload = Photos.encodePhotoPostPayload(blobHex, "clan picnic", poster, 1_700_000_100L)
        val text = String(payload, Charsets.UTF_8)
        val fields = Regex("\"([a-z_0-9]+)\"\\s*:").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(
            setOf("post_id", "blob_id", "caption", "poster_member_pubkey", "poster_device_pubkey", "created_at", "signature"),
            fields,
        )
        val env = Photos.buildPhotoPostEnvelope(poster, blobHex, "clan picnic", 1_700_000_100L)
        assertEquals(184, env.header.contentType)
    }

    @Test
    fun eventEnvelopeIsType162AndVerifies() {
        val creator = Identity.generate("Cousin")
        val event = Records.newEvent(creator, "Clan BBQ", 1_700_100_000L, 1_700_103_600L, 1_700_000_000L)
        val env = Records.buildEventEnvelope(creator, event)
        assertEquals(162, env.header.contentType)
        val parsed = win.tinyweb.wire.CalendarEvent.parse(env.payloadCiphertext)
        assertTrue(Records.verifyEvent(parsed))
        assertEquals("Clan BBQ", parsed.title)
    }

    @Test
    fun householdConfigParsesDatasetKindNeighborhood() {
        val cfg = FamilyAdmin.parseHouseholdConfig(
            """{"enabled_apps":["messages"],"household_name":"The Clan","dataset_kind":"neighborhood"}""",
        )
        assertEquals("neighborhood", cfg.datasetKind)
        assertEquals("The Clan", cfg.householdName)
        val home = FamilyAdmin.parseHouseholdConfig("""{"enabled_apps":[],"household_name":"Home","dataset_kind":"home"}""")
        assertEquals("home", home.datasetKind)
    }
}
