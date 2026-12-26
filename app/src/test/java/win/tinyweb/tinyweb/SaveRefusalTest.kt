package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File

/**
 * Dec 26: one value the saved-families line can't hold used to stay in
 * memory and get every later save refused until the app restarted. Now a
 * change that can't be saved is refused before it is kept, and a record that
 * can't be saved never stops the others.
 */
class SaveRefusalTest {

    /** Refuses what the real store refuses: it encodes every record. */
    private class Saved(var families: List<Family>) : FamilyStorage {
        var saves = 0
        override fun loadAll(): List<Family> = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) {
            families.forEach { FamilyLineCodec.encode(it) }
            this.families = families; saves++
        }
        override fun clear() { families = emptyList() }
    }

    private val server = LocalBox { null }
    @After fun stop() { ActiveCallRegistry.clear(); server.stop() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) =
            prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "save-refusal-test")
    }
    private fun family(name: String, box: String) = Family(
        Identity.generate(name).copy(enrolled = true, nodeBaseUrl = "${server.url}/$box"), null,
    )
    private val a = family("Ay", "a")
    private val b = family("Bee", "b")

    @Test
    fun aChangeThatCantBeSavedIsRefusedAndLaterChangesStillSave() {
        val saved = Saved(listOf(a, b))
        val phone = PhoneModel(app, saved, Dispatchers.Unconfined)
        // A map key the line can't hold, set in place as controllers do.
        phone.updateFamily(a.id) { it.lastEntered["bad|key"] = 1L; it }
        assertFalse("refused change is not kept in memory", phone.family(a.id)!!.lastEntered.containsKey("bad|key"))
        assertFalse("nor on disk", saved.families.first { it.id == a.id }.lastEntered.containsKey("bad|key"))
        assertEquals(STORE_CHANGE_REFUSED_MESSAGE, phone.current.value.state.value.error)
        // Every later change saves.
        phone.updateFamily(a.id) { it.copy(householdName = "The Ays") }
        phone.updateFamily(b.id) { it.copy(householdName = "The Bees") }
        assertEquals("The Ays", saved.families.first { it.id == a.id }.householdName)
        assertEquals("The Bees", saved.families.first { it.id == b.id }.householdName)
    }

    @Test
    fun aRefusedInPlaceChangeLeavesTheRecordUntouched() {
        val saved = Saved(listOf(a))
        val phone = PhoneModel(app, saved, Dispatchers.Unconfined)
        phone.updateFamily(a.id) { it.lastEntered["room"] = 5L; it }
        val before = phone.family(a.id)!!
        phone.updateFamily(a.id) { it.lastEntered["room"] = 9L; it.ownTexts["bad=key"] = "x"; it }
        assertEquals(5L, phone.family(a.id)!!.lastEntered["room"])
        assertEquals(5L, before.lastEntered["room"])
        assertTrue(phone.family(a.id)!!.ownTexts.isEmpty())
        assertEquals(5L, saved.families.single().lastEntered["room"])
    }

    @Test
    fun aRecordThatCantBeSavedDoesNotStopTheOthers() = runBlocking {
        val saved = Saved(listOf(a))
        val phone = PhoneModel(app, saved, Dispatchers.Unconfined)
        // A family added with a name the line can't hold (names are checked
        // where they are typed; this is the case that slips past).
        val odd = family("Odd|Name", "b")
        phone.addFamily(odd)
        assertTrue("kept for this session", phone.family(odd.id) != null)
        assertNull("never written", saved.families.firstOrNull { it.id == odd.id })
        phone.updateFamily(a.id) { it.copy(householdName = "Still saves") }
        assertEquals("Still saves", saved.families.first { it.id == a.id }.householdName)
    }

    @Test
    fun boxTextWithSeparatorsSavesAndPlainTextIsWrittenAsBefore() {
        val weird = "code|with\nbreak"
        val f = a.copy(pairingCode = weird, pairingCertHex = "ab|cd", parentInviteId = "inv\r1|2",
            identity = a.identity.copy(nodeBaseUrl = "https://box.test/a|b"))
        val back = FamilyLineCodec.decode(FamilyLineCodec.encode(f))
        assertEquals(weird, back.pairingCode)
        assertEquals("ab|cd", back.pairingCertHex)
        assertEquals("inv\r1|2", back.parentInviteId)
        assertEquals("https://box.test/a|b", back.identity.nodeBaseUrl)
        // Plain values are written exactly as before, so an older app reads them.
        val plain = a.copy(pairingCode = "CODE", parentInviteId = "inv-1")
        val fields = FamilyLineCodec.encode(plain).split("|")
        assertEquals("CODE", fields[11]); assertEquals("inv-1", fields[20]); assertEquals(a.identity.nodeBaseUrl, fields[7])
        // Text that itself starts with b64: still comes back as it was.
        assertEquals("b64:x", FamilyLineCodec.decode(FamilyLineCodec.encode(a.copy(pairingCode = "b64:x"))).pairingCode)
    }
}
