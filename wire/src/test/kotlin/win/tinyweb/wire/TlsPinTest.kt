package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TlsPinTest {

    private val pinA = "a".repeat(64)
    private val pinB = "b".repeat(64)

    @Test fun normalizePinAcceptsLowerHex64() {
        assertEquals(pinA, NodeTlsPin.normalizePin(pinA))
        assertEquals(pinA, NodeTlsPin.normalizePin(pinA.uppercase()))
        assertEquals(pinA, NodeTlsPin.normalizePin("  $pinA  "))
        assertNull(NodeTlsPin.normalizePin("short"))
        assertNull(NodeTlsPin.normalizePin(null))
    }

    @Test fun resolvePinPrefersJsonThenObservedThenStored() {
        assertEquals(pinA, NodeTlsPin.resolvePin(null, pinA, pinA))
        assertEquals(pinA, NodeTlsPin.resolvePin(null, pinA, null))
        assertEquals(pinA, NodeTlsPin.resolvePin(pinA, null, null))
    }

    @Test fun resolvePinRejectsJsonObservedMismatch() {
        try {
            NodeTlsPin.resolvePin(null, pinA, pinB)
            error("expected TlsPinException")
        } catch (e: TlsPinException) {
            assertEquals(
                "The family box certificate in its reply does not match the certificate it presented.",
                e.message,
            )
        }
    }

    @Test fun resolvePinRejectsStoredObservedMismatch() {
        try {
            NodeTlsPin.resolvePin(pinA, pinB, null)
            error("expected TlsPinException")
        } catch (e: TlsPinException) {
            assertEquals(
                "This is not your family box. Its security certificate does not match what we saved.",
                e.message,
            )
        }
    }

    @Test fun humanErrorSurfacesPinMismatch() {
        val msg = HumanError.forThrowable(TlsPinException("This is not your family box. Its security certificate does not match what we saved."))
        assertEquals("This is not your family box. Its security certificate does not match what we saved.", msg)
    }
}