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
        val family = k(0x55)
        check("e00d8936e5788a97d7d549fcf27cb52c4ac50bec4abadc8fcad05f79e308c6fc", NeighborhoodFounding.familyIdDigest(hf, family, at))
        check("ee7803254ae72280126dc33d67f311623f263b61376c639e7db2df997a562af5", NeighborhoodFounding.foundDigest(nf, hood, at))
        check("952add2b44d739762d753c2151fe0022f4d1e87ce9ee2a760fdd3ca1a236c4a2", NeighborhoodFounding.admitDigest(nf, hood, hf, family, at))
        check("ba60a4cf508d5f24b0e5a9cd1a40bc9f2aa564137d7115b6a5926b101d10ea3a", NeighborhoodFounding.acceptDigest(nf, hood, hf, family, node, at))
        check("68df8271c8a47753a43d5447e75fcff0340f69e7a4ad9bf8dd56d8364231cab4", NeighborhoodFounding.removeDigest(nf, hood, hf, at))
        check("e6bedaff6d5bb4897bc6f7069e0a14f9f5c2674d40469f5ab5fb0be2f99d1854", NeighborhoodFounding.withdrawDigest(nf, hood, hf, at))
        check("c9f23d4cb47a72fb105dcede2f9b693ff45fb343babbec84441bf51ea3110881", NeighborhoodFounding.inviteDigest(nf, hood, ByteArray(16) { 0x66 }, at))
    }

    @Test
    fun decliningAndInvitingDigestsMatchTheIphoneAndTheBox() {
        fun check(expected: String, digest: ByteArray) = assertEquals(expected, Hex.encode(digest))
        check("fd4bd80bc03bf1f1bc279181a41064f88535e8dca3a0f65a559652e2c7d188ee", NeighborhoodFounding.declineDigest(nf, hf, "0123456789abcdef0123456789abcdef", 1_700_086_405))
        check("2e8f0dc91f8ce6421c8b6b3391d5e701b9d07625db0fe5b6d98c2bf527a5e15f", RemoteInvite.founderDigest(ByteArray(16) { 0x11 }, "user", nf, "resident", "household-test", 1_700_086_406, k(0xCC)))
    }

    private fun keysOf(body: String): Set<String> = Regex("\"([a-z_]+)\":").findAll(body).map { it.groupValues[1] }.toSet()

    @Test
    fun anInviteAsksOnlyForTheBoxAndIsSignedByTheFounder() {
        val inviteId = ByteArray(16) { 0x66 }
        val body = NeighborhoodFounding.buildInvite(
            founder, "Maple \"Clan\"", hoodId, "hood", "https://founding.test/api/", " https://target.test/d/parents ",
            listOf(NeighborhoodMemberFamily(founder.memberHex(), "Founding Household")), 1_700_000_000, inviteId,
        )
        val expected = setOf(
            "invite_id", "neighborhood_name", "neighborhood_dataset", "neighborhood_founder_pubkey", "neighborhood_id",
            "founding_box_url", "target_box_url", "member_families", "household_founder_pubkey", "household_name",
            "expires_at", "signature",
        )
        assertEquals(expected, keysOf(body))
        assertTrue(body.contains("\"target_box_url\":\"https://target.test/d/parents\""))
        assertTrue(body.contains("\"neighborhood_name\":\"Maple \\\"Clan\\\"\""))
        val expiresAt = NodeClient.extractJsonLong(body, "expires_at")!!
        assertEquals(1_700_000_000 + NeighborhoodFounding.INVITE_EXPIRY_SECONDS, expiresAt)
        val signed = NeighborhoodFounding.inviteDigest(founder.memberPubkey, hood, inviteId, expiresAt)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(body, "signature")!!))
    }

    @Test
    fun everyFoundingPicksItsOwnId() {
        fun id(body: String) = Hex.decode(NodeClient.extractJsonString(body, "neighborhood_id")!!)
        val (one, two) = List(2) { NeighborhoodFounding.foundBody(founder, "Maple", "55".repeat(32), "33".repeat(32), 5) }
        assertEquals(32, id(one).size)
        assertFalse(id(one).contentEquals(id(two)))
        fun signed(field: String) = Hex.decode(NodeClient.extractJsonString(one, field)!!)
        val found = NeighborhoodFounding.foundDigest(founder.memberPubkey, id(one), 5)
        assertArrayEquals(Crypto.ed25519Sign(found, founder.memberSecret), signed("signature"))
        val admit = NeighborhoodFounding.admitDigest(founder.memberPubkey, id(one), founder.memberPubkey, k(0x55), 5)
        assertArrayEquals(Crypto.ed25519Sign(admit, founder.memberSecret), signed("admit_signature"))
        val accept = NeighborhoodFounding.acceptDigest(founder.memberPubkey, id(one), founder.memberPubkey, k(0x55), k(0x33), 5)
        assertArrayEquals(Crypto.ed25519Sign(accept, founder.memberSecret), signed("accept_signature"))
    }

    @Test
    fun aFamilysIdIsRandomAndSignedByItsFounder() {
        val (one, two) = List(2) { NeighborhoodFounding.familyIdBody(founder, 7) }
        assertEquals(setOf("family_id", "created_at", "signature"), keysOf(one))
        val id = Hex.decode(NodeClient.extractJsonString(one, "family_id")!!)
        assertEquals(NeighborhoodFounding.FAMILY_ID_BYTE_COUNT, id.size)
        assertFalse(id.contentEquals(Hex.decode(NodeClient.extractJsonString(two, "family_id")!!)))
        val signed = NeighborhoodFounding.familyIdDigest(founder.memberPubkey, id, 7)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(one, "signature")!!))
    }

    @Test
    fun aFamilyIsFoundedWithItsIdSignedByItsFounder() {
        val id = k(0x66)
        val fields = NeighborhoodFounding.foundingFamilyIdFields(founder, 11, id).toMap()
        assertEquals(setOf("family_id", "family_id_created_at", "family_id_signature"), fields.keys)
        assertEquals(Hex.encode(id), fields["family_id"])
        assertEquals(11L, fields["family_id_created_at"])
        val signed = NeighborhoodFounding.familyIdDigest(founder.memberPubkey, id, 11)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(fields["family_id_signature"] as String))
    }

    @Test
    fun admittingNamesTheFamilyById() {
        val body = NeighborhoodFounding.admitBody(founder, hoodId, "bb".repeat(32), "55".repeat(32), 9)
        assertEquals("55".repeat(32), NodeClient.extractJsonString(body, "family_id"))
        val signed = NeighborhoodFounding.admitDigest(founder.memberPubkey, hood, hf, k(0x55), 9)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(body, "admit_signature")!!))
    }

    @Test
    fun acceptingNamesTheBoxAndNobodyWhoLivesThere() {
        val invite = FrontDoorInvite("11".repeat(16), "Maple", "aa".repeat(32), hoodId, invitedHouseholdName = "Ours")
        val accept = NeighborhoodFounding.acceptBody(founder, invite, "55".repeat(32), "33".repeat(32), 5)
        assertEquals(setOf("invite_id", "accepted_at", "accept_signature"), keysOf(accept))
        val names = NeighborhoodFounding.acceptDigest(k(0xAA), hood, founder.memberPubkey, k(0x55), k(0x33), 5)
        assertArrayEquals(Crypto.ed25519Sign(names, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(accept, "accept_signature")!!))
    }

    @Test
    fun inboxReadsWhatTheBoxSends() {
        val inbox = NeighborhoodFounding.parseInbox(
            """{"incoming":[{"invite_id":"${"11".repeat(16)}","direction":"incoming","neighborhood_name":"Maple","neighborhood_dataset":"hood","neighborhood_founder_pubkey":"${"aa".repeat(32)}","neighborhood_id":"$hoodId","founding_box_url":"https://f.test","founding_tls_cert_sha256":null,"invited_household_founder_pubkey":null,"invited_family_id":"${"55".repeat(32)}","invited_household_name":"Ours","member_families":[{"household_founder_pubkey":"${"aa".repeat(32)}","household_name":"Theirs"}],"target_box_url":"https://t.test","status":"delivered","signature":"dd","created_at":1,"expires_at":2,"resolved_at":null}],"outgoing":[]}""",
        )
        val invite = inbox.incoming.single()
        assertTrue(inbox.outgoing.isEmpty())
        assertNull(invite.invitedHouseholdFounderPubkey)
        assertEquals("Ours", invite.invitedHouseholdName)
        assertEquals("55".repeat(32), invite.invitedFamilyId)
        assertEquals(listOf("Theirs"), invite.memberFamilies.map { it.householdName })
        assertEquals(hoodId, invite.neighborhoodId)
        assertEquals("delivered", invite.status)
        assertTrue(invite.isAnswerable)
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
            EntryRoute.Setup("https://box.test:8443/api"),
            EntryCode.parse("tinyweb://v1/clan-setup?node=$node"),
        )
        assertEquals(
            EntryRoute.Invite("https://box.test:8443/api", "ab".repeat(16)),
            EntryCode.parse("tinyweb://v1/clan-invite?node=$node&inv=${"ab".repeat(16)}"),
        )
        assertEquals("https://box.test/api/d/hood", NeighborhoodUrls.hoodBase("https://box.test/api/", "hood"))
        assertEquals("https://box.test/api/d/hood", NeighborhoodUrls.hoodBase("https://box.test/api/d/elm", "hood"))
        assertEquals("hood", NeighborhoodUrls.datasetOf("https://box.test/api/d/hood"))
        assertNull(NeighborhoodUrls.datasetOf("https://box.test/api"))
    }
}
