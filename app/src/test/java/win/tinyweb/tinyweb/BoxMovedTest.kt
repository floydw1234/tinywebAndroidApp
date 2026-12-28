package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import win.tinyweb.wire.BoxPlaces
import win.tinyweb.wire.BoxRoutes
import win.tinyweb.wire.Identity

/** A family's box at a new address: the same people, keys and neighborhoods, nobody joining again. */
class BoxMovedTest {
    private val pin = "ab".repeat(32)
    private val family = Family(
        Identity.generate("Pat").copy(enrolled = true, nodeBaseUrl = "https://old.example"),
        null, tlsCertSha256 = "cd".repeat(32), householdName = "The Pats",
        neighborhoods = listOf(NeighborhoodMembership("https://old.example/d/oak", "Oak Street", mutableMapOf("room" to 7L))),
    )

    @Test fun onlyWhereTheBoxIsChanges() {
        val moved = family.movedTo("https://new.example", pin)
        assertEquals("https://new.example", moved.identity.nodeBaseUrl)
        assertEquals(pin, moved.tlsCertSha256)
        assertEquals(listOf("https://new.example/d/oak"), moved.neighborhoods.map { it.hoodBaseUrl })
        assertEquals(
            family,
            moved.copy(identity = family.identity, tlsCertSha256 = family.tlsCertSha256, neighborhoods = family.neighborhoods),
        )
        assertEquals(mapOf("room" to 7L), moved.neighborhoods[0].lastEntered.toMap())
        FamilyLineCodec.encode(moved).let { assertEquals(it, FamilyLineCodec.encode(FamilyLineCodec.decode(it))) }
    }

    @Test fun aFamilyThatIsAGuestOnTheBoxKeepsItsPlaceThere() {
        val guest = family.copy(identity = family.identity.copy(nodeBaseUrl = "https://old.example/d/cousins"))
        assertEquals("https://new.example/d/cousins", guest.movedTo("https://new.example", pin).identity.nodeBaseUrl)
    }

    @Test fun whatABoxSaidIsStillKnownAfterTheAppStartsAgain() {
        val prefs = FamilyStateManifestTest.FakePrefs()
        val app = object : android.app.Application() {
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        val said = BoxPlaces("11".repeat(32), "https://old.example", "https://tinyweb-111111111111.local:8000", pin, 5)
        val before = BoxRoutes()
        BoxMemory.open(app, before)
        before.keeper!!.learned("https://old.example", said)
        val after = BoxRoutes()
        BoxMemory.open(app, after)
        assertEquals(said, after.placesOf("https://old.example/d/oak"))
        BoxMemory.keepOnly(app, emptyList())
        assertNull(BoxRoutes().also { BoxMemory.open(app, it) }.placesOf("https://old.example"))
    }
}
