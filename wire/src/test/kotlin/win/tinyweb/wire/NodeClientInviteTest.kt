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
            inviteCode = null, inviteId = inviteId,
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
            inviteCode = null, inviteId = null,
        )
        assertFalse(body.contains("invite_id"))
        assertFalse(body.contains("invite_code"))
    }

    @Test
    fun enrollBeginBodyStillCarriesLegacyInviteCode() {
        val body = NodeClient.enrollBeginBody(
            memberHex = "aa".repeat(32), deviceHex = "bb".repeat(32),
            displayName = "Kid", certHex = "cc",
            inviteCode = "abc123", inviteId = inviteId,
        )
        assertTrue(body.contains("\"invite_code\":\"abc123\""))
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
