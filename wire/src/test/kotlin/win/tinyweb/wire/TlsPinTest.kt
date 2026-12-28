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

    @Test fun resolvePinUntrustedLearnsPublishedOnlyAndKeepsEstablishedPin() {
        // resolvePin is the untrusted-handshake path: the published hash
        // wins over the presented leaf, and an unvetted leaf alone learns
        // nothing. An established pin stands either way.
        assertEquals(pinA, NodeTlsPin.resolvePin(null, pinB, pinA))
        assertNull(NodeTlsPin.resolvePin(null, pinA, null))
        assertEquals(pinA, NodeTlsPin.resolvePin(pinA, null, null))
        assertEquals(pinA, NodeTlsPin.resolvePin(pinA, pinA, null))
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

    @Test fun learnedSetupPinFromTrustedHandshakeLearnsPresentedLeaf() {
        assertEquals(pinB, NodeTlsPin.learnedSetupPin(pinB, pinA, systemTrustPassed = true))
        assertEquals(pinB, NodeTlsPin.learnedSetupPin(pinB, null, systemTrustPassed = true))
        // No leaf captured on a trusted route: the published hash still learns.
        assertEquals(pinA, NodeTlsPin.learnedSetupPin(null, pinA, systemTrustPassed = true))
    }

    @Test fun learnedSetupPinFromUntrustedHandshakeLearnsPublishedOnly() {
        assertEquals(pinA, NodeTlsPin.learnedSetupPin(pinB, pinA, systemTrustPassed = false))
        assertEquals(pinA, NodeTlsPin.learnedSetupPin(null, pinA, systemTrustPassed = false))
    }

    @Test fun learnedSetupPinUntrustedWithNoPublishedLearnsNothing() {
        assertNull(NodeTlsPin.learnedSetupPin(pinB, null, systemTrustPassed = false))
        assertNull(NodeTlsPin.learnedSetupPin(null, null, systemTrustPassed = false))
        assertNull(NodeTlsPin.learnedSetupPin("junk", null, systemTrustPassed = false))
    }

    @Test fun pinAfterTlsResponseAppliesSetupRuleOnFirstJoin() {
        // Trusted first join: the presented leaf is the setup pin.
        assertEquals(
            pinB,
            NodeTlsPin.pinAfterTlsResponse(null, pinB, null, systemTrustPassed = true),
        )
        // Untrusted first join: the published fingerprint, never the leaf.
        assertEquals(
            pinA,
            NodeTlsPin.pinAfterTlsResponse(null, pinB, pinA, systemTrustPassed = false),
        )
        // Untrusted with nothing published: no pin is saved.
        assertNull(NodeTlsPin.pinAfterTlsResponse(null, pinB, null, systemTrustPassed = false))
    }

    @Test fun requireLearnedSetupPinFailsPlainlyWhenNothingLearned() {
        assertEquals(pinA, NodeTlsPin.requireLearnedSetupPin(pinA))
        try {
            NodeTlsPin.requireLearnedSetupPin(null)
            error("expected TlsPinException")
        } catch (e: TlsPinException) {
            assertEquals(NodeTlsPin.NO_SETUP_PIN_MESSAGE, e.message)
        }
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

    @Test fun humanErrorSurfacesNoSetupPin() {
        val msg = HumanError.forThrowable(TlsPinException(NodeTlsPin.NO_SETUP_PIN_MESSAGE))
        assertEquals(NodeTlsPin.NO_SETUP_PIN_MESSAGE, msg)
    }

    @Test fun humanErrorSurfacesUnknownBox() {
        assertEquals(NodeTlsPin.UNKNOWN_BOX_MESSAGE, HumanError.forThrowable(TlsPinException(NodeTlsPin.UNKNOWN_BOX_MESSAGE)))
    }

    @Test fun humanErrorSurfacesPinMismatch() {
        val msg = HumanError.forThrowable(TlsPinException(NodeTlsPin.MISMATCH_PLAIN_MESSAGE))
        assertEquals(NodeTlsPin.MISMATCH_PLAIN_MESSAGE, msg)
    }
}