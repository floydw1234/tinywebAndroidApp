package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Enroll approve v2/v3 + fledgling begin live check against a SCRATCH
 * node only (TW_LIVE_BASE_URL, port 8001). Gated exactly like
 * FamilyAdminLiveScratchTest: skipped unless the env var is set, and
 * it never starts or stops any node (the shared lab node keeps its
 * STUN 3478 binding). BLE radio behavior is not exercised here.
 */
class EnrollApproveLiveScratchTest {

    private fun approve(client: NodeClient, founder: Identity, joiner: Identity, code: String, role: String? = null, kind: String? = null, sponsor: String? = null) {
        val pending = client.enrollPending(founder, code)
        val certHash = pending.certHashHex ?: error("missing cert_hash")
        val (nonce, _) = client.presenceChallenge(founder, code)
        val presenceSig = client.presenceSign(joiner, nonce, code, founder.deviceHex())
        client.enrollApprove(
            founder, code, null, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig,
            role = role, membershipKind = kind, fledglingSponsorMemberPubkey = sponsor,
        )
        assertEquals("approved", client.enrollStatus(code).status)
    }

    @Test
    fun v2ResidentV3HelperAndFledglingBeginAgainstScratchNode() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)

        // Default approval is v2 and enrolls a plain resident.
        val resident = Identity.generate("Resident")
        val residentBegin = client.enrollBegin(resident)
        approve(client, founder, resident, residentBegin.code)
        assertTrue(client.users(founder).any { it.pubkeyHex.equals(resident.memberHex(), ignoreCase = true) })

        // Helper kind produces a v3 approval: admin standing, no residency.
        val helper = Identity.generate("Helper")
        val helperBegin = client.enrollBegin(helper)
        approve(client, founder, helper, helperBegin.code, role = "user", kind = "helper")
        val helperRow = client.familyRoles(founder).first { it.memberHex.equals(helper.memberHex(), ignoreCase = true) }
        assertEquals("helper", helperRow.membershipKind)
        assertFalse(client.users(founder).any { it.pubkeyHex.equals(helper.memberHex(), ignoreCase = true) })

        // Fledgling begin carries its marker into the pending, and a v2
        // fledgling approval binds that sponsor.
        val kid = Identity.generate("Kid")
        val kidBegin = client.enrollBegin(kid, role = "fledgling", fledglingSponsorMemberPubkey = founder.memberHex())
        val kidPending = client.enrollPending(founder, kidBegin.code)
        assertTrue(kidPending.isFledgling)
        assertEquals(founder.memberHex().lowercase(), kidPending.fledglingSponsorMemberPubkey?.lowercase())
        approve(client, founder, kid, kidBegin.code, role = "fledgling", sponsor = founder.memberHex())
        val kidRow = client.familyRoles(founder).first { it.memberHex.equals(kid.memberHex(), ignoreCase = true) }
        assertEquals("fledgling", kidRow.role)
        assertEquals("resident", kidRow.membershipKind)
    }
}
