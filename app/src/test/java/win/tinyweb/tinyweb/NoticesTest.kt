package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.PushNotice
import win.tinyweb.wire.PushNotices

/** What a notice push shows: only what is new, never for the family on screen. */
class NoticesTest {

    private val seen = Notices.Seen(FamilyStateManifestTest.FakePrefs())
    private val box = mutableMapOf<String, List<PushNotice>?>()

    private fun notice(id: Long) = PushNotice(id, "The Finches", "New message from Kim")

    private fun check(onScreen: String? = null): List<Notices.Shown> =
        Notices.check(box.keys.toList(), onScreen, seen) { id, after ->
            box[id]?.let { all -> PushNotices(all.filter { it.id > (after ?: 0) }, all.maxOfOrNull { it.id } ?: 0) }
        }

    @Test
    fun aNoticeIsNotACall() {
        assertTrue(Notices.isNotice(mapOf("kind" to "notice")))
        assertFalse(Notices.isNotice(mapOf("kind" to "call-wake")))
        assertFalse(CallWake.isCallWake(mapOf("kind" to "notice")))
        assertFalse(Notices.isNotice(emptyMap()))
    }

    @Test
    fun eachIsShownOnce() {
        box["a"] = listOf(notice(1), notice(2))
        box["b"] = listOf(notice(1))
        assertEquals(
            listOf(Notices.Shown("a", notice(1)), Notices.Shown("a", notice(2)), Notices.Shown("b", notice(1))),
            check(),
        )
        assertEquals(emptyList<Notices.Shown>(), check())
        box["a"] = box["a"]!! + notice(3)
        assertEquals(listOf(Notices.Shown("a", notice(3))), check())
    }

    @Test
    fun theFamilyOnScreenShowsItsOwn() {
        box["a"] = listOf(notice(1))
        box["b"] = listOf(notice(4))
        assertEquals(listOf(Notices.Shown("b", notice(4))), check(onScreen = "a"))
        assertEquals("and is not told again later", emptyList<Notices.Shown>(), check())
    }

    @Test
    fun aBoxThatDoesNotAnswerIsAskedAgain() {
        box["a"] = null
        assertEquals(listOf(Notices.Shown(null, Notices.UNKNOWN)), check())
        assertEquals("its own screen says so", emptyList<Notices.Shown>(), check(onScreen = "a"))
        box["a"] = listOf(notice(1))
        assertEquals(listOf(Notices.Shown("a", notice(1))), check())
    }

    @Test
    fun oneFamilysNewsDoesNotHideAnotherWhoseBoxIsOff() {
        val unknown = Notices.Shown(null, Notices.UNKNOWN)
        box["a"] = null
        box["b"] = listOf(notice(4))
        assertEquals(listOf(Notices.Shown("b", notice(4)), unknown), check())
        assertEquals("nor does having B on screen", listOf(unknown), check(onScreen = "b"))
        assertEquals("A on screen shows its own", emptyList<Notices.Shown>(), check(onScreen = "a"))
    }
}
