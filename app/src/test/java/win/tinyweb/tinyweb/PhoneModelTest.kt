package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File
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
        } else null
    }

    @After fun stop() { holdA?.countDown(); server.stop() }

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
        modelA.loadLocations()
        eventually("A asked") { server.asked.contains("GET /a/locations") }

        phone.switchFamily(b.id)
        val modelB = phone.current.value
        modelB.loadLocations()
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
        modelA.loadLocations()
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
        phone.current.value.setLocationMode(LocationModes.OFF)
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
        phone.current.value.abandonJoin()
        assertEquals(a.id, phone.current.value.familyId)
        assertEquals(Screen.HOUSE, phone.current.value.state.value.screen)
        assertEquals(listOf(a.id), saved.families.map { it.id })

        // An enrolled family is never dropped by it.
        phone.current.value.abandonJoin()
        assertNotNull(phone.family(a.id))

        val only = Saved(listOf(pending))
        val fresh = PhoneModel(app, only, Dispatchers.Unconfined)
        fresh.current.value.abandonJoin()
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
}
