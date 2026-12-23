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
    private val founder = Identity.generate("Founder")

    @Test
    fun digestsMatchTheIphoneAndTheBox() {
        fun check(expected: String, digest: ByteArray) = assertEquals(expected, Hex.encode(digest))
        check("35f5ac9ecfc2fe02e2ca70011f9e73bde27084d2fc7a76f631b85d419e451998", NeighborhoodFounding.foundDigest(nf, "household-test", "Maple Clan", 1_700_086_400))
        check("ad5344a424995f39ec2c2cf47ce031194ca8a9e39dfdf50e39649a45fa33d0fd", NeighborhoodFounding.acceptDigest(nf, hf, 1_700_086_401))
        check("354c31facdd0e910478f420faa9064c73b0c8d0922b32860432f6cad7d7c042d", NeighborhoodFounding.admitDigest(nf, hf, 1_700_086_402))
        // The box pins these two.
        check("29a8f3673a564b080a27f84052fdec73d22a7119bffd4312a08553db003d2f4a", NeighborhoodFounding.admitDigest(k(0x11), k(0x22), 1_800_000_000))
        check("dfea226adc626f80370741a1b9ced31e081da310f1758d098d23989ae3d79a9b", NeighborhoodFounding.acceptDigest(k(0x11), k(0x22), 1_800_000_000))
        check("6f76114d8583b0112f568c0c3936c4f1d46f29e5e7db57de229c87e01dd1e972", NeighborhoodFounding.removeDigest(nf, hf, 1_700_086_403))
        check("fd2549017c5de3406c32cc7187d81e35612a44b5b930240f0888e9b7a0904db5", NeighborhoodFounding.withdrawDigest(nf, hf, 1_700_086_404))
        check("fd4bd80bc03bf1f1bc279181a41064f88535e8dca3a0f65a559652e2c7d188ee", NeighborhoodFounding.declineDigest(nf, hf, "0123456789abcdef0123456789abcdef", 1_700_086_405))
        check("2e8f0dc91f8ce6421c8b6b3391d5e701b9d07625db0fe5b6d98c2bf527a5e15f", RemoteInvite.founderDigest(ByteArray(16) { 0x11 }, "user", nf, "resident", "household-test", 1_700_086_406, k(0xCC)))
        check("96d71dbf13acf3e13494e58a4c98368935e1211c6c2f1e7fc5e1912f9ee6d916", NeighborhoodFounding.rosterDigest(nf, listOf(hf, nf), 1_700_086_400))
        check("5f942220fcdcb4a49a154ad560259824e3d17da6367b42e4aba5c2803824599d", NeighborhoodFounding.rosterDigest(hf, listOf(hf), 1))
        check("d75dee2cbd799b9339fb90acea40ec2308a0e9931d4e5b0f0cbac4039c4ad7b2", NeighborhoodFounding.rosterDigest(nf, listOf(k(0xCC), nf, hf, hf), 1_700_086_500))
    }

    private fun keysOf(body: String): Set<String> = Regex("\"([a-z_]+)\":").findAll(body).map { it.groupValues[1] }.toSet()

    @Test
    fun inviteAsksOnlyForTheBoxAndItsLinkRebuildsIt() {
        val built = NeighborhoodFounding.buildInvite(
            founder, "Maple \"Clan\"", "hood", "https://founding.test/api/", " https://target.test/api ",
            listOf(NeighborhoodMemberFamily(founder.memberHex(), "Founding Household")), 1_700_000_000,
        )
        val expected = setOf(
            "invite_id", "neighborhood_name", "neighborhood_dataset", "neighborhood_founder_pubkey", "neighborhood_household_id",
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
    fun rosterNamesResidentsAndFounderAndNeverHelpers() {
        val bb = "bb".repeat(32)
        val roles = listOf(NodeFamilyRole(bb, "user"), NodeFamilyRole("cc".repeat(32), "user", "helper"), NodeFamilyRole(bb.uppercase(), "user"))
        assertEquals(listOf("aa".repeat(32), bb), NeighborhoodFounding.rosterMembers(roles, "aa".repeat(32)))
        val body = NeighborhoodFounding.rosterBody(founder, roles, 1_700_086_400)
        assertEquals(setOf("household_founder_pubkey", "family_roster", "member_pubkeys", "updated_at", "signature"), keysOf(body))
        val signed = NeighborhoodFounding.rosterDigest(founder.memberPubkey, listOf(hf, founder.memberPubkey), 1_700_086_400)
        assertArrayEquals(Crypto.ed25519Sign(signed, founder.memberSecret), Hex.decode(NodeClient.extractJsonString(body, "signature")!!))

        val invite = FrontDoorInvite("11".repeat(16), "Maple", "aa".repeat(32), invitedHouseholdName = "Ours")
        val accept = NeighborhoodFounding.acceptBody(founder, invite, 5, roles, 1_700_086_400)
        assertEquals(setOf("invite_id", "accepted_at", "accept_signature", "family_roster", "member_pubkeys", "updated_at", "signature"), keysOf(accept))
        assertTrue("the same roster a push sends", accept.endsWith(body.substringAfter("\"family_roster\":")))
    }

    @Test
    fun inboxReadsWhatTheBoxSends() {
        val inbox = NeighborhoodFounding.parseInbox(
            """{"incoming":[{"invite_id":"${"11".repeat(16)}","direction":"incoming","neighborhood_name":"Maple","neighborhood_dataset":"hood","neighborhood_founder_pubkey":"${"aa".repeat(32)}","neighborhood_household_id":"h","founding_box_url":"https://f.test","founding_tls_cert_sha256":null,"invited_household_founder_pubkey":null,"invited_household_name":"Ours","member_families":[{"household_founder_pubkey":"${"aa".repeat(32)}","household_name":"Theirs"}],"target_box_url":"https://t.test","transport":"direct","status":"pending","sealed_payload":"abc","signature":"dd","created_at":1,"expires_at":2,"resolved_at":null}],"outgoing":[]}""",
        )
        val invite = inbox.incoming.single()
        assertTrue(inbox.outgoing.isEmpty())
        assertNull(invite.invitedHouseholdFounderPubkey)
        assertEquals("Ours", invite.invitedHouseholdName)
        assertEquals(listOf("Theirs"), invite.memberFamilies.map { it.householdName })
        assertEquals("pending", invite.status)
        assertEquals("direct", invite.transport)
        assertNotNull(NeighborhoodFounding.openStored(invite, listOf("a", "b", "c")))
        assertNull(NeighborhoodFounding.openStored(invite.copy(sealedPayload = null), listOf("a", "b", "c")))
    }

    @Test
    fun onlyABoxThatAnsweredCanProveANeighborhoodGone() {
        val config = ClanConfig("Maple", "aa", "h", "F", 1, "s")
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
