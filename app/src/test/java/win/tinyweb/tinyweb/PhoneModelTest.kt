package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.Identity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/**
 * One model per family under one phone (iOS `PhoneModelTests`): real
 * models, real wire client, and a local server standing in for two boxes
 * at `/a` and `/b`.
 */
class PhoneModelTest {

    private class Saved(var families: List<Family>, var active: Int = 0) : FamilyStorage {
        var unreadable = false
        override fun loadAll(): List<Family> = if (unreadable) throw FamilyStoreOpenException() else families
        override fun activeIndex() = active
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families; this.active = active }
        override fun clear() { families = emptyList(); active = 0; unreadable = false }
    }

    /** While set, box A's answer to `/locations` waits for it. */
    @Volatile private var holdA: CountDownLatch? = null
    private val server = LocalBox { path ->
        val box = path.substring(1, 2)
        if (path.endsWith("/locations")) {
            if (box == "a") holdA?.await()
            """{"locations":[{"member_pubkey":"$box","latitude":1.0,"longitude":2.0,"accuracy":3.0,"updated_at":4}],"count":1}"""
        } else if (path == "/b/calls/signals") """{"signals":[${signalsB.joinToString(",")}]}"""
        else if (path.endsWith("/calls/signals")) """{"signals":[]}"""
        else null
    }

    private val signalsB = CopyOnWriteArrayList<String>()
    private val callId = "22".repeat(16)
    private fun signalB(kind: String) {
        val print = "AA:".repeat(31) + "AA"
        val sdp = "v=0\\r\\nm=audio 9 UDP/TLS/RTP/SAVPF 111\\r\\na=fingerprint:sha-256 $print\\r\\n"
        val invite = kind == "invite"
        signalsB.add("""{"call_id":"$callId","kind":"$kind","from_member_pubkey":"${"bb".repeat(32)}","from_device_pubkey":"${"cc".repeat(32)}","media_fingerprint":"${if (invite) print else ""}","payload":"${if (invite) sdp else ""}","created_at":${System.currentTimeMillis() / 1000}}""")
    }

    @After fun stop() { holdA?.countDown(); ActiveCallRegistry.clear(); server.stop() }

    private fun family(name: String, box: String, enrolled: Boolean = true) = Family(
        Identity.generate(name).copy(enrolled = enrolled, nodeBaseUrl = "${server.url}/$box"),
        null, pairingCode = if (enrolled) null else "CODE",
    )

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) =
            prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "phone-model-test")
    }
    private val a = family("Ay", "a")
    private val b = family("Bee", "b")
    private val saved = Saved(listOf(a, b))
    private fun phone() = PhoneModel(app, saved, Dispatchers.Unconfined)

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun lateAnswerLandsInTheFamilyThatAsked() {
        val phone = phone()
        val modelA = phone.current.value
        holdA = CountDownLatch(1)
        modelA.location.loadLocations()
        eventually("A asked") { server.asked.contains("GET /a/locations") }

        phone.switchFamily(b.id)
        val modelB = phone.current.value
        modelB.location.loadLocations()
        eventually("B loaded") { modelB.state.value.locations.isNotEmpty() }
        holdA!!.countDown()
        eventually("A loaded") { modelA.state.value.locations.isNotEmpty() }

        assertEquals(listOf("a"), modelA.state.value.locations.map { it.memberHex })
        assertEquals(listOf("b"), modelB.state.value.locations.map { it.memberHex })
    }

    @Test
    fun switchingBackFindsTheSameModelWithWhatItHadLoaded() {
        val phone = phone()
        val modelA = phone.current.value
        modelA.location.loadLocations()
        eventually("A loaded") { modelA.state.value.locations.isNotEmpty() }
        phone.switchFamily(b.id)
        assertNotSame(modelA, phone.current.value)
        assertEquals(b.id, phone.current.value.state.value.identity?.memberHex())
        assertEquals(1, saved.active)
        phone.switchFamily(a.id)
        assertSame(modelA, phone.current.value)
        assertEquals(listOf("a"), modelA.state.value.locations.map { it.memberHex })
    }

    /** The choice used to be written to whichever family was active when the box had answered. */
    @Test
    fun turningLocationOffThenSwitchingChangesOnlyThatFamily() {
        saved.families = listOf(a.copy(locationMode = LocationModes.ALWAYS), b.copy(locationMode = LocationModes.ALWAYS))
        val phone = phone()
        phone.current.value.location.setLocationMode(LocationModes.OFF)
        phone.switchFamily(b.id)
        eventually("A is off") { phone.family(a.id)?.locationMode == LocationModes.OFF }
        assertEquals(LocationModes.ALWAYS, phone.family(b.id)?.locationMode)
        assertEquals(LocationModes.ALWAYS, saved.families.first { it.id == b.id }.locationMode)
    }

    @Test
    fun forgottenFamilyStaysForgotten() {
        val phone = phone()
        phone.forgetFamily(a.id)
        assertEquals(b.id, phone.current.value.familyId)
        phone.updateFamily(a.id) { it.copy(householdName = "Back") }
        phone.persist()
        assertNull(phone.family(a.id))
        assertEquals(listOf(b.id), saved.families.map { it.id })
    }

    @Test
    fun forgettingAFamilyThatIsNotOnScreenLeavesTheScreenAlone() {
        val phone = phone()
        val modelA = phone.current.value
        modelA.openSettings()
        phone.forgetFamily(b.id)
        assertSame(modelA, phone.current.value)
        assertEquals(Screen.SETTINGS, modelA.state.value.screen)
        assertEquals(listOf(a.id), modelA.state.value.families.map { it.id })
    }

    @Test
    fun addedFamilyGetsItsOwnModelAndTheOtherKeepsItsOwn() = runBlocking {
        saved.families = listOf(a)
        val phone = phone()
        val modelA = phone.current.value
        phone.addFamily(b, notice = "hello")
        assertEquals(b.id, phone.current.value.familyId)
        assertEquals("hello", phone.current.value.state.value.notice)
        assertEquals(1, phone.current.value.state.value.activeFamily)
        assertEquals(a.id, modelA.state.value.identity?.memberHex())
        assertEquals(listOf(a.id, b.id), saved.families.map { it.id })
    }

    @Test
    fun abandoningAPendingJoinGoesBackToAnEnrolledFamilyOrTheStart() {
        val pending = family("Joiner", "b", enrolled = false)
        saved.families = listOf(a, pending); saved.active = 1
        val phone = phone()
        assertEquals(Screen.PENDING, phone.current.value.state.value.screen)
        assertEquals("CODE", phone.current.value.state.value.pairingCode)
        phone.current.value.joining.abandonJoin()
        assertEquals(a.id, phone.current.value.familyId)
        assertEquals(Screen.CHATS, phone.current.value.state.value.screen)
        assertEquals(listOf(a.id), saved.families.map { it.id })

        // An enrolled family is never dropped by it.
        phone.current.value.joining.abandonJoin()
        assertNotNull(phone.family(a.id))

        val only = Saved(listOf(pending))
        val fresh = PhoneModel(app, only, Dispatchers.Unconfined)
        fresh.current.value.joining.abandonJoin()
        assertNull(fresh.current.value.familyId)
        assertEquals(Screen.FIRST_RUN, fresh.current.value.state.value.screen)
        assertTrue(only.families.isEmpty())
    }

    @Test
    fun unreadableStoreBlocksEveryFamilyAndRetryRestoresThem() {
        val phone = phone()
        val modelA = phone.current.value
        saved.unreadable = true
        phone.persist()
        assertNotSame(modelA, phone.current.value)
        assertNotNull(phone.current.value.state.value.storeFatalMessage)
        phone.retryStoreOpen()
        assertNotNull(phone.current.value.state.value.storeFatalMessage)
        saved.unreadable = false
        phone.current.value.retryStoreOpen()
        assertNull(phone.current.value.state.value.storeFatalMessage)
        assertEquals(a.id, phone.current.value.familyId)
        assertEquals(listOf(a.id, b.id), saved.families.map { it.id })
    }

    @Test
    fun resetLeavesTheStartGate() {
        val phone = phone()
        phone.current.value.resetAll()
        assertNull(phone.current.value.familyId)
        assertEquals(Screen.FIRST_RUN, phone.current.value.state.value.screen)
        assertTrue(saved.families.isEmpty())
    }

    private fun ringingInB(): Pair<PhoneModel, AppViewModel> {
        signalB("invite")
        val phone = phone()
        phone.handleCallWake(callId, b.id)
        eventually("B rings") { phone.callModel.value?.state?.value?.call?.phase == CallPhase.INCOMING }
        return phone to phone.callModel.value!!
    }

    /** It used to ask the on-screen family's box, find nothing, and show nothing. */
    @Test
    fun callToAFamilyThatIsNotOnScreenRingsInThatFamily() {
        val (phone, calling) = ringingInB()
        assertEquals(b.id, calling.familyId)
        assertEquals(a.id, phone.current.value.familyId)
        assertEquals(CallPhase.IDLE, phone.current.value.state.value.call.phase)
        assertTrue(phone.hasCall(outside = phone.current.value))
        assertEquals(CallPhase.INCOMING, runBlocking { phone.shownCall.first() }.phase)

        calling.calls.declineCall()
        eventually("the decline reached B's box") { server.asked.any { it.startsWith("POST /b/") } }
        assertNull(phone.callModel.value)
        assertEquals(CallPhase.IDLE, runBlocking { phone.shownCall.first() }.phase)
        assertTrue(server.asked.none { it.startsWith("POST /a/") })
        assertNull(ActiveCallRegistry.activeCall(0))
    }

    @Test
    fun callerHangingUpEndsTheRingInAFamilyThatIsNotOnScreen() {
        val (phone, calling) = ringingInB()
        signalB("end")
        eventually("the ring ended") { phone.callModel.value == null }
        assertEquals(CallPhase.IDLE, calling.state.value.call.phase)
    }

    @Test
    fun forgettingTheFamilyThatIsRingingEndsItsCall() {
        val (phone, _) = ringingInB()
        phone.forgetFamily(b.id)
        eventually("the ring ended") { phone.callModel.value == null }
        assertEquals(a.id, phone.current.value.familyId)
    }

    /** The call screen waits for this answer, then closes: it must end, with no call showing. */
    @Test
    fun openingACallThatIsAlreadyOverEndsWithNoCall() {
        signalB("invite")
        signalB("end")
        val phone = phone()
        runBlocking { phone.handleCallWake(callId, b.id)!!.join() }
        assertEquals(CallPhase.IDLE, runBlocking { phone.shownCall.first() }.phase)
        assertNull(phone.callModel.value)
        assertNull("nothing to ask", phone.handleCallWake(null, b.id))
    }

    @Test
    fun theAppIsOnScreenWhileAnyOfItsScreensIs() {
        val phone = phone()
        assertFalse(phone.isOnScreen)
        phone.screenShown()
        phone.screenShown()
        phone.screenHidden()
        assertTrue(phone.isOnScreen)
        phone.screenHidden()
        assertFalse(phone.isOnScreen)
    }

    @Test
    fun wakeForAForgottenFamilyShowsNothing() {
        val phone = phone()
        phone.forgetFamily(b.id)
        ActiveCallRegistry.markRinging(callId, 100)
        phone.handleCallWake(callId, b.id)
        assertNull(phone.callModel.value)
        assertNull(ActiveCallRegistry.activeCall(100))
    }
}
