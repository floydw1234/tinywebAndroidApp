package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollApproveTest {

    private val member = ByteArray(32) { 0x0A }
    private val device = ByteArray(32) { 0x0B }
    private val certHash = Crypto.sha256(byteArrayOf(1, 2, 3))
    private val ts = 1700000000L
    private val sponsorHex = "0c".repeat(32)

    // Digest vectors computed independently (Python hashlib, box identity.rs layout).

    @Test
    fun v1DigestVectorUnchanged() {
        assertEquals(
            "67370a5a12460e175db613fcb2dfab7888327fb9fda506d5fd6043a1d060c1fb",
            Hex.encode(Digests.enrollApproveDigest(member, device, certHash, ts)),
        )
    }

    @Test
    fun v2DigestBindsRoleAndSponsor() {
        assertEquals(
            "8e365c187f2b80a941043a2dfa6deb4b411a6052cc0c03b9dd2cf9d9275edda0",
            Hex.encode(Digests.enrollApproveDigestV2(member, device, certHash, ts, 0, ByteArray(32))),
        )
        assertEquals(
            "8be8b87ad2161e1707d5ccbe11ca38fa0290321c9eca3d4a3fb43388e7a579c9",
            Hex.encode(
                Digests.enrollApproveDigestV2(
                    member, device, certHash, ts, 2, ByteArray(32) { 0x0C },
                ),
            ),
        )
    }

    @Test
    fun v3DigestBindsKindAfterSponsor() {
        assertEquals(
            "b1bf92ccd1c68a81a041436fe19b82ac5a0aadfe39018ea43368d790375c5293",
            Hex.encode(Digests.enrollApproveDigestV3(member, device, certHash, ts, 0, ByteArray(32), 1)),
        )
        assertEquals(
            "58968f74a25dda3eb2209941e365e76860b2fe5f81b8185b1a50235d8ffa0b2e",
            Hex.encode(Digests.enrollApproveDigestV3(member, device, certHash, ts, 1, ByteArray(32), 0)),
        )
    }

    @Test
    fun roleAndKindBytesMatchTheBox() {
        assertEquals(0.toByte(), EnrollApproval.roleByte("user"))
        assertEquals(1.toByte(), EnrollApproval.roleByte("super_user"))
        assertEquals(2.toByte(), EnrollApproval.roleByte("fledgling"))
        assertEquals(0.toByte(), EnrollApproval.roleByte("founder"))
        assertEquals(0.toByte(), EnrollApproval.kindByte("resident"))
        assertEquals(1.toByte(), EnrollApproval.kindByte("helper"))
        assertThrows(IllegalArgumentException::class.java) { EnrollApproval.roleByte("ghost") }
        assertThrows(IllegalArgumentException::class.java) { EnrollApproval.kindByte("ghost") }
    }

    @Test
    fun helperAlwaysSelectsV3AndResidentSelectsV2() {
        assertEquals(3, EnrollApproval.approvalVersionFor("user", "helper"))
        assertEquals(3, EnrollApproval.approvalVersionFor("super_user", "helper"))
        assertEquals(2, EnrollApproval.approvalVersionFor("user", "resident"))
        assertEquals(2, EnrollApproval.approvalVersionFor("fledgling", "resident"))
        assertEquals(2, EnrollApproval.approvalVersionFor(null, null))
    }

    @Test
    fun helperFledglingAndSponsorlessFledglingAreRefusedLocally() {
        assertThrows(IllegalArgumentException::class.java) {
            EnrollApproval.approvalVersionFor("fledgling", "helper")
        }
        assertThrows(IllegalArgumentException::class.java) {
            EnrollApproval.validate("fledgling", "resident", null as String?)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EnrollApproval.sponsorOrZero("fledgling", null)
        }
        // A non-fledgling never binds a sponsor, even when one is passed.
        assertTrue(EnrollApproval.sponsorOrZero("user", sponsorHex).all { it == 0.toByte() })
        assertEquals(32, EnrollApproval.sponsorOrZero("fledgling", sponsorHex).size)
    }

    @Test
    fun pickErrorMirrorsTheBoxForEveryUiPick() {
        // Cases formerly copy-pasted in JoinFlow.approvalPickError (CL-4):
        // the wire owner now answers every UI path through pickError.
        assertEquals(
            "Only the founder can add a super user.",
            EnrollApproval.pickError("super_user", "resident", null, approverIsFounder = false),
        )
        assertNull(EnrollApproval.pickError("super_user", "resident", null, approverIsFounder = true))
        assertEquals(
            "Helper members cannot be fledglings.",
            EnrollApproval.pickError("fledgling", "helper", sponsorHex, approverIsFounder = true),
        )
        assertEquals(
            "A fledgling needs a sponsor: pick a sponsor first.",
            EnrollApproval.pickError("fledgling", "resident", null, approverIsFounder = true),
        )
        assertNull(EnrollApproval.pickError("fledgling", "resident", sponsorHex, approverIsFounder = false))
        assertNull(EnrollApproval.pickError("user", "helper", null, approverIsFounder = false))
        assertNull(EnrollApproval.pickError("user", "resident", null, approverIsFounder = false))
        assertNull(EnrollApproval.pickError(null, null, null, approverIsFounder = false))
        // Founder check wins first, exactly as the deleted UI copy ordered it.
        assertEquals(
            "Only the founder can add a super user.",
            EnrollApproval.pickError("super_user", "helper", null, approverIsFounder = false),
        )
    }

    @Test
    fun offeredKindsMatchThePicker() {
        assertEquals(listOf("resident", "helper"), EnrollApproval.offeredKinds)
    }

    @Test
    fun selectableRolesMatchIos() {
        assertEquals(listOf("user", "super_user", "fledgling"), EnrollApproval.selectableRoles(true))
        assertEquals(listOf("user", "fledgling"), EnrollApproval.selectableRoles(false))
        assertEquals(listOf("user", "super_user", "fledgling"), EnrollApproval.offeredRoles)
    }

    private fun approveBody(
        version: Int = 1, role: String? = null, kind: String? = null, sponsor: String? = null,
    ): String = NodeClient.enrollApproveBody(
        code = "CODE-A", codeHash = null,
        timestamp = ts, signatureHex = "aa".repeat(64),
        approverMemberHex = "bb".repeat(32), approverDeviceHex = "cc".repeat(32),
        presenceNonceHex = "dd".repeat(32), presenceSignatureHex = "ee".repeat(64),
        approvalVersion = version, role = role, membershipKind = kind,
        fledglingSponsorMemberPubkey = sponsor,
    )

    @Test
    fun v1ApproveBodyIsTheLegacyShape() {
        val body = approveBody()
        assertFalse(body.contains("approval_version"))
        assertFalse(body.contains("\"role\""))
        assertFalse(body.contains("membership_kind"))
        assertFalse(body.contains("fledgling_sponsor"))
        assertTrue(body.contains("\"code\":\"CODE-A\""))
    }

    @Test
    fun v2ApproveBodyBindsRoleAndSponsor() {
        val user = approveBody(version = 2, role = "user")
        assertTrue(user.contains("\"approval_version\":2"))
        assertTrue(user.contains("\"role\":\"user\""))
        assertFalse(user.contains("membership_kind"))
        assertFalse(user.contains("fledgling_sponsor"))
        val fledgling = approveBody(version = 2, role = "fledgling", sponsor = sponsorHex)
        assertTrue(fledgling.contains("\"role\":\"fledgling\""))
        assertTrue(fledgling.contains("\"fledgling_sponsor_member_pubkey\":\"$sponsorHex\""))
        assertThrows(IllegalArgumentException::class.java) { approveBody(version = 2, role = "fledgling") }
    }

    @Test
    fun v3ApproveBodyAddsMembershipKindAndHelperNeedsV3() {
        val helper = approveBody(version = 3, role = "user", kind = "helper")
        assertTrue(helper.contains("\"approval_version\":3"))
        assertTrue(helper.contains("\"role\":\"user\""))
        assertTrue(helper.contains("\"membership_kind\":\"helper\""))
        val resident = approveBody(version = 3, role = "super_user", kind = "resident")
        assertTrue(resident.contains("\"membership_kind\":\"resident\""))
        assertThrows(IllegalArgumentException::class.java) { approveBody(version = 2, role = "user", kind = "helper") }
        assertThrows(IllegalArgumentException::class.java) { approveBody(version = 1, role = "user", kind = "helper") }
        assertThrows(IllegalArgumentException::class.java) {
            approveBody(version = 3, role = "fledgling", kind = "helper", sponsor = sponsorHex)
        }
        assertThrows(IllegalArgumentException::class.java) { approveBody(version = 4) }
    }

    @Test
    fun v2AndV3ApproveBodiesKeepCodeHashIdentification() {
        val body = NodeClient.enrollApproveBody(
            code = null, codeHash = "3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9",
            timestamp = ts, signatureHex = "aa".repeat(64),
            approverMemberHex = "bb".repeat(32), approverDeviceHex = "cc".repeat(32),
            presenceNonceHex = "dd".repeat(32), presenceSignatureHex = "ee".repeat(64),
            approvalVersion = 3, role = "user", membershipKind = "helper",
        )
        assertTrue(body.contains("\"code_hash\":\"3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9\""))
        assertFalse(body.contains("\"code\":"))
    }

    @Test
    fun beginBodySendsFledglingMarkerExactlyAsIos() {
        val fledgling = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Kid", certHex = "cc",
            role = "fledgling", fledglingSponsorMemberPubkey = sponsorHex,
        )
        assertTrue(fledgling.contains("\"is_fledgling\":true"))
        assertTrue(fledgling.contains("\"fledgling_sponsor_member_pubkey\":\"$sponsorHex\""))
        assertFalse(fledgling.contains("invite_code"))

        val named = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Sam", certHex = "cc", role = "user",
        )
        assertTrue(named.contains("\"is_fledgling\":false"))
        assertFalse(named.contains("fledgling_sponsor"))

        val plain = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Sam", certHex = "cc", inviteId = "0123456789abcdef0123456789abcdef",
        )
        assertFalse(plain.contains("is_fledgling"))
        assertTrue(plain.contains("\"invite_id\":\"0123456789abcdef0123456789abcdef\""))
        assertFalse(plain.contains("invite_code"))

        assertThrows(IllegalArgumentException::class.java) {
            NodeClient.enrollBeginBody(
                memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
                displayName = "Kid", certHex = "cc", role = "fledgling",
            )
        }
    }

    @Test
    fun pendingParsesFledglingMarkerAndDefaults() {
        val fledgling = NodeClient.parsePendingInfo(
            """{"status":"pending","display_name":"Kid","is_fledgling":true,"fledgling_sponsor_member_pubkey":"$sponsorHex"}""",
        )
        assertTrue(fledgling.isFledgling)
        assertEquals(sponsorHex, fledgling.fledglingSponsorMemberPubkey)
        assertEquals("fledgling", EnrollApproval.defaultRoleFor(fledgling))
        assertEquals(sponsorHex, EnrollApproval.defaultSponsorFor(fledgling))

        val plain = NodeClient.parsePendingInfo("""{"status":"pending","display_name":"Sam"}""")
        assertFalse(plain.isFledgling)
        assertNull(plain.fledglingSponsorMemberPubkey)
        assertEquals("user", EnrollApproval.defaultRoleFor(plain))
        assertNull(EnrollApproval.defaultSponsorFor(plain))
    }

    @Test
    fun signatureVerifiesAgainstTheVersionedDigestItClaims() {
        // The approver device key signs the v3 digest for a helper and the
        // v2 digest for a resident; each verifies only under its own digest.
        val approver = Identity.generate("Approver")
        val v3 = Digests.enrollApproveDigestV3(member, device, certHash, ts, 0, ByteArray(32), 1)
        val sig3 = Crypto.ed25519Sign(v3, approver.deviceSecret)
        assertTrue(Crypto.ed25519Verify(sig3, v3, approver.devicePubkey))
        val v2 = Digests.enrollApproveDigestV2(member, device, certHash, ts, 0, ByteArray(32))
        assertFalse(Crypto.ed25519Verify(sig3, v2, approver.devicePubkey))
    }
}
