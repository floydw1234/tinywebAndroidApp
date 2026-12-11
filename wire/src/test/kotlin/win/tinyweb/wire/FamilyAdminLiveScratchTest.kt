package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Family admin live check against a SCRATCH node only (TW_LIVE_BASE_URL, port 8001). */
class FamilyAdminLiveScratchTest {

    @Test
    fun familyAdminRoutesAgainstScratchNode() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        // Founder + one enrolled kid, same presence-proof enrollment as K2LiveScratchTest.
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val kid = Identity.generate("Kid")
        val begin = client.enrollBegin(kid)
        val pending = client.enrollPending(founder, begin.code)
        val certHash = pending.certHashHex ?: error("missing cert_hash")
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(kid, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, kid.memberHex(), kid.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        assertEquals(2, client.users(founder).size)

        // GET /family/roles keeps kind, sponsor and remote-added fields.
        val roles = client.familyRoles(founder)
        assertEquals(2, roles.size)
        val founderRow = roles.first { it.memberHex.equals(founder.memberHex(), ignoreCase = true) }
        val kidRow = roles.first { it.memberHex.equals(kid.memberHex(), ignoreCase = true) }
        assertEquals("founder", founderRow.role)
        assertEquals("resident", kidRow.membershipKind)
        assertFalse(kidRow.remoteAdded)

        // Monitoring master switch: default off, founder flips it, a member cannot.
        assertFalse(client.familyMonitoring(founder).enabled)
        assertTrue(client.setFamilyMonitoring(founder, true).enabled)
        assertTrue(client.familyMonitoring(kid).enabled)
        try {
            client.setFamilyMonitoring(kid, false)
            fail("a non-founder PUT /family/monitoring must be refused")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
        }
        assertTrue(client.setFamilyMonitoring(founder, false).enabled.not())

        // POST /family/roles: fledgling needs a sponsor; the stored row comes back.
        val fledgling = client.setFamilyRole(founder, kid.memberHex(), "fledgling", founder.memberHex())
        assertEquals("fledgling", fledgling.role)
        assertEquals(founder.memberHex().lowercase(), fledgling.sponsorHex?.lowercase())
        val backToUser = client.setFamilyRole(founder, kid.memberHex(), "user")
        assertEquals("user", backToUser.role)
        // Nobody changes their own role.
        try {
            client.setFamilyRole(kid, kid.memberHex(), "super_user")
            fail("changing your own role must be refused")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
        }

        // Device lists (read-only).
        val household = client.householdDevices(founder)
        assertEquals(founder.memberHex().lowercase(), household.founderMemberPubkey?.lowercase())
        assertEquals(2, household.members.size)
        assertTrue(household.members.all { it.devices.isNotEmpty() })
        assertTrue(client.listDevices(kid, kid.memberHex()).isNotEmpty())

        // Household config: name write by an admin, refused for a plain member.
        val named = client.setHouseholdConfigFull(founder, null, "Live House")
        assertEquals("Live House", named.householdName)
        assertEquals("Live House", client.householdConfigFull(founder).householdName)
        assertTrue(client.householdConfigFull(founder).enabledApps.isNotEmpty())
        try {
            client.setHouseholdConfigFull(kid, null, "Kid House")
            fail("a non-admin POST /household/config must be refused")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
        }

        // POST /devices/revoke (settled rule): only the founder revokes, never the founder as target.
        try {
            client.revokeDevice(kid, kid.memberHex(), kid.deviceHex())
            fail("self-revocation must be refused")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
        }
        try {
            client.revokeDevice(founder, founder.memberHex(), founder.deviceHex())
            fail("the founder must never be a revoke target")
        } catch (e: NodeHttpException) {
            assertEquals(403, e.statusCode)
            assertTrue(e.serverError?.contains("Founder cannot be revoked") == true)
        }
        val revoked = client.revokeDevice(founder, kid.memberHex(), kid.deviceHex())
        assertEquals("revoked", revoked.status)
        assertFalse(revoked.isAlreadyRevoked)
        assertEquals("already_revoked", client.revokeDevice(founder, kid.memberHex(), kid.deviceHex()).status)
        val afterRevoke = client.householdDevices(founder)
        val kidDevices = afterRevoke.members.first { it.memberHex.equals(kid.memberHex(), ignoreCase = true) }.devices
        assertEquals("revoked", kidDevices.first { it.devicePubkey.equals(kid.deviceHex(), ignoreCase = true) }.status)

        // POST /family/remove: first call removes, the second reports already_removed.
        val removed = client.removeFamilyMember(founder, kid.memberHex())
        assertEquals("removed", removed.status)
        assertEquals(founder.memberHex().lowercase(), removed.removedBy.lowercase())
        assertTrue(client.removeFamilyMember(founder, kid.memberHex()).isAlreadyRemoved)
    }
}
