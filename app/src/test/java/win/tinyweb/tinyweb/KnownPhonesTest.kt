package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KnownPhonesTest {
    private val saved = mutableMapOf<String, Set<String>>()
    private val phones = KnownPhones(object : KnownPhones.Store {
        override fun read(familyId: String) = saved[familyId].orEmpty()
        override fun write(familyId: String, phones: Set<String>) { saved[familyId] = phones }
    })

    @Test
    fun aSecondPhoneOfSomeoneKnownIsNoticedOnce() {
        val first = listOf("mom" to "m1", "bob" to "b1")
        assertEquals("the first look learns quietly", emptyList<String>(), phones.newPhonesOf("fam", first))
        assertEquals(emptyList<String>(), phones.newPhonesOf("fam", first.map { (m, d) -> m.uppercase() to d.uppercase() }))
        assertEquals(listOf("mom"), phones.newPhonesOf("fam", first + ("mom" to "m2")))
        assertEquals("said once", emptyList<String>(), phones.newPhonesOf("fam", first + ("mom" to "m2")))
        assertEquals("a new member is no surprise", emptyList<String>(), phones.newPhonesOf("fam", first + ("kid" to "k1")))
        assertEquals("a phone that left and came back is known", emptyList<String>(), phones.newPhonesOf("fam", listOf("mom" to "m1")))
        assertEquals("each family learns its own", emptyList<String>(), phones.newPhonesOf("other", listOf("mom" to "m3")))
    }

    @Test
    fun aSecondPhoneOfMineIsNoticedToo() {
        assertEquals(emptyList<String>(), phones.newPhonesOf("fam", listOf("mom" to "m1"), me = "ME"))
        assertEquals(listOf("me"), phones.newPhonesOf("fam", listOf("mom" to "m1", "me" to "x"), me = "ME"))
    }

    @Test
    fun aNewPersonInAChatIsNoticedOnceAndPerChat() {
        assertEquals("the first look learns quietly", emptyList<String>(), phones.newPeopleIn("fam", "G", listOf("mom", "mom", "bob"), "me"))
        assertEquals("knowing people is not knowing their phones", emptyList<String>(), phones.newPhonesOf("fam", listOf("mom" to "m1")))
        assertEquals(listOf("kid"), phones.newPeopleIn("fam", "g", listOf("MOM", "kid", "me"), "me"))
        assertEquals("said once", emptyList<String>(), phones.newPeopleIn("fam", "g", listOf("mom", "kid"), "me"))
        assertEquals("another chat learns its own", emptyList<String>(), phones.newPeopleIn("fam", "h", listOf("kid", "new"), "me"))
        assertEquals("another family too", emptyList<String>(), phones.newPeopleIn("other", "g", listOf("new"), "me"))
    }

    @Test
    fun everythingNewIsSaidInWords() {
        val name = { hex: String -> mapOf("mom" to "Mom", "leo" to "Leo", "bob" to "Bob")[hex] ?: "Someone new" }
        assertNull(KnownPhones.notice(emptyList(), emptyList(), emptyList(), "ME", name))
        assertEquals(
            "The family box listed a phone for Bob that they never approved. It did not get this chat's key. Tell whoever runs the box. " +
                "A new phone of yours can read this chat. If you didn't add one, have the founder revoke it. " +
                "Mom has a new phone in this family. If you didn't expect that, ask them. " +
                "Leo and Someone new can now read this chat. If you don't know them, ask the founder.",
            KnownPhones.notice(listOf("mom", "me", "leo"), listOf("leo", "zz"), listOf("bob"), "ME", name),
        )
    }

    @Test
    fun theNoticeNamesThem() {
        assertNull(KnownPhones.notice(emptyList()))
        assertEquals("Mom has a new phone in this family. If you didn't expect that, ask them.", KnownPhones.notice(listOf("Mom")))
        assertEquals("Mom, Bob and Kid have new phones in this family. If you didn't expect that, ask them.", KnownPhones.notice(listOf("Mom", "Bob", "Kid")))
    }

    @Test
    fun forgettingAFamilyForgetsItsPhones() {
        val manifest = listOf("src/main/java/win/tinyweb/tinyweb/FamilyStateManifest.kt", "app/src/main/java/win/tinyweb/tinyweb/FamilyStateManifest.kt")
            .map(::File).first { it.isFile }.readText()
        assertTrue(manifest.substringAfter("fun eraseFamilyDurableState").substringBefore("\n    fun ").let { it.contains("knownPhonesKey(") && it.contains("boxVouchesKey(") })
        assertTrue(manifest.substringAfter("fun clearAllDurableState").contains("KNOWN_PHONES_PREFS"))
    }
}
