package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Digests
import win.tinyweb.wire.EntryCode
import win.tinyweb.wire.EntryRoute
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.NodeUser
import java.io.File

/** P4 multi-family: two-family switch, per-family signing, hosted enroll, helper display, household names. */
class MultiFamilyP4Test {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    private fun identity(seed: Byte, name: String, node: String): Identity {
        // Real keypairs so per-family signing verifies; the seed only varies the fixture.
        val generated = Identity.generate(name)
        return generated.copy(displayName = name, enrolled = true, nodeBaseUrl = node)
    }

    private fun twoFamilies(): List<Family> = listOf(
        Family(
            identity(1, "Amy", "https://box-a.test/api"), null,
            kind = FamilyKind.HOME, householdName = "The A House",
        ),
        Family(
            identity(9, "Ben", "https://box-b.test/d/hosted"), null,
            kind = FamilyKind.fromNodeBase("https://box-b.test/d/hosted"),
            householdName = "The B House",
        ),
    )

    @Test
    fun twoFamilyFixtureSwitchesBothWaysWithoutLeaking() {
        val encoded = twoFamilies().map { FamilyLineCodec.encode(it) }
        val decoded = encoded.map { FamilyLineCodec.decode(it)!! }
        assertEquals(2, decoded.size)
        // Switch A -> B -> A by index, as switchFamily does.
        var active = 0
        assertEquals("The A House", decoded[active].switcherTitle)
        assertEquals("https://box-a.test/api", decoded[active].identity.nodeBaseUrl)
        active = 1
        assertEquals("The B House", decoded[active].switcherTitle)
        assertEquals("https://box-b.test/d/hosted", decoded[active].identity.nodeBaseUrl)
        assertEquals(FamilyKind.HOSTED, decoded[active].kind)
        active = 0
        assertEquals("The A House", decoded[active].switcherTitle)
        assertEquals(FamilyKind.HOME, decoded[active].kind)
        assertFalse(decoded[0].id == decoded[1].id)
    }

    @Test
    fun perFamilySigningVerifiesOnlyWithThatFamilysKey() {
        val (a, b) = twoFamilies()
        for (fam in listOf(a, b)) {
            val headers = fam.identity.signedHeaders("GET", "/family/roles", "", 1_700_000_000L)
            // Recompute the digest the headers signed and verify it.
            val sig = win.tinyweb.wire.Hex.decode(headers.getValue("X-Signature"))
            val nonce = win.tinyweb.wire.Hex.decode(headers.getValue("X-Nonce"))
            val digest = Digests.requestDigest(
                "GET", "/family/roles", "", "1700000000",
                fam.identity.memberPubkey, ByteArray(0), nonce,
            )
            assertTrue(Crypto.ed25519Verify(sig, digest, fam.identity.memberPubkey))
            val other = if (fam === a) b else a
            assertFalse(Crypto.ed25519Verify(sig, digest, other.identity.memberPubkey))
        }
    }

    @Test
    fun hostedBaseIsCarriedThroughScannedEntryUnchanged() {
        val hosted = "https://box-b.test/d/hosted"
        assertEquals("hosted", FamilyKind.hostedDatasetName(hosted))
        assertEquals(FamilyKind.HOSTED, FamilyKind.fromNodeBase(hosted))
        assertEquals(FamilyKind.HOSTED, FamilyKind.fromNodeBase("$hosted/"))
        assertNull(FamilyKind.hostedDatasetName("https://box-a.test/api"))
        assertEquals(FamilyKind.HOME, FamilyKind.fromNodeBase("https://box-a.test/api"))
        val route = EntryCode.parse(EntryCode.setupString(hosted))
        assertEquals(EntryRoute.Setup(hosted), route)
        val joinRoute = EntryCode.parse(EntryCode.joinString(hosted, "code-1"))
        assertEquals(EntryRoute.Join(hosted, "code-1"), joinRoute)
        // Enrollment keeps the hosted base as the family node address.
        val fam = Family(
            identity(9, "Ben", hosted), null, kind = FamilyKind.fromNodeBase(hosted),
        )
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(fam))!!
        assertEquals(hosted, decoded.identity.nodeBaseUrl)
        assertEquals(FamilyKind.HOSTED, decoded.kind)
        assertEquals("Hosted family", decoded.kindCaption)
    }

    @Test
    fun helperDisplayRuleHidesBedroomsAndShowsCaption() {
        val me = "aa".repeat(32)
        val roles = listOf(
            NodeFamilyRole(me, "user", membershipKind = "helper"),
            NodeFamilyRole("bb".repeat(32), "founder"),
        )
        assertTrue(isHelperMember(roles, me))
        assertTrue(isHelperMember(roles, me.uppercase()))
        assertFalse(isHelperMember(roles, "bb".repeat(32)))
        assertFalse(isHelperMember(emptyList(), me))
        assertEquals("you help run this house", HELPER_HOUSE_CAPTION)
        val members = listOf(NodeUser(me, "Me"), NodeUser("bb".repeat(32), "Ben"))
        assertTrue(bedroomsForViewer(members, me, isHelper = true).isEmpty())
        assertEquals(
            listOf("bb".repeat(32)),
            bedroomsForViewer(members, me, isHelper = false).map { it.pubkeyHex },
        )
        val main = source("MainActivity.kt")
        assertTrue(main.contains("HELPER_HOUSE_CAPTION"))
        assertTrue(main.contains("if (!vm.iAmHelper())"))
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("if (iAmHelper()) return"))
    }

    @Test
    fun householdNameRenderingPrefersBoxNameAndFallsBackToMemberName() {
        val named = Family(identity(1, "Amy", "https://box-a.test/api"), null, householdName = "The Smiths")
        assertEquals("The Smiths", named.displayHouseholdName)
        assertEquals("The Smiths", named.switcherTitle)
        val blank = Family(identity(1, "Amy", "https://box-a.test/api"), null, householdName = "")
        assertNull(blank.displayHouseholdName)
        assertEquals("Amy", blank.switcherTitle)
        val unset = Family(identity(1, "Amy", "https://box-a.test/api"), null)
        assertEquals("Amy", unset.switcherTitle)
        // Cached name round-trips at index 27; legacy lines without it load as null.
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(named))!!
        assertEquals("The Smiths", decoded.householdName)
        val fields = FamilyLineCodec.encode(named).split("|")
        assertEquals(28, fields.size)
        assertEquals("The Smiths", fields[27])
        val legacy = FamilyLineCodec.decode(fields.dropLast(1).joinToString("|"))!!
        assertNull(legacy.householdName)
        val main = source("MainActivity.kt")
        assertTrue(main.contains("f.switcherTitle"))
    }

    @Test
    fun membershipDetailLinesNeverDropKindSponsorOrRemote() {
        val sponsor = "ee".repeat(32)
        val entry = NodeFamilyRole(
            "dd".repeat(32), "fledgling", membershipKind = "helper",
            sponsorHex = sponsor, remoteAdded = true, remoteClearedAt = 1764800000L,
        )
        val lines = familyRoleDetailLines(entry) { "Sponsor Sam" }
        assertEquals(
            listOf("Kind: Helper", "Sponsor: Sponsor Sam", "Added remotely", "Remote mark cleared"),
            lines,
        )
        val plain = NodeFamilyRole("aa".repeat(32), "user")
        assertEquals(listOf("Kind: Resident"), familyRoleDetailLines(plain) { it })
        val main = source("MainActivity.kt")
        assertTrue(main.contains("familyRoleDetailLines(entry)"))
        assertTrue(main.contains("familyRoleDetailLines(target)"))
    }

    @Test
    fun enrollmentFlowsDeriveHostedKindFromNodeBase() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("kind = FamilyKind.fromNodeBase(nodeUrl)"))
        assertTrue(vm.contains("kind = FamilyKind.fromNodeBase(nodeBase)"))
    }
}
