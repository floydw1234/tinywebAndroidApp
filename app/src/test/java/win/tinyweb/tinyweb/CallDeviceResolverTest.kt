package win.tinyweb.tinyweb

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one member-to-device resolver for calls (next to [bulletinGroup]):
 * which group each caller supplies, the first-device choice, and the
 * bulletin-only retry after a fresh GET /groups.
 */
class CallDeviceResolverTest {

    private val me = Identity.generate("Ay").copy(enrolled = true)
    private val bea = Identity.generate("Bea")
    private val bulletinId = "bb".repeat(16)
    private val explicitId = "aa".repeat(16)

    private var shareCalls = AtomicInteger(0)
    private var groupsCalls = AtomicInteger(0)
    /** Share-recipients answers in call order; the last one repeats. */
    private var shareAnswers = listOf("""{"devices":[]}""")
    private var groupsAnswer = """{"groups":[]}"""

    private val server = LocalBox { path ->
        when {
            path == "/a/groups" -> { groupsCalls.incrementAndGet(); groupsAnswer }
            path.endsWith("/share-recipients") -> shareAnswers[(shareCalls.getAndIncrement()).coerceAtMost(shareAnswers.lastIndex)]
            else -> null
        }
    }
    @After fun stop() = server.stop()

    private val client = NodeClient("${server.url}/a")
    private val id = me.copy(nodeBaseUrl = "${server.url}/a")

    private fun devicesJson(vararg rows: Pair<String, String>) =
        """{"devices":[${rows.joinToString(",") { """{"member_pubkey":"${it.first}","device_pubkey":"${it.second}"}""" }}]}"""

    private fun bulletinJson() =
        """{"groups":[{"group_id":"$bulletinId","name":"Living Room","creator":"${me.memberHex()}","bulletin":true,"members":["${me.memberHex()}","${bea.memberHex()}"]}]}"""

    /** The bulletin scope the bulletin callers supply: the box-flagged bulletin from a fresh GET /groups. */
    private fun freshBulletinId(): String? = bulletinGroup(client.groups(id))?.groupIdHex

    @Test
    fun explicitGroupLookupTakesTheMembersFirstDeviceAndNeverFetchesGroups() {
        shareAnswers = listOf(devicesJson(
            me.memberHex() to "11".repeat(32),
            bea.memberHex().uppercase() to "22".repeat(32),
            bea.memberHex() to "33".repeat(32),
        ))
        val device = callDeviceHexForMember(client, id, explicitId, bea.memberHex())
        assertEquals("22".repeat(32), device)
        assertEquals(1, shareCalls.get())
        assertEquals(0, groupsCalls.get())
        assertTrue(server.asked.none { it == "GET /a/groups" })
    }

    @Test
    fun explicitGroupMissReturnsNullAfterOneLookupWithNoRetry() {
        shareAnswers = listOf(devicesJson(me.memberHex() to "11".repeat(32)))
        assertNull(callDeviceHexForMember(client, id, explicitId, bea.memberHex()))
        assertEquals(1, shareCalls.get())
        assertEquals(0, groupsCalls.get())
    }

    @Test
    fun bulletinLookupWithNoKnownBulletinSelectsTheFlaggedGroupFromFreshGroups() {
        groupsAnswer = bulletinJson()
        shareAnswers = listOf(devicesJson(bea.memberHex() to "22".repeat(32)))
        val device = callDeviceHexForBulletinMember(client, id, bea.memberHex(), knownBulletinGroupIdHex = null, ::freshBulletinId)
        assertEquals("22".repeat(32), device)
        assertEquals(1, groupsCalls.get())
        assertEquals(1, shareCalls.get())
        assertTrue(server.asked.any { it == "GET /a/groups/$bulletinId/share-recipients" })
    }

    @Test
    fun bulletinLookupRetriesOnceAfterAFreshGroupsFetchOnAMiss() {
        groupsAnswer = bulletinJson()
        shareAnswers = listOf(
            devicesJson(me.memberHex() to "11".repeat(32)),
            devicesJson(bea.memberHex() to "22".repeat(32)),
        )
        val device = callDeviceHexForBulletinMember(client, id, bea.memberHex(), knownBulletinGroupIdHex = bulletinId, ::freshBulletinId)
        assertEquals("22".repeat(32), device)
        assertEquals(2, shareCalls.get())
        assertEquals(1, groupsCalls.get())
    }

    @Test
    fun bulletinLookupStillRefusesAfterTheOneRetryMisses() {
        groupsAnswer = bulletinJson()
        shareAnswers = listOf(devicesJson(me.memberHex() to "11".repeat(32)))
        assertNull(callDeviceHexForBulletinMember(client, id, bea.memberHex(), knownBulletinGroupIdHex = bulletinId, ::freshBulletinId))
        assertEquals("retry once, never a loop", 2, shareCalls.get())
        assertEquals(1, groupsCalls.get())
    }

    @Test
    fun bulletinLookupWithNoBulletinAnywhereNeverAsksShareRecipients() {
        groupsAnswer = """{"groups":[]}"""
        assertNull(callDeviceHexForBulletinMember(client, id, bea.memberHex(), knownBulletinGroupIdHex = null, ::freshBulletinId))
        assertEquals(0, shareCalls.get())
    }
}
