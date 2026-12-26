package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinWordBoxesTest {
    private val empty = listOf("", "", "")

    @Test
    fun typingAWordStaysInItsBoxWithoutCapitals() {
        val r = JoinWordBoxes.type(empty, 0, "Appl")
        assertEquals(listOf("appl", "", ""), r.words)
        assertNull(r.moveTo)
    }

    @Test
    fun aSpaceOrACommaMovesToTheNextBox() {
        assertEquals(JoinWordBoxes.Typed(listOf("apple", "", ""), 1), JoinWordBoxes.type(listOf("apple", "", ""), 0, "apple "))
        assertEquals(JoinWordBoxes.Typed(listOf("apple", "pear", ""), 2), JoinWordBoxes.type(listOf("apple", "pear", ""), 1, "pear,"))
        // On the third box it stays.
        assertEquals(JoinWordBoxes.Typed(listOf("apple", "pear", "zoo"), null), JoinWordBoxes.type(listOf("apple", "pear", "zoo"), 2, "zoo "))
        // A space in an empty box does nothing.
        assertEquals(JoinWordBoxes.Typed(empty, null), JoinWordBoxes.type(empty, 0, " "))
    }

    @Test
    fun threeWordsInOneBoxSpreadOverTheThree() {
        assertEquals(JoinWordBoxes.Typed(listOf("apple", "pear", "zoo"), 2), JoinWordBoxes.type(empty, 0, "Apple, Pear  ZOO"))
        assertEquals(JoinWordBoxes.Typed(listOf("apple", "pear", "zoo"), 2), JoinWordBoxes.type(listOf("apple", "", ""), 1, "pear zoo"))
        // More than fit: the rest is dropped.
        assertEquals(listOf("a", "b", "c"), JoinWordBoxes.type(empty, 0, "a b c d").words)
    }

    @Test
    fun backspaceInAnEmptyBoxGoesBackOne() {
        assertEquals(0, JoinWordBoxes.backFrom(listOf("apple", "", ""), 1))
        assertNull(JoinWordBoxes.backFrom(listOf("apple", "pe", ""), 1))
        assertNull(JoinWordBoxes.backFrom(empty, 0))
    }

    @Test
    fun joinIsOnOnlyWithThreeWords() {
        assertFalse(JoinWordBoxes.complete(listOf("apple", "pear", "")))
        assertTrue(JoinWordBoxes.complete(listOf("apple", "pear", "zoo")))
        assertEquals("apple pear zoo", JoinWordBoxes.joined(listOf("apple", "pear ", "zoo")))
    }
}
