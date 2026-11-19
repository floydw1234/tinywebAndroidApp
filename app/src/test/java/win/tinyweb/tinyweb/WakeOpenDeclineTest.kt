package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.CallSignalRow
import win.tinyweb.wire.CallSnapshot
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.Hex

/**
 * K31 regression: tapping the wake notification must never decline the
 * ringing call. Before the fix, [AppViewModel.handleCallWake] replayed
 * the box's full signal history into the call state machine; an
 * earlier invite claimed the machine and the live invite was then
 * busy-declined, hanging up the caller in the same second as the tap.
 * The wake-open path now feeds only the tapped call's own live invite
 * (plus its candidates) via [CallWake.wakeOpenRows].
 */
class WakeOpenDeclineTest {

    private val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private val sdp = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=fingerprint:sha-256 $fp\r\n"
    private val now = 1_700_000_100L
    private val peerMember = "bb".repeat(32)
    private val peerDevice = "cc".repeat(32)

    private val staleCall = "33".repeat(16)
    private val earlierCall = "11".repeat(16)
    private val liveCall = "22".repeat(16)

    private fun row(
        callId: String,
        kind: String,
        createdAt: Long,
        fingerprint: String = if (kind == "invite") fp else "",
        payload: String = if (kind == "invite") sdp else "",
    ) = CallSignalRow(callId, kind, peerMember, peerDevice, fingerprint, payload, createdAt)

    /** History like the incident's: stale invites, an earlier fresh invite, then the live one. */
    private fun incidentHistory() = listOf(
        row(staleCall, "invite", now - 600),
        row(staleCall, "end", now - 590),
        row(earlierCall, "invite", now - 10),
        // A decline row does not clear a ringing machine in a replay,
        // which is what let the earlier invite hang on to it.
        row(earlierCall, "decline", now - 9),
        row(earlierCall, "candidate", now - 8, payload = "{\"candidate\":\"other\"}"),
        row(liveCall, "candidate", now - 1, payload = "{\"candidate\":\"live-early\"}"),
        row(liveCall, "invite", now - 2),
    )

    private class FakeListener : CallStateMachine.Listener {
        data class Sent(val kind: String, val callIdHex: String, val toMemberHex: String)

        val sent = mutableListOf<Sent>()
        val candidates = mutableListOf<String>()

        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
            sent.add(Sent(kind, Hex.encode(callId), Hex.encode(toMember)))
        }

        override fun onIncomingCall(snapshot: CallSnapshot) {}
        override fun onRemoteAnswer(sdp: String) {}
        override fun onRemoteCandidate(payloadJson: String) { candidates.add(payloadJson) }
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {}
        override fun onCallEnded(reason: String) {}
        override fun onSnapshot(snapshot: CallSnapshot) {}
    }

    private fun machine(fake: FakeListener, logs: MutableList<String> = mutableListOf()) =
        CallStateMachine(ByteArray(32) { 1 }, ByteArray(32) { 2 }, fake) { logs.add(it) }

    // ---- the rows the wake-open path may feed ----

    @Test
    fun wakeOpenRowsSelectOnlyTheTappedLiveCall() {
        val feed = CallWake.wakeOpenRows(incidentHistory(), liveCall, now)
        assertEquals(listOf("invite", "candidate"), feed.map { it.kind })
        assertTrue(feed.all { it.callIdHex == liveCall })
        assertEquals("{\"candidate\":\"live-early\"}", feed[1].payload)
    }

    @Test
    fun wakeOpenRowsAreEmptyWhenTheTappedCallIsNoLongerWaiting() {
        // Terminated after its invite.
        val ended = listOf(row(liveCall, "invite", now - 2), row(liveCall, "end", now - 1))
        assertTrue(CallWake.wakeOpenRows(ended, liveCall, now).isEmpty())
        // Stale: past the ring window.
        assertTrue(CallWake.wakeOpenRows(listOf(row(liveCall, "invite", now - 31)), liveCall, now).isEmpty())
        // Fingerprint mismatch: never a real call for this screen.
        val bad = listOf(row(liveCall, "invite", now - 2, fingerprint = "00:11:22"))
        assertTrue(CallWake.wakeOpenRows(bad, liveCall, now).isEmpty())
        // Unknown or blank call id.
        assertTrue(CallWake.wakeOpenRows(incidentHistory(), "44".repeat(16), now).isEmpty())
        assertTrue(CallWake.wakeOpenRows(incidentHistory(), "", now).isEmpty())
    }

    @Test
    fun wakeOpenRowsFindTheTappedCallEvenWhenAnotherCallIsNewer() {
        val newerCall = "44".repeat(16)
        val rows = incidentHistory() + row(newerCall, "invite", now - 1)
        val feed = CallWake.wakeOpenRows(rows, liveCall, now)
        assertEquals(liveCall, feed.first().callIdHex)
        assertEquals("invite", feed.first().kind)
    }

    // ---- opening the incoming-call screen ----

    @Test
    fun openingTheIncomingCallScreenSendsNoDeclineAndAnswerConnects() {
        val fake = FakeListener()
        val machine = machine(fake)
        val feed = CallWake.wakeOpenRows(incidentHistory(), liveCall, now)
        for (r in feed) machine.onSignalRow(r, now)
        machine.tick(now)

        // The tapped call rings on the same state the in-app UI uses,
        // and nothing at all was sent back to the box.
        assertTrue("wake-open must send nothing, sent=${fake.sent}", fake.sent.isEmpty())
        assertEquals(CallPhase.INCOMING, machine.snapshot.phase)
        assertEquals(liveCall, machine.snapshot.callIdHex)
        assertTrue(machine.snapshot.isVideo)

        // Answer from that screen connects the call: one accept for
        // the live call, and its early candidate is handed over.
        assertTrue(machine.acceptIncoming(sdp, fp, now + 1))
        assertEquals(listOf("accept"), fake.sent.map { it.kind })
        assertEquals(liveCall, fake.sent.single().callIdHex)
        assertEquals(peerMember, fake.sent.single().toMemberHex)
        assertEquals(CallPhase.CONNECTING, machine.snapshot.phase)
        assertEquals(listOf("{\"candidate\":\"live-early\"}"), fake.candidates)
    }

    @Test
    fun openingTheScreenForAGoneCallSendsNothingAndRingsNothing() {
        val fake = FakeListener()
        val machine = machine(fake)
        val rows = listOf(row(liveCall, "invite", now - 2), row(liveCall, "end", now - 1))
        for (r in CallWake.wakeOpenRows(rows, liveCall, now)) machine.onSignalRow(r, now)
        machine.tick(now)
        assertTrue(fake.sent.isEmpty())
        assertEquals(CallPhase.IDLE, machine.snapshot.phase)
    }

    // ---- every decline the app sends says why ----

    @Test
    fun userDeclineIsLoggedWithCallIdAndReason() {
        val fake = FakeListener()
        val logs = mutableListOf<String>()
        val machine = machine(fake, logs)
        for (r in CallWake.wakeOpenRows(incidentHistory(), liveCall, now)) machine.onSignalRow(r, now)
        machine.declineIncoming()
        assertEquals(listOf("decline"), fake.sent.map { it.kind })
        val line = logs.single { it.contains("decline sent") }
        assertTrue(line.contains(liveCall.take(8)))
        assertTrue(line.contains("declined"))
    }
}
