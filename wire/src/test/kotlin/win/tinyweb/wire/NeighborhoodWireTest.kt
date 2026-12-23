package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Street P6 wire: roster reads and guest-visit routes vs api.rs parsers. */
class NeighborhoodWireTest {

    private val nf = "a".repeat(64)
    private val visitor = Identity.generate("Visitor")
    private val hostFounder = "c".repeat(64)
    private val clanBase = "https://box.test/d/hood"

    @Test
    fun crossedRosterRoutesOnClanBase() {
        assertEquals("$clanBase/neighborhood/clan", NodeClient.requestUrl(clanBase, "/neighborhood/clan"))
        assertEquals("$clanBase/neighborhood/members", NodeClient.requestUrl(clanBase, "/neighborhood/members"))
        assertEquals("$clanBase/neighborhood/visit/knock", NodeClient.requestUrl(clanBase, "/neighborhood/visit/knock"))
        assertEquals("$clanBase/neighborhood/visit/admit", NodeClient.requestUrl(clanBase, "/neighborhood/visit/admit"))
        assertEquals("$clanBase/neighborhood/visit/deny", NodeClient.requestUrl(clanBase, "/neighborhood/visit/deny"))
        assertEquals(
            "$clanBase/neighborhood/visits?host_household_founder_pubkey=$hostFounder",
            NodeClient.requestUrl(clanBase, "/neighborhood/visits", "host_household_founder_pubkey=$hostFounder"),
        )
    }

    @Test
    fun aFamilysNeighborhoodListIsReadWholeOrNotAtAll() {
        assertEquals(
            listOf(FamilyNeighborhood("hood-ab12", "Elm \"[Road]\""), FamilyNeighborhood("hood", "")),
            FamilyNeighborhood.parseList(
                """{"neighborhoods":[{"dataset":"hood-ab12","name":"Elm \"[Road]\"","status":"active"},{"dataset":"hood","name":"","status":"waiting"}]}""",
            ),
        )
        assertTrue(FamilyNeighborhood.parseList("""{"neighborhoods": []}""").isEmpty())
        for (bad in listOf("", "{}", """{"neighborhoods":null}""", """{"neighborhoods":[{"name":"Elm"}]}""", """{"neighborhoods":[{"dataset":"","name":"Elm"}]}""")) {
            try { FamilyNeighborhood.parseList(bad); throw AssertionError("accepted $bad") } catch (e: IllegalStateException) { }
        }
    }

    @Test
    fun clanConfigAndMemberRowMatchNeighborhoodMemberJson() {
        val memberJson = """
            {"household_founder_pubkey":"$nf","household_name":"Founders",
            "neighborhood_founder_pubkey":"$nf","status":"active","admitted_at":1,
            "admit_signature":"aa","accepted_at":2,"accept_signature":"bb",
            "removed_at":null,"removed_signature":null}
        """.trimIndent()
        val row = Neighborhood.parseMemberRow(memberJson)!!
        assertEquals(nf, row.householdFounderPubkey)
        assertEquals("Founders", row.householdName)
        for (unheard in listOf(memberJson.replace("Founders", ""), memberJson.replace("\"household_name\":\"Founders\",", ""))) {
            assertEquals("A family", Neighborhood.parseMemberRow(unheard)!!.householdName)
        }
        assertEquals("active", row.status)
        assertEquals(1L, row.admittedAt)
        assertEquals("aa", row.admitSignature)
        assertEquals(2L, row.acceptedAt)
        assertEquals("bb", row.acceptSignature)
        assertNull(row.removedAt)

        val configJson = """
            {"neighborhood_name":"Maple Street","neighborhood_founder_pubkey":"$nf",
            "neighborhood_id":"${"44".repeat(32)}","founded_at":1,"signature":"sig"}
        """.trimIndent()
        val cfg = Neighborhood.parseClanConfig(configJson)!!
        assertEquals("Maple Street", cfg.neighborhoodName)
        assertEquals(nf, cfg.neighborhoodFounderPubkey)
    }

    @Test
    fun clanAndMembersResponsesParse() {
        val clan = Neighborhood.parseClanResponse(
            """{"clan_config":{"neighborhood_name":"Maple","neighborhood_founder_pubkey":"$nf","neighborhood_id":"${"44".repeat(32)}","founded_at":1,"signature":"s"},"members":[],"count":0}""",
        )
        assertEquals("Maple", clan.clanConfig?.neighborhoodName)
        assertEquals("44".repeat(32), clan.clanConfig?.neighborhoodId)
        assertTrue(clan.members.isEmpty())

        val members = Neighborhood.parseMembersResponse(
            """{"members":[{"household_founder_pubkey":"$nf","household_name":"F","neighborhood_founder_pubkey":"$nf","status":"active","admitted_at":1,"admit_signature":"aa"}],"count":1}""",
        )
        assertEquals(1, members.members.size)
        assertEquals("F", members.members[0].householdName)
    }

    @Test
    fun guestVisitJsonAndKnockBody() {
        val visitJson = """
            {"visit_id":"${"11".repeat(32)}","visitor_member_pubkey":"${visitor.memberHex()}",
            "visitor_household_founder_pubkey":"${visitor.memberHex()}",
            "host_household_founder_pubkey":"$hostFounder","status":"pending","knocked_at":1700000000,
            "admitted_at":null,"expires_at":null,"closed_at":null,
            "knock_signature":"${"dd".repeat(128)}","admit_signature":null,"closed_by":null,"close_reason":null}
        """.trimIndent()
        val visit = Neighborhood.parseGuestVisit(visitJson)!!
        assertEquals("pending", visit.status)
        assertEquals(1700000000L, visit.knockedAt)
        assertNull(visit.admitSignature)

        val knockedAt = 1_700_000_000L
        val sig = Neighborhood.signKnock(visitor, visitor.memberHex(), visitor.memberHex(), hostFounder, knockedAt)
        val body = Neighborhood.knockBody(visitor.memberHex(), visitor.memberHex(), hostFounder, knockedAt, sig)
        assertTrue(body.contains("\"visitor_member_pubkey\":\"${visitor.memberHex()}\""))
        assertTrue(body.contains("\"knocked_at\":$knockedAt"))
        assertTrue(body.contains("\"knock_signature\":\"$sig\""))
    }

    @Test
    fun visitKnockDigestRoundTrip() {
        val knockedAt = 1_700_000_100L
        val digest = Digests.neighborhoodVisitKnockDigest(
            visitor.memberPubkey,
            visitor.memberPubkey,
            Hex.decode(hostFounder),
            knockedAt,
        )
        val sig = Crypto.ed25519Sign(digest, visitor.memberSecret)
        assertTrue(Crypto.ed25519Verify(sig, digest, visitor.memberPubkey))
    }

    @Test
    fun admitBodyNamesVisitIdAndSignature() {
        val visit = NeighborhoodGuestVisit(
            visitId = "ab".repeat(32),
            visitorMemberPubkey = visitor.memberHex(),
            visitorHouseholdFounderPubkey = visitor.memberHex(),
            hostHouseholdFounderPubkey = hostFounder,
            status = "pending",
            knockedAt = 1,
            knockSignature = "dd".repeat(128),
        )
        val admittedAt = 1_700_000_200L
        val sig = Neighborhood.signAdmit(visitor, visit, admittedAt, null)
        val body = Neighborhood.admitBody(visit.visitId, admittedAt, sig, null)
        assertTrue(body.contains("\"visit_id\":\"${visit.visitId}\""))
        assertTrue(body.contains("\"admit_signature\":\"$sig\""))
        assertNotNull(Neighborhood.parseGuestVisit(
            """{"visit_id":"${visit.visitId}","visitor_member_pubkey":"${visit.visitorMemberPubkey}",
            "visitor_household_founder_pubkey":"${visit.visitorHouseholdFounderPubkey}",
            "host_household_founder_pubkey":"$hostFounder","status":"active","knocked_at":1,
            "admitted_at":$admittedAt,"expires_at":999,"knock_signature":"aa","admit_signature":"$sig"}""",
        ))
    }
}