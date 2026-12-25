package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallSignalRow

/** K24: separable FCM wake logic — registration gate and wake decision. */
class PushWakeTest {

    private val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private val sdp = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\na=fingerprint:sha-256 $fp\r\n"
    private val now = 1_700_000_100L

    private fun invite(
        callId: String = "aa".repeat(16),
        createdAt: Long = now - 5,
        fingerprint: String = fp,
        payload: String = sdp,
        kind: String = "invite",
    ) = CallSignalRow(callId, kind, "bb".repeat(16), "cc".repeat(16), fingerprint, payload, createdAt)

    // ---- wake payload recognition ----

    @Test
    fun onlyCallWakeKindIsRecognised() {
        assertTrue(CallWake.isCallWake(mapOf("kind" to "call-wake")))
        assertFalse(CallWake.isCallWake(mapOf("kind" to "message")))
        assertFalse(CallWake.isCallWake(emptyMap()))
        assertFalse(CallWake.isCallWake(mapOf("kind" to "call-wake ")))
    }

    // ---- wake decision: invite found vs none ----

    @Test
    fun liveInviteRings() {
        val row = invite()
        assertEquals(CallWake.Decision.Ring(row), CallWake.decide(listOf(row), now, activeCallIdHex = null))
    }

    @Test
    fun noSignalsMeansNoVisibleWake() {
        assertEquals(CallWake.Decision.NoLiveInvite, CallWake.decide(emptyList(), now, activeCallIdHex = null))
    }

    @Test
    fun nonInviteSignalsNeverRing() {
        val rows = listOf(
            invite(kind = "accept"), invite(kind = "candidate"),
            invite(kind = "decline"), invite(kind = "end"),
        )
        assertEquals(CallWake.Decision.NoLiveInvite, CallWake.decide(rows, now, activeCallIdHex = null))
    }

    @Test
    fun aCallThisPhoneAlreadyFinishedNeverRingsAgain() {
        // This phone answered and hung up: its accept and end went to the
        // caller, so its own list still holds only the invite. A text that
        // wakes it seconds later must not ring that call again.
        val row = invite()
        assertEquals(
            CallWake.Decision.NoLiveInvite,
            CallWake.decide(listOf(row), now, activeCallIdHex = null, overCallIds = setOf(row.callIdHex)),
        )
        val other = invite(callId = "dd".repeat(16))
        assertEquals(
            CallWake.Decision.Ring(other),
            CallWake.decide(listOf(row, other), now, activeCallIdHex = null, overCallIds = setOf(row.callIdHex)),
        )
    }

    @Test
    fun theRegistryRemembersFinishedCallsForAWhile() {
        val id = "AB".repeat(16)
        ActiveCallRegistry.markOver(id, now)
        assertTrue(id.lowercase() in ActiveCallRegistry.overCalls(now + 60))
        assertFalse(id.lowercase() in ActiveCallRegistry.overCalls(now + 3_600))
        ActiveCallRegistry.markOver(id, now)
        ActiveCallRegistry.clear()
        assertTrue(ActiveCallRegistry.overCalls(now).isEmpty())
    }

    @Test
    fun staleInviteNeverRings() {
        // Past the 30 s ring window the invite counts as missed, not live.
        val stale = invite(createdAt = now - 31)
        assertEquals(CallWake.Decision.NoLiveInvite, CallWake.decide(listOf(stale), now, activeCallIdHex = null))
    }

    @Test
    fun inviteAtRingWindowEdgeStillRings() {
        val edge = invite(createdAt = now - 30)
        assertEquals(CallWake.Decision.Ring(edge), CallWake.decide(listOf(edge), now, activeCallIdHex = null))
    }

    @Test
    fun fingerprintMismatchNeverRings() {
        val bad = invite(fingerprint = "00:11:22")
        assertEquals(CallWake.Decision.NoLiveInvite, CallWake.decide(listOf(bad), now, activeCallIdHex = null))
        val emptyPayload = invite(payload = "")
        assertEquals(CallWake.Decision.NoLiveInvite, CallWake.decide(listOf(emptyPayload), now, activeCallIdHex = null))
    }

    @Test
    fun inviteTerminatedByLaterDeclineEndOrAcceptDoesNotRing() {
        val inv = invite(createdAt = now - 5)
        for (termKind in listOf("decline", "end", "accept")) {
            val term = invite(kind = termKind, createdAt = now - 2)
            assertEquals(
                "terminator=$termKind",
                CallWake.Decision.NoLiveInvite,
                CallWake.decide(listOf(inv, term), now, activeCallIdHex = null),
            )
        }
    }

    @Test
    fun terminatorForDifferentCallDoesNotSuppressLiveInvite() {
        val inv = invite(callId = "aa".repeat(16), createdAt = now - 5)
        val otherEnd = invite(callId = "dd".repeat(16), kind = "end", createdAt = now - 2)
        assertEquals(CallWake.Decision.Ring(inv), CallWake.decide(listOf(inv, otherEnd), now, activeCallIdHex = null))
    }

    @Test
    fun terminatorBeforeInviteDoesNotSuppressIt() {
        // An old end for a reused/earlier attempt must not kill a newer invite.
        val oldEnd = invite(kind = "end", createdAt = now - 20)
        val inv = invite(createdAt = now - 5)
        assertEquals(CallWake.Decision.Ring(inv), CallWake.decide(listOf(oldEnd, inv), now, activeCallIdHex = null))
    }

    @Test
    fun prefixedFingerprintInviteRingsOnWake() {
        val row = invite(fingerprint = "SHA-256 $fp")
        assertEquals(CallWake.Decision.Ring(row), CallWake.decide(listOf(row), now, activeCallIdHex = null))
    }

    @Test
    fun newestLiveInviteWins() {
        val older = invite(callId = "aa".repeat(16), createdAt = now - 20)
        val newer = invite(callId = "dd".repeat(16), createdAt = now - 2)
        assertEquals(CallWake.Decision.Ring(newer), CallWake.decide(listOf(older, newer), now, activeCallIdHex = null))
    }

    // ---- no-double-ring guard ----

    @Test
    fun sameCallAlreadyRingingDoesNotRingAgain() {
        val row = invite()
        assertEquals(
            CallWake.Decision.AlreadyHandling(row.callIdHex),
            CallWake.decide(listOf(row), now, activeCallIdHex = row.callIdHex),
        )
        // Case-insensitive: hex casing must not defeat the guard.
        assertEquals(
            CallWake.Decision.AlreadyHandling(row.callIdHex),
            CallWake.decide(listOf(row), now, activeCallIdHex = row.callIdHex.uppercase()),
        )
    }

    @Test
    fun differentCallWhileBusyDoesNotRing() {
        val row = invite(callId = "dd".repeat(16))
        val busy = "ee".repeat(16)
        assertEquals(
            CallWake.Decision.AlreadyHandling(busy),
            CallWake.decide(listOf(row), now, activeCallIdHex = busy),
        )
    }

    @Test
    fun blankActiveIdMeansIdle() {
        val row = invite()
        assertEquals(CallWake.Decision.Ring(row), CallWake.decide(listOf(row), now, activeCallIdHex = ""))
        assertEquals(CallWake.Decision.Ring(row), CallWake.decide(listOf(row), now, activeCallIdHex = null))
    }

    // ---- registration gate + log-safe prefix ----

    @Test
    fun registrationRequiresEnrollmentAndToken() {
        assertTrue(PushRegistrationLogic.shouldRegister(enrolled = true, token = "tok12345"))
        assertFalse(PushRegistrationLogic.shouldRegister(enrolled = false, token = "tok12345"))
        assertFalse(PushRegistrationLogic.shouldRegister(enrolled = true, token = null))
        assertFalse(PushRegistrationLogic.shouldRegister(enrolled = true, token = ""))
        assertFalse(PushRegistrationLogic.shouldRegister(enrolled = true, token = "   "))
    }

    @Test
    fun pushEnvironmentIsSandboxForDebugAndProductionForRelease() {
        assertEquals("sandbox", PushRegistrationLogic.pushEnvironment(isDebug = true))
        assertEquals("production", PushRegistrationLogic.pushEnvironment(isDebug = false))
    }

    @Test
    fun tokenPrefixIsFirstEightOnly() {
        assertEquals("abcd1234", PushRegistrationLogic.tokenPrefix("abcd1234efgh5678"))
        assertEquals("short", PushRegistrationLogic.tokenPrefix("short"))
        assertEquals("", PushRegistrationLogic.tokenPrefix(null))
        assertEquals("", PushRegistrationLogic.tokenPrefix(""))
    }
}
