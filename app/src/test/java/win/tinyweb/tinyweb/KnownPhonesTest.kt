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
    fun theNoticeNamesThem() {
        assertNull(KnownPhones.notice(emptyList()))
        assertEquals("Mom has a new phone in this family. If you didn't expect that, ask them.", KnownPhones.notice(listOf("Mom")))
        assertEquals("Mom, Bob and Kid have new phones in this family. If you didn't expect that, ask them.", KnownPhones.notice(listOf("Mom", "Bob", "Kid")))
    }

    @Test
    fun forgettingAFamilyForgetsItsPhones() {
        val manifest = listOf("src/main/java/win/tinyweb/tinyweb/FamilyStateManifest.kt", "app/src/main/java/win/tinyweb/tinyweb/FamilyStateManifest.kt")
            .map(::File).first { it.isFile }.readText()
        assertTrue(manifest.substringAfter("fun eraseFamilyDurableState").substringBefore("\n    fun ").contains("knownPhonesKey("))
        assertTrue(manifest.substringAfter("fun clearAllDurableState").contains("KNOWN_PHONES_PREFS"))
    }
}
