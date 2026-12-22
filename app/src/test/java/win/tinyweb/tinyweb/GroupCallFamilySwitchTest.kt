package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSignal
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.Envelope
import win.tinyweb.wire.GroupCallNote
import win.tinyweb.wire.GroupCalls
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeGroup
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Switching family mid-call: the old family's box must be told the call
 * ended (group-call note for a group call, end/decline signal for a 1:1
 * call), and a switch with no call must send nothing. Two local boxes
 * stand in for the two families' boxes at `/a` and `/b`.
 */
class GroupCallFamilySwitchTest {

    private class Saved(var families: List<Family>, var active: Int = 0) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = active
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families; this.active = active }
        override fun clear() { families = emptyList(); active = 0 }
    }

    private val notesA = CopyOnWriteArrayList<Envelope>()
    private val signalsA = CopyOnWriteArrayList<String>()
    private val server = LocalBox { path ->
        val box = path.substring(1, 2)
        val rest = path.substring(2)
        when (rest) {
            "/content/submit" -> "{}"
            "/groups" -> """{"groups":[]}"""
            "/lobby/presence" -> """{"members":[]}"""
            "/lobby/signals" -> """{"signals":[]}"""
            "/calls/signals" -> """{"signals":[${(if (box == "a") signalsA else emptyList()).joinToString(",")}]}"""
            "/content/recent" -> """{"envelopes":[${(if (box == "a") notesA else emptyList()).joinToString(",") { """{"content_type":173,"timestamp":1,"envelope":"${Hex.encode(it.serialize())}"}""" }}]}"""
            else -> null
        }
    }
    @After fun stop() { ActiveCallRegistry.clear(); server.stop(); main.close() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "group-switch-test")
    }
    private fun family(name: String, box: String) = Family(
        Identity.generate(name).copy(enrolled = true, nodeBaseUrl = "${server.url}/$box"), null,
    )
    private val a = family("Ay", "a")
    private val b = family("Bee", "b")
    private val other = Identity.generate("Other")
    private val group = NodeGroup("aa".repeat(16), "Everyone", a.id, listOf(a.id, other.memberHex()))
    private val saved = Saved(listOf(a, b))
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private fun <T> on(work: suspend () -> T): T = runBlocking(main) { work() }
    private val phone = on { PhoneModel(app, saved, main) }
    private val modelA get() = on { phone.current.value }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!on { check() }) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun posted(box: String, type: Int) = server.sentBytes.filter { it.first == "/$box/content/submit" }
        .map { Envelope.parse(it.second) }.filter { it.header.contentType == type }.map { it.payloadCiphertext }
    private fun groupNotes(box: String) = posted(box, ContentTypes.GROUP_CALL_NOTE).map(GroupCallNote::parse)
    private fun callSignals(box: String) = posted(box, ContentTypes.CALL_SIGNAL).map(CallSignal::parse)

    @Test
    fun switchingFamilyDuringAGroupCallTellsTheOldBox() {
        val model = modelA
        on { model.groupCalls.startGroupCall(group) }
        eventually("in the call") { model.state.value.inGroupCall }
        assertEquals(listOf(GroupCalls.KIND_STARTED), groupNotes("a").map { it.kind })
        assertTrue(groupNotes("b").isEmpty())

        on { phone.switchFamily(b.id) }
        assertEquals(b.id, on { phone.current.value.familyId })

        eventually("the old box was told") { groupNotes("a").size == 2 }
        assertEquals(GroupCalls.KIND_ENDED, groupNotes("a").last().kind)
        assertEquals(group.groupIdHex, Hex.encode(groupNotes("a").last().groupId))
        assertTrue("nothing was sent to the new family's box", groupNotes("b").isEmpty())
        assertFalse(model.state.value.inGroupCall)
        assertFalse(model.isInAnyCall)
    }

    @Test
    fun switchingFamilyWithNoCallSendsNoLeave() {
        assertEquals(a.id, modelA.familyId)
        on { phone.switchFamily(b.id) }
        assertEquals(b.id, on { phone.current.value.familyId })
        // Let any leave the switch might have started reach the boxes.
        on { Thread.sleep(300) }
        assertTrue(groupNotes("a").isEmpty())
        assertTrue(groupNotes("b").isEmpty())
        assertTrue(callSignals("a").isEmpty())
        assertTrue(callSignals("b").isEmpty())
    }

    @Test
    fun switchingFamilyDuringAOneToOneCallTellsTheOldBox() {
        val callId = "22".repeat(16)
        val print = "AA:".repeat(31) + "AA"
        val sdp = "v=0\\r\\nm=audio 9 UDP/TLS/RTP/SAVPF 111\\r\\na=fingerprint:sha-256 $print\\r\\n"
        signalsA.add("""{"call_id":"$callId","kind":"invite","from_member_pubkey":"${other.memberHex()}","from_device_pubkey":"${other.deviceHex()}","media_fingerprint":"$print","payload":"$sdp","created_at":${System.currentTimeMillis() / 1000}}""")
        val model = modelA
        on { phone.handleCallWake(callId, a.id) }
        eventually("it rings") { model.state.value.call.phase == CallPhase.INCOMING }

        on { phone.switchFamily(b.id) }
        assertEquals(b.id, on { phone.current.value.familyId })

        eventually("the old box was told") { callSignals("a").isNotEmpty() }
        assertEquals(listOf("decline"), callSignals("a").map { it.kind })
        assertTrue(callSignals("b").isEmpty())
        assertEquals(CallPhase.IDLE, model.state.value.call.phase)
    }
}
