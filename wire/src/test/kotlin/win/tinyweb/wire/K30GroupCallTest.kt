package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class K30GroupCallTest {

    private val groupId = ByteArray(16) { 0x30 }
    private val groupHex = Hex.encode(groupId)
    private val callId = ByteArray(16) { 0x41 }

    private fun note(actor: Identity, kind: String, at: Long, call: ByteArray = callId, count: Long = 0, duration: Long = 0): GroupCallNote {
        val env = GroupCalls.buildNoteEnvelope(actor, GroupCallNote(groupId, call, kind, createdAt = at, participantCount = count, durationSeconds = duration))
        return GroupCallNote.parse(env.payloadCiphertext)
    }

    private fun rosterOf(vararg notes: GroupCallNote): GroupCallRoster {
        val r = GroupCallRoster(groupHex)
        GroupCalls.sortNotes(notes.toList()).forEach { r.apply(it) }
        return r
    }

    // ---- Note handling: start / join / leave / end + summary ----

    @Test fun noteRoundTripVerifiesAndTamperingFails() {
        val alice = Identity.generate("Alice")
        val n = note(alice, GroupCalls.KIND_STARTED, 1000)
        assertEquals(groupHex, Hex.encode(n.groupId))
        assertEquals(Hex.encode(callId), Hex.encode(n.groupCallId))
        assertEquals(Hex.encode(alice.memberPubkey), Hex.encode(n.actorMemberPubkey))
        assertTrue(GroupCalls.verifyNote(n))
        assertFalse(GroupCalls.verifyNote(n.copy(kind = GroupCalls.KIND_ENDED)))
        assertFalse(GroupCalls.verifyNote(n.copy(participantCount = 9)))
        assertEquals(173, ContentTypes.GROUP_CALL_NOTE)
    }

    @Test fun startJoinLeaveEndLifecycleAndSummary() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob"); val carol = Identity.generate("Carol")
        val r = rosterOf(
            note(alice, GroupCalls.KIND_STARTED, 1000),
            note(bob, GroupCalls.KIND_JOINED, 1010),
            note(carol, GroupCalls.KIND_JOINED, 1020),
        )
        assertTrue(r.isLive)
        assertEquals(Hex.encode(alice.memberPubkey), r.starterMemberHex)
        assertEquals(3, r.participants.size)
        assertEquals(3, r.peakParticipants)
        assertNull(r.summaryLine())

        assertTrue(r.apply(note(bob, GroupCalls.KIND_LEFT, 1100)))
        assertTrue(r.isLive)
        assertEquals(2, r.participants.size)

        assertTrue(r.apply(note(alice, GroupCalls.KIND_ENDED, 1000 + 24 * 60, count = 3, duration = 24 * 60)))
        assertFalse(r.isLive)
        assertTrue(r.ended)
        assertEquals("Group call · 24 min · 3 people", r.summaryLine())
    }

    @Test fun lastPersonLeavingEndsTheCall() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val r = rosterOf(note(alice, GroupCalls.KIND_STARTED, 500), note(bob, GroupCalls.KIND_JOINED, 510))
        r.apply(note(alice, GroupCalls.KIND_LEFT, 600))
        assertTrue(r.isLive)
        r.apply(note(bob, GroupCalls.KIND_LEFT, 500 + 5 * 60))
        assertFalse(r.isLive)
        assertTrue(r.ended)
        assertTrue(r.awaitingEndNote)
        assertEquals("Group call · 5 min · 2 people", r.summaryLine())
    }

    @Test fun duplicatesWrongGroupWrongCallAndNonParticipantLeavesIgnored() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob"); val eve = Identity.generate("Eve")
        val r = rosterOf(note(alice, GroupCalls.KIND_STARTED, 100))
        assertFalse(r.apply(note(alice, GroupCalls.KIND_STARTED, 101)))
        assertFalse(r.apply(note(bob, GroupCalls.KIND_JOINED, 102, call = ByteArray(16) { 0x42 })))
        assertFalse(r.apply(note(eve, GroupCalls.KIND_LEFT, 103)))
        assertTrue(r.apply(note(bob, GroupCalls.KIND_JOINED, 104)))
        assertFalse(r.apply(note(bob, GroupCalls.KIND_JOINED, 105)))
        val otherGroup = GroupCalls.buildNoteEnvelope(alice, GroupCallNote(ByteArray(16) { 0x31 }, callId, GroupCalls.KIND_JOINED, createdAt = 106))
        assertFalse(r.apply(GroupCallNote.parse(otherGroup.payloadCiphertext)))
        // Notes after the end are ignored; a new start begins a new call.
        r.apply(note(alice, GroupCalls.KIND_ENDED, 200, count = 2, duration = 100))
        assertFalse(r.apply(note(bob, GroupCalls.KIND_JOINED, 201)))
        val call2 = ByteArray(16) { 0x43 }
        assertTrue(r.apply(note(bob, GroupCalls.KIND_STARTED, 300, call = call2)))
        assertTrue(r.isLive)
        assertEquals(Hex.encode(call2), r.groupCallIdHex)
        assertEquals(1, r.participants.size)
    }

    @Test fun secondLiveStartIsIgnored() {
        val alice = Identity.generate("Alice"); val bob = Identity.generate("Bob")
        val r = rosterOf(note(alice, GroupCalls.KIND_STARTED, 100))
        assertFalse(r.apply(note(bob, GroupCalls.KIND_STARTED, 110, call = ByteArray(16) { 0x44 })))
        assertEquals(Hex.encode(callId), r.groupCallIdHex)
    }

    @Test fun summaryFormatsUnderAMinuteAndOnePerson() {
        assertEquals("Group call · under a minute · 1 person", GroupCalls.summaryLine(30, 1))
        assertEquals("Group call · 1 min · 2 people", GroupCalls.summaryLine(89, 2))
    }

    // ---- 6-person cap ----

    @Test fun capIsSixAndSeventhJoinIsRefusedPlainly() {
        val people = (1..7).map { Identity.generate("P$it") }
        val r = rosterOf(note(people[0], GroupCalls.KIND_STARTED, 100))
        for (i in 1..5) assertTrue("join $i", r.apply(note(people[i], GroupCalls.KIND_JOINED, 100L + i)))
        assertEquals(GroupCalls.MAX_PARTICIPANTS, r.participants.size)
        assertEquals(GroupCallJoinCheck.FULL, r.joinCheck(Hex.encode(people[6].memberPubkey)))
        assertFalse(r.apply(note(people[6], GroupCalls.KIND_JOINED, 200)))
        assertEquals(6, r.participants.size)
        assertEquals(GroupCallJoinCheck.ALREADY_IN, r.joinCheck(Hex.encode(people[0].memberPubkey)))
        assertTrue(GroupCalls.FULL_MESSAGE.contains("6 people"))
        // A leave reopens a seat.
        r.apply(note(people[5], GroupCalls.KIND_LEFT, 210))
        assertEquals(GroupCallJoinCheck.JOINABLE, r.joinCheck(Hex.encode(people[6].memberPubkey)))
        assertTrue(r.apply(note(people[6], GroupCalls.KIND_JOINED, 220)))
    }

    @Test fun joinCheckWhenNoCallOrEnded() {
        val alice = Identity.generate("Alice")
        val r = GroupCallRoster(groupHex)
        assertEquals(GroupCallJoinCheck.NOT_LIVE, r.joinCheck(Hex.encode(alice.memberPubkey)))
        r.apply(note(alice, GroupCalls.KIND_STARTED, 100))
        r.apply(note(alice, GroupCalls.KIND_ENDED, 160, count = 1, duration = 60))
        assertEquals(GroupCallJoinCheck.ENDED, r.joinCheck(Hex.encode(alice.memberPubkey)))
    }

    // ---- Pair call-id derivation ----

    @Test fun pairCallIdIsSymmetricDistinctPerPairAndBoundToGroupCall() {
        val a = Identity.generate("A"); val b = Identity.generate("B"); val c = Identity.generate("C")
        val ab = GroupCallMesh.pairCallId(callId, a.memberPubkey, b.memberPubkey)
        val ba = GroupCallMesh.pairCallId(callId, b.memberPubkey, a.memberPubkey)
        assertTrue(ab.contentEquals(ba))
        assertEquals(16, ab.size)
        val ac = GroupCallMesh.pairCallId(callId, a.memberPubkey, c.memberPubkey)
        assertFalse(ab.contentEquals(ac))
        val otherCall = GroupCallMesh.pairCallId(ByteArray(16) { 0x55 }, a.memberPubkey, b.memberPubkey)
        assertFalse(ab.contentEquals(otherCall))
        // Hex form agrees and is exactly what signal routing compares.
        assertEquals(Hex.encode(ab), GroupCallMesh.pairCallIdHex(Hex.encode(callId), Hex.encode(a.memberPubkey), Hex.encode(b.memberPubkey)))
    }

    @Test fun exactlyOneSideInitiatesEachPair() {
        val people = (1..6).map { Identity.generate("P$it") }
        for (i in people.indices) for (j in people.indices) {
            if (i == j) continue
            val ij = GroupCallMesh.isInitiator(people[i].memberPubkey, people[j].memberPubkey)
            val ji = GroupCallMesh.isInitiator(people[j].memberPubkey, people[i].memberPubkey)
            assertNotEquals("pair $i/$j must have exactly one initiator", ij, ji)
        }
        val plans = GroupCallMesh.desiredPairs(
            Hex.encode(people[0].memberPubkey), Hex.encode(callId), people.map { Hex.encode(it.memberPubkey) },
        )
        assertEquals(5, plans.size)
        assertTrue(plans.none { it.peerMemberHex == Hex.encode(people[0].memberPubkey) })
        assertEquals(plans.map { it.peerMemberHex }.sorted(), plans.map { it.peerMemberHex })
    }

    @Test fun meshDiffConnectsJoinersAndDisconnectsLeavers() {
        val people = (1..4).map { Identity.generate("P$it") }
        val me = Hex.encode(people[0].memberPubkey)
        val all = people.map { Hex.encode(it.memberPubkey) }
        val desired = GroupCallMesh.desiredPairs(me, Hex.encode(callId), all.take(3))
        val first = GroupCallMesh.diff(desired, emptyList())
        assertEquals(2, first.toConnect.size)
        assertTrue(first.toDisconnect.isEmpty())
        val grown = GroupCallMesh.desiredPairs(me, Hex.encode(callId), all)
        val second = GroupCallMesh.diff(grown, desired.map { it.peerMemberHex })
        assertEquals(listOf(Hex.encode(people[3].memberPubkey)), second.toConnect.map { it.peerMemberHex })
        val shrunk = GroupCallMesh.diff(desired, grown.map { it.peerMemberHex })
        assertEquals(listOf(Hex.encode(people[3].memberPubkey)), shrunk.toDisconnect)
        assertTrue(shrunk.toConnect.isEmpty())
    }

    // ---- Per-pair independence over the real 1:1 state machines ----

    private class FakeListener : CallStateMachine.Listener {
        val sent = mutableListOf<String>()
        var ended: String? = null
        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) { sent.add(kind) }
        override fun onIncomingCall(snapshot: CallSnapshot) {}
        override fun onRemoteAnswer(sdp: String) {}
        override fun onRemoteCandidate(payloadJson: String) {}
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {}
        override fun onCallEnded(reason: String) { ended = reason }
        override fun onSnapshot(snapshot: CallSnapshot) {}
    }

    private val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private fun sdp(): String = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=fingerprint:sha-256 $fp\r\n"

    @Test fun endingOnePairLeavesTheOtherPairsInCall() {
        val me = Identity.generate("Me"); val bob = Identity.generate("Bob"); val carol = Identity.generate("Carol")
        val bobFake = FakeListener(); val carolFake = FakeListener()
        val bobPair = CallStateMachine(me.memberPubkey, me.devicePubkey, bobFake)
        val carolPair = CallStateMachine(me.memberPubkey, me.devicePubkey, carolFake)
        val bobCall = GroupCallMesh.pairCallId(callId, me.memberPubkey, bob.memberPubkey)
        val carolCall = GroupCallMesh.pairCallId(callId, me.memberPubkey, carol.memberPubkey)
        assertFalse(bobCall.contentEquals(carolCall))

        // I initiate both pairs (drive each machine to IN_CALL independently).
        assertTrue(bobPair.startOutgoing(bobCall, bob.memberPubkey, bob.devicePubkey, true, sdp(), fp, 1000))
        assertTrue(carolPair.startOutgoing(carolCall, carol.memberPubkey, carol.devicePubkey, true, sdp(), fp, 1000))
        bobPair.onSignal(CallSignal(bobCall, "accept", bob.memberPubkey, bob.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 1001), 1001)
        carolPair.onSignal(CallSignal(carolCall, "accept", carol.memberPubkey, carol.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 1001), 1001)
        bobPair.onMediaConnected(1002); carolPair.onMediaConnected(1002)
        assertEquals(CallPhase.IN_CALL, bobPair.snapshot.phase)
        assertEquals(CallPhase.IN_CALL, carolPair.snapshot.phase)

        // A signal for Carol's pair never touches Bob's pair.
        carolPair.onSignal(CallSignal(carolCall, "end", carol.memberPubkey, carol.devicePubkey, me.memberPubkey, me.devicePubkey, "", "", 1003), 1003)
        assertEquals(CallPhase.IDLE, carolPair.snapshot.phase)
        assertEquals("remote-ended", carolFake.ended)
        assertEquals(CallPhase.IN_CALL, bobPair.snapshot.phase)
        assertNull(bobFake.ended)

        // Bob's pair still reconnects on its own after Carol's ended.
        bobPair.onMediaDisconnected(1010)
        assertTrue(bobPair.snapshot.reconnecting)
        bobPair.onMediaConnected(1011)
        assertFalse(bobPair.snapshot.reconnecting)
        bobPair.endCall()
        assertEquals(CallPhase.IDLE, bobPair.snapshot.phase)
        assertEquals("ended", bobFake.ended)
    }
}
