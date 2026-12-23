package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors are the iPhone's (`FoundingTests.swift`), computed from the box's `identity.rs` layouts. */
class NeighborhoodFoundingTest {
    private fun k(b: Int) = ByteArray(32) { b.toByte() }
    private val nf = k(0xAA)
    private val hf = k(0xBB)
    private val hood = k(0x44)
    private val hoodId = Hex.encode(hood)
    private val founder = Identity.generate("Founder")

    @Test
    fun digestsMatchTheIphoneAndTheBox() {
        fun check(expected: String, digest: ByteArray) = assertEquals(expected, Hex.encode(digest))
        // The box pins these too (`identity.rs`).
        val at = 1_800_000_000L
        val (nf, hf, node) = Triple(k(0x11), k(0x22), k(0x33))
        check("f86e7ae566c3dd3060d1397a5950925709ad29aef92ffeb802d2df421dbbc40d", NeighborhoodFounding.foundDigest(nf, hood, "Maple Clan", at))
        check("1f2b06545a51bc7c9604f57185c87a5121deb7ccbff9a2462506485ef8491dfb", NeighborhoodFounding.admitDigest(nf, hood, hf, at))
        check("a9c105ecd92243f5589945cc56be709059d8f942bd48c1e35ab7a18fd48aed9e", NeighborhoodFounding.acceptDigest(nf, hood, hf, node, at))
        check("68df8271c8a47753a43d5447e75fcff0340f69e7a4ad9bf8dd56d8364231cab4", NeighborhoodFounding.removeDigest(nf, hood, hf, at))
        check("e6bedaff6d5bb4897bc6f7069e0a14f9f5c2674d40469f5ab5fb0be2f99d1854", NeighborhoodFounding.withdrawDigest(nf, hood, hf, at))
    }

    @Test
    fun decliningAndInvitingDigestsMatchTheIphoneAndTheBox() {
        fun check(expected: String, digest: ByteArray) = assertEquals(expected, Hex.encode(digest))
        check("fd4bd80bc03bf1f1bc279181a41064f88535e8dca3a0f65a559652e2c7d188ee", NeighborhoodFounding.declineDigest(nf, hf, "0123456789abcdef0123456789abcdef", 1_700_086_405))
        check("2e8f0dc91f8ce6421c8b6b3391d5e701b9d07625db0fe5b6d98c2bf527a5e15f", RemoteInvite.founderDigest(ByteArray(16) { 0x11 }, "user", nf, "resident", "household-test", 1_700_086_406, k(0xCC)))
    }

    private fun keysOf(body: String): Set<String> = Regex("\"([a-z_]+)\":").findAll(body).map { it.groupValues[1] }.toSet()

    @Test
    fun inviteAsksOnlyForTheBoxAndItsLinkRebuildsIt() {
        val built = NeighborhoodFounding.buildInvite(
            founder, "Maple \"Clan\"", hoodId, "hood", "https://founding.test/api/", " https://target.test/api ",
            listOf(NeighborhoodMemberFamily(founder.memberHex(), "Founding Household")), 1_700_000_000,
        )
        val expected = setOf(
            "invite_id", "neighborhood_name", "neighborhood_dataset", "neighborhood_founder_pubkey", "neighborhood_id",
            "founding_box_url", "target_box_url", "member_families", "household_founder_pubkey", "household_name",
            "expires_at", "verifier_hash", "sealed_payload", "signature",
        )
        assertEquals(expected, keysOf(built.body))
        assertTrue(built.body.contains("\"target_box_url\":\"https://target.test/api\""))

        val link = RemoteInviteLinkCodec.parse(built.link)
        val opened = NeighborhoodFounding.openLink(link, built.words.map { it.uppercase() })!!
        assertEquals("Maple \"Clan\"", opened.invite.neighborhoodName)
        assertEquals(built.body, opened.invite.body())
        assertEquals(expected + "word_key", keysOf(opened.invite.body(opened.wordKeyHex)))
        assertNull(NeighborhoodFounding.openLink(link, listOf("not", "the", "words")))
        // A family's own remote invite is a link of the same shape, but not a neighborhood's.
        val family = RemoteInvite.prepareInvite(founder, "user", "resident", null, "house", "https://founding.test/api", 1_700_000_000)
        assertNull(NeighborhoodFounding.openLink(RemoteInviteLinkCodec.parse(family.link), family.words))
    }

    @Test
    fun everyFoundingPicksItsOwnId() {
        fun id(body: String) = Hex.decode(NodeClient.extractJsonString(body, "neighborhood_id")!!)
        val (one, two) = List(2) { NeighborhoodFounding.foundBody(founder, "Maple", "33".repeat(32), 5) }
        assertEquals(32, id(one).size)
        assertFalse(id(one).contentEquals(id(two)))
        val signed = NeighborhoodFounding.foundDigest(founder.memberPubkey, id(one), "Maple", 5)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(one, "signature")!!))
    }

    @Test
    fun acceptingNamesTheBoxAndNobodyWhoLivesThere() {
        val invite = FrontDoorInvite("11".repeat(16), "Maple", "aa".repeat(32), hoodId, invitedHouseholdName = "Ours")
        val accept = NeighborhoodFounding.acceptBody(founder, invite, "33".repeat(32), 5)
        assertEquals(setOf("invite_id", "accepted_at", "accept_signature"), keysOf(accept))
        val names = NeighborhoodFounding.acceptDigest(k(0xAA), hood, founder.memberPubkey, k(0x33), 5)
        assertArrayEquals(Crypto.ed25519Sign(names, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(accept, "accept_signature")!!))
    }

    @Test
    fun inboxReadsWhatTheBoxSends() {
        val inbox = NeighborhoodFounding.parseInbox(
            """{"incoming":[{"invite_id":"${"11".repeat(16)}","direction":"incoming","neighborhood_name":"Maple","neighborhood_dataset":"hood","neighborhood_founder_pubkey":"${"aa".repeat(32)}","neighborhood_id":"$hoodId","founding_box_url":"https://f.test","founding_tls_cert_sha256":null,"invited_household_founder_pubkey":null,"invited_household_name":"Ours","member_families":[{"household_founder_pubkey":"${"aa".repeat(32)}","household_name":"Theirs"}],"target_box_url":"https://t.test","transport":"direct","status":"pending","sealed_payload":"abc","signature":"dd","created_at":1,"expires_at":2,"resolved_at":null}],"outgoing":[]}""",
        )
        val invite = inbox.incoming.single()
        assertTrue(inbox.outgoing.isEmpty())
        assertNull(invite.invitedHouseholdFounderPubkey)
        assertEquals("Ours", invite.invitedHouseholdName)
        assertEquals(listOf("Theirs"), invite.memberFamilies.map { it.householdName })
        assertEquals(hoodId, invite.neighborhoodId)
        assertEquals("pending", invite.status)
        assertEquals("direct", invite.transport)
        assertNotNull(NeighborhoodFounding.openStored(invite, listOf("a", "b", "c")))
        assertNull(NeighborhoodFounding.openStored(invite.copy(sealedPayload = null), listOf("a", "b", "c")))
    }

    @Test
    fun onlyABoxThatAnsweredCanProveANeighborhoodGone() {
        val config = ClanConfig("Maple", "aa", "h", 1, "s")
        fun row(hex: String, status: String) = NeighborhoodMemberRow(hex, "N", "aa", status, 1, "s")
        assertTrue(NeighborhoodFounding.isGone(null, emptyList(), "bb"))
        assertTrue(NeighborhoodFounding.isGone(config, listOf(row("aa", "active"), row("bb", "removed")), "bb"))
        assertFalse(NeighborhoodFounding.isGone(config, listOf(row("BB", "pending")), "bb"))
        assertFalse("the list lags right after founding", NeighborhoodFounding.isGone(config, emptyList(), "bb"))
        assertFalse("unknown founder proves nothing", NeighborhoodFounding.isGone(null, emptyList(), null))
    }

    @Test
    fun neighborhoodCodesNameTheBoxAndTheNeighborhood() {
        val node = java.net.URLEncoder.encode("https://box.test:8443/api/d/hood", "UTF-8")
        assertEquals(
            EntryRoute.Setup("https://box.test:8443/api", "https://box.test:8443/api/d/hood"),
            EntryCode.parse("tinyweb://v1/clan-setup?node=$node"),
        )
        assertEquals(
            EntryRoute.Invite("https://box.test:8443/api", "ab".repeat(16), "https://box.test:8443/api/d/hood"),
            EntryCode.parse("tinyweb://v1/clan-invite?node=$node&inv=${"ab".repeat(16)}"),
        )
        assertEquals("https://box.test/api/d/hood", NeighborhoodUrls.hoodBase("https://box.test/api/", "hood"))
        assertEquals("https://box.test/api/d/hood", NeighborhoodUrls.hoodBase("https://box.test/api/d/elm", "hood"))
        assertEquals("hood", NeighborhoodUrls.datasetOf("https://box.test/api/d/hood"))
        assertNull(NeighborhoodUrls.datasetOf("https://box.test/api"))
    }
}
