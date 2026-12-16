package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeUrlGateTest {

    @Test
    fun persistedUrlWinsOverDraft() {
        assertEquals(
            "https://home.tinyweb.win/api",
            NodeUrlGate.resolvedBaseUrl("https://home.tinyweb.win/api", "https://other.test/api"),
        )
    }

    @Test
    fun draftUsedWhenPersistedBlank() {
        assertEquals(
            "https://box.test/api",
            NodeUrlGate.resolvedBaseUrl("", "https://box.test/api"),
        )
    }

    @Test
    fun blankReturnsAbsentWithoutDevFallback() {
        assertNull(NodeUrlGate.resolvedBaseUrl("", ""))
        assertNull(NodeUrlGate.resolvedBaseUrl("  ", "  "))
    }

    @Test
    fun missingUrlMapsToPlainMessage() {
        assertEquals(NodeUrlGate.MISSING_MESSAGE, HumanError.forThrowable(NodeUrlMissingException()))
    }
}