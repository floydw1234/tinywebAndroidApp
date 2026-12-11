package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeClientInviteTest {

    private val inviteId = "0123456789abcdef0123456789abcdef"

    @Test
    fun enrollBeginBodyCarriesInviteIdWhenScanned() {
        val body = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Kid", certHex = "cc",
            inviteId = inviteId,
        )
        assertTrue(body.contains("\"invite_id\":\"$inviteId\""))
        assertFalse(body.contains("invite_code"))
        assertTrue(body.contains("\"display_name\":\"Kid\""))
    }

    @Test
    fun enrollBeginBodyOmitsInviteIdWhenNotScanned() {
        val body = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Kid", certHex = "cc",
            inviteId = null,
        )
        assertFalse(body.contains("invite_id"))
        assertFalse(body.contains("invite_code"))
    }

    @Test
    fun enrollBeginBodyNeverCarriesInviteCode() {
        // iOS never sends `invite_code` and the box ignores it; the field is gone.
        val body = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Kid", certHex = "cc",
            inviteId = inviteId,
        )
        assertFalse(body.contains("invite_code"))
        assertTrue(body.contains("\"invite_id\":\"$inviteId\""))
    }

    @Test
    fun pendingListParsesInviteIdAndKeysOnShownInvite() {
        val json = """
            {"pending":[
              {"code":"CODE-A","status":"pending","display_name":"Kid","device_label":"android","member_pubkey":"m1","device_pubkey":"d1","cert_hash":"h1","expires_at":1700000600,"invite_id":"$inviteId"},
              {"code":"CODE-B","status":"pending","display_name":"Other","expires_at":1700000600},
              {"code":"CODE-C","status":"pending","display_name":"Third","invite_id":"ffffffffffffffffffffffffffffffff"}
            ]}
        """.trimIndent()
        val entries = NodeClient.parsePendingList(json)
        assertEquals(3, entries.size)
        assertEquals("CODE-A", entries[0].code)
        assertEquals(inviteId, entries[0].inviteId)
        assertEquals("Kid", entries[0].displayName)
        assertNull(entries[1].inviteId)
        // The parent's list keys on the invite it is showing.
        val expected = entries.filter { it.inviteId == inviteId && it.status == "pending" }
        assertEquals(listOf("CODE-A"), expected.map { it.code })
    }

    // SHA256("0123456789abcdef0123456789abcdef"), the fixed code_hash vector.
    private val codeHashHex = "3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9"
    private val rawCode = "0123456789abcdef0123456789abcdef"

    @Test
    fun pendingListEntryWithCodeHashAndNoCodeProducesUsableWatchedEnrollment() {
        val json = """
            {"pending":[
              {"status":"pending","display_name":"Kid","device_label":"android","member_pubkey":"m1","device_pubkey":"d1","cert_hash":"h1","expires_at":1700000600,"invite_id":"$inviteId","code_hash":"$codeHashHex"}
            ]}
        """.trimIndent()
        val entries = NodeClient.parsePendingList(json)
        assertEquals(1, entries.size)
        val entry = entries[0]
        assertNull(entry.code)
        assertEquals(codeHashHex, entry.codeHash)
        assertTrue(entry.isHashIdentified)
        assertEquals(codeHashHex, entry.pendingKey())
        val watched = entry.watchedEnrollment()
        assertTrue(watched != null)
        assertTrue(watched!!.isHashIdentified)
        assertNull(watched.code)
        assertEquals(codeHashHex, watched.codeHash)
        assertEquals(inviteId, watched.inviteId)
        // Usable for BLE matching: it matches an identity built from the raw code.
        val identity = Presence.identityValueForCode(rawCode, "Kid")
        assertEquals(codeHashHex, Presence.matchIdentity(identity, listOf(watched), inviteId)?.codeHash)
    }

    @Test
    fun presenceChallengeAndApproveBodiesCarryCodeHashForHashIdentifiedPendings() {
        val challenge = NodeClient.presenceChallengeBody(code = null, codeHash = codeHashHex)
        assertTrue(challenge.contains("\"code_hash\":\"$codeHashHex\""))
        assertFalse(challenge.contains("\"code\":"))
        val approve = NodeClient.enrollApproveBody(
            code = null, codeHash = codeHashHex,
            timestamp = 1700000000L, signatureHex = "aa".repeat(64),
            approverMemberHex = "bb".repeat(32), approverDeviceHex = "cc".repeat(32),
            presenceNonceHex = "dd".repeat(32), presenceSignatureHex = "ee".repeat(64),
        )
        assertTrue(approve.contains("\"code_hash\":\"$codeHashHex\""))
        assertFalse(approve.contains("\"code\":"))
        assertTrue(approve.contains("\"presence_nonce\":\"${"dd".repeat(32)}\""))
        // Code-identified pendings keep the existing code path.
        val byCodeChallenge = NodeClient.presenceChallengeBody(code = rawCode, codeHash = null)
        assertTrue(byCodeChallenge.contains("\"code\":\"$rawCode\""))
        assertFalse(byCodeChallenge.contains("code_hash"))
        val byCodeApprove = NodeClient.enrollApproveBody(
            code = rawCode, codeHash = null,
            timestamp = 1700000000L, signatureHex = "aa".repeat(64),
            approverMemberHex = "bb".repeat(32), approverDeviceHex = "cc".repeat(32),
            presenceNonceHex = "dd".repeat(32), presenceSignatureHex = "ee".repeat(64),
        )
        assertTrue(byCodeApprove.contains("\"code\":\"$rawCode\""))
        assertFalse(byCodeApprove.contains("code_hash"))
    }

    @Test
    fun pendingInfoParsesCodeHashWhenPresent() {
        val withHash = NodeClient.parsePendingInfo(
            """{"status":"pending","display_name":"Kid","code_hash":"$codeHashHex"}"""
        )
        assertEquals(codeHashHex, withHash.codeHash)
        val without = NodeClient.parsePendingInfo("""{"code":"CODE-B","status":"pending"}""")
        assertNull(without.codeHash)
        assertNull(without.watchedEnrollment()?.codeHash)
        assertEquals("CODE-B", without.watchedEnrollment()?.code)
    }

    @Test
    fun pendingInfoParsesInviteIdWhenPresent() {
        val withInvite = NodeClient.parsePendingInfo(
            """{"code":"CODE-A","status":"pending","display_name":"Kid","invite_id":"$inviteId"}"""
        )
        assertEquals(inviteId, withInvite.inviteId)
        assertEquals("CODE-A", withInvite.code)
        val without = NodeClient.parsePendingInfo("""{"code":"CODE-B","status":"pending"}""")
        assertNull(without.inviteId)
    }
}
