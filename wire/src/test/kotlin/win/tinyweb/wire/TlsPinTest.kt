package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun resolvePinPrefersJsonThenObservedThenStoredWhenPinFallback() {
        assertEquals(pinA, NodeTlsPin.resolvePin(null, pinA, pinA))
        assertEquals(pinA, NodeTlsPin.resolvePin(null, pinA, null))
        assertEquals(pinA, NodeTlsPin.resolvePin(pinA, null, null))
    }

    @Test fun verifiedRotationOnPublicRouteTracksObservedPin() {
        // System-trusted rotation: the observed leaf replaces the stale pin.
        assertEquals(
            pinB,
            NodeTlsPin.pinAfterTlsResponse(pinA, pinB, pinB, systemTrustPassed = true),
        )
        assertEquals(
            pinB,
            NodeTlsPin.pinAfterTlsResponse(null, pinB, pinA, systemTrustPassed = true),
        )
    }

    @Test fun verifiedRotationPinOnlyTracksSystemVerifiedChange() {
        assertEquals(pinB, NodeTlsPin.verifiedRotationPin(pinA, pinB, systemTrustPassed = true))
        assertEquals(pinB, NodeTlsPin.verifiedRotationPin(null, pinB, systemTrustPassed = true))
        assertNull(NodeTlsPin.verifiedRotationPin(pinA, pinA, systemTrustPassed = true))
        assertNull(NodeTlsPin.verifiedRotationPin(pinA, null, systemTrustPassed = true))
        assertNull(NodeTlsPin.verifiedRotationPin(pinA, "junk", systemTrustPassed = true))
        // Unverified mismatch never yields a candidate (never fail open).
        assertNull(NodeTlsPin.verifiedRotationPin(pinA, pinB, systemTrustPassed = false))
        assertNull(NodeTlsPin.verifiedRotationPin(null, pinB, systemTrustPassed = false))
    }

    @Test fun replyPinNeverReplacesStoredPinOnPublicRoute() {
        // Observed leaf absent: the published reply pin alone changes nothing.
        assertEquals(
            pinA,
            NodeTlsPin.pinAfterTlsResponse(pinA, null, pinB, systemTrustPassed = true),
        )
        // Observed leaf present: it, not the reply pin, is the stored pin.
        assertEquals(
            pinB,
            NodeTlsPin.pinAfterTlsResponse(pinA, pinB, pinA, systemTrustPassed = true),
        )
    }

    @Test fun resolvePinRejectsStoredObservedMismatchOnDirectRoute() {
        try {
            NodeTlsPin.resolvePin(pinA, pinB, null)
            error("expected TlsPinException")
        } catch (e: TlsPinException) {
            assertEquals(NodeTlsPin.MISMATCH_PLAIN_MESSAGE, e.message)
        }
    }

    @Test fun hostedTrustAcceptsPublicCertDespiteConflictingStoredPin() {
        assertEquals(
            NodeTlsPin.PinDecision.ACCEPT,
            NodeTlsPin.evaluatePin(
                "home.tinyweb.win", "home.tinyweb.win", pinA, pinB, systemTrustPassed = true,
            ),
        )
    }

    @Test fun selfSignedPinFallbackAcceptsMatchingAndRejectsWrongPin() {
        assertEquals(
            NodeTlsPin.PinDecision.ACCEPT,
            NodeTlsPin.evaluatePin(
                "box.example.test", "box.example.test", pinA, pinA, systemTrustPassed = false,
            ),
        )
        assertEquals(
            NodeTlsPin.PinDecision.REJECT_MISMATCH,
            NodeTlsPin.evaluatePin(
                "box.example.test", "box.example.test", pinA, pinB, systemTrustPassed = false,
            ),
        )
    }

    @Test fun learnedSetupPinPrefersPresentedOverPublished() {
        assertEquals(pinB, NodeTlsPin.learnedSetupPin(pinB, pinA))
        assertEquals(pinA, NodeTlsPin.learnedSetupPin(null, pinA))
        assertNull(NodeTlsPin.learnedSetupPin(null, null))
    }

    @Test fun pinAfterReplyNeverCreatesOrReplacesPin() {
        assertNull(NodeTlsPin.pinAfterReply(null, pinA))
        assertEquals(pinB, NodeTlsPin.pinAfterReply(pinB, pinA))
    }

    @Test fun trustWordingNeverBlamesSetupCodeOrUser() {
        val msg = NodeTlsPin.MISMATCH_PLAIN_MESSAGE.lowercase()
        assertFalse(msg.contains("scanned"))
        assertFalse(msg.contains("setup code"))
        assertTrue(NodeTlsPin.MISMATCH_PLAIN_MESSAGE.contains("does not match this family's box"))
    }

    @Test fun humanErrorSurfacesPinMismatch() {
        val msg = HumanError.forThrowable(TlsPinException(NodeTlsPin.MISMATCH_PLAIN_MESSAGE))
        assertEquals(NodeTlsPin.MISMATCH_PLAIN_MESSAGE, msg)
    }
}