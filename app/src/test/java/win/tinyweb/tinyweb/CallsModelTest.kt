package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallPhase
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.Envelope
import win.tinyweb.wire.GroupCallNote
import win.tinyweb.wire.GroupCalls
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.MissedCallRecord
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Calls, group calls, the voice lobby and missed calls: what this phone
 * sends to the box and shows, whichever class holds the code. Sound and
 * pictures need a real phone and are not covered here.
 */
class CallsModelTest {

    private class Saved(var families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) { this.families = families }
        override fun clear() = Unit
    }

    private val notes = CopyOnWriteArrayList<Envelope>()
    private val signals = CopyOnWriteArrayList<String>()
    private val answers = ConcurrentHashMap(mapOf(
        "/a/content/submit" to "{}", "/a/groups" to """{"groups":[]}""",
        "/a/lobby/presence" to """{"members":[]}""", "/a/lobby/signals" to """{"signals":[]}""",
    ))
    private val server = LocalBox { path ->
        when (path) {
            "/a/content/recent" -> """{"envelopes":[${notes.joinToString(",") { """{"content_type":173,"timestamp":1,"envelope":"${Hex.encode(it.serialize())}"}""" }}]}"""
            "/a/calls/signals" -> """{"signals":[${signals.joinToString(",")}]}"""
            else -> answers[path] ?: if (path.startsWith("/a/blobs/")) "{}" else null
        }
    }
    @After fun stop() { ActiveCallRegistry.clear(); server.stop(); main.close() }

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "calls-model-test")
    }
    private val hood = "${server.url}/a/d/hood"
    private val me = Family(
        Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null,
        neighborhoods = listOf(NeighborhoodMembership(hood, "Maple")),
    )
    private val bea = Identity.generate("Bea")
    /** The box lists this phone in the lobby, as it does once the phone has stepped in. */
    private fun listMe() {
        answers["/a/lobby/presence"] = """{"members":[{"member_pubkey":"${me.id}","device_pubkey":"${me.identity.deviceHex()}","action":"join","ts":1}]}"""
    }
    private fun listNobody() { answers["/a/lobby/presence"] = """{"members":[]}""" }
    private val group = NodeGroup("aa".repeat(16), "Everyone", me.id, listOf(me.id, bea.memberHex()))
    private val saved = Saved(listOf(me))
    /** One thread, like a phone's main thread: the call poll and a tap never run at the same moment. */
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private fun <T> on(work: suspend () -> T): T = runBlocking(main) { work() }
    private val phone = on { PhoneModel(app, saved, main) }
    private val model get() = phone.current.value
    private val state get() = model.state.value

    /** Looks from the main thread, so never halfway through a change. */
    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!on { check() }) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun posted(type: Int) = server.sentBytes.filter { it.first == "/a/content/submit" }
        .map { Envelope.parse(it.second) }.filter { it.header.contentType == type }.map { it.payloadCiphertext }
    private fun groupNotes() = posted(ContentTypes.GROUP_CALL_NOTE).map(GroupCallNote::parse)
    private fun lobbySteps() = posted(ContentTypes.LOBBY_PRESENCE)
        .map { Regex(""""action":"(\w+)"""").find(String(it))!!.groupValues[1] }

    private val now = System.currentTimeMillis() / 1000
    private val groupCall = "cc".repeat(16)
    private fun note(who: Identity, kind: String, at: Long) {
        notes.add(GroupCalls.buildNoteEnvelope(who, GroupCallNote(Hex.decode(group.groupIdHex), Hex.decode(groupCall), kind, createdAt = at)))
    }

    private val callId = "22".repeat(16)
    private fun signal(kind: String) {
        val print = "AA:".repeat(31) + "AA"
        val sdp = "v=0\\r\\nm=audio 9 UDP/TLS/RTP/SAVPF 111\\r\\na=fingerprint:sha-256 $print\\r\\n"
        val invite = kind == "invite"
        signals.add("""{"call_id":"$callId","kind":"$kind","from_member_pubkey":"${bea.memberHex()}","from_device_pubkey":"${bea.deviceHex()}","media_fingerprint":"${if (invite) print else ""}","payload":"${if (invite) sdp else ""}","created_at":${System.currentTimeMillis() / 1000}}""")
    }
    private fun ring() {
        signal("invite")
        on { phone.handleCallWake(callId, me.id) }
        eventually("Bea rings") { state.call.phase == CallPhase.INCOMING }
    }

    @Test
    fun startingAGroupCallSaysSoInTheRoomAndLeavingItEndsIt() {
        on { model.groupCalls.startGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        val started = groupNotes().single()
        assertEquals(listOf(GroupCalls.KIND_STARTED, GroupCalls.MEDIA_VOICE), listOf(started.kind, started.media))
        assertEquals(group.groupIdHex, Hex.encode(started.groupId))
        assertEquals(Hex.encode(started.groupCallId), model.groupCalls.groupCallLiveFor(group)?.groupCallIdHex)
        assertEquals(listOf("You"), state.groupCallTiles.map { it.name })
        assertTrue(model.isInAnyCall)

        on { model.groupCalls.setGroupCallMuted(true) }
        on { model.groupCalls.setGroupCallMinimized(true) }
        assertTrue(state.callMuted && state.groupCallMinimized)

        on { model.groupCalls.leaveGroupCall() }
        eventually("out of the call") { !state.inGroupCall }
        val ended = groupNotes().last()
        assertEquals(2, groupNotes().size)
        assertEquals(GroupCalls.KIND_ENDED, ended.kind)
        assertEquals(1L, ended.participantCount)
        assertNull(model.groupCalls.groupCallLiveFor(group))
        assertTrue(state.groupCallTiles.isEmpty())
        assertFalse(state.callMuted || state.groupCallMinimized || model.isInAnyCall)
        assertTrue(state.groupCallSummaries.containsKey(group.groupIdHex))
    }

    @Test
    fun joiningSomeoneElsesGroupCallAndLeavingItLeavesItGoing() {
        note(bea, GroupCalls.KIND_STARTED, now - 5)
        on { model.groupCalls.joinGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        assertEquals(GroupCalls.KIND_JOINED, groupNotes().single().kind)
        assertEquals(groupCall, Hex.encode(groupNotes().single().groupCallId))
        on { model.groupCalls.leaveGroupCall() }
        eventually("out of the call") { !state.inGroupCall }
        assertEquals(listOf(GroupCalls.KIND_JOINED, GroupCalls.KIND_LEFT), groupNotes().map { it.kind })
        assertEquals(listOf(bea.memberHex()), model.groupCalls.groupCallLiveFor(group)?.participantHexes)
    }

    @Test
    fun theStarterEndingAGroupCallEndsItHereToo() {
        note(bea, GroupCalls.KIND_STARTED, now - 5)
        on { model.groupCalls.joinGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        note(bea, GroupCalls.KIND_ENDED, now + 60)
        on { model.groupCalls.refreshGroupCallNotes() }
        eventually("out of the call") { !state.inGroupCall }
        assertNull(model.groupCalls.groupCallLiveFor(group))
        assertEquals(listOf(GroupCalls.KIND_JOINED), groupNotes().map { it.kind })
    }

    @Test
    fun aFullGroupCallTurnsMeAway() {
        note(bea, GroupCalls.KIND_STARTED, now - 50)
        repeat(GroupCalls.MAX_PARTICIPANTS - 1) { note(Identity.generate("P$it"), GroupCalls.KIND_JOINED, now - 40 + it) }
        on { model.groupCalls.joinGroupCall(group) }
        eventually("turned away") { state.groupCallError == GroupCalls.FULL_MESSAGE }
        assertFalse(state.inGroupCall)
        assertTrue(groupNotes().isEmpty())
        on { model.groupCalls.clearGroupCallError() }
        assertNull(state.groupCallError)
    }

    @Test
    fun joiningAGroupCallNobodyIsInSaysSo() {
        on { model.groupCalls.joinGroupCall(group) }
        eventually("told") { state.groupCallError == "That group call is no longer going on." }
        assertFalse(state.inGroupCall)
    }

    @Test
    fun aRingingCallKeepsEverythingElseOut() {
        ring()
        assertEquals("Family member", model.calls.callPeerName())
        on { model.groupCalls.startGroupCall(group) }
        assertEquals("Finish your current call before starting a group call.", state.groupCallError)
        on { model.groupCalls.joinGroupCall(group) }
        assertEquals("Finish your current call before joining a group call.", state.groupCallError)
        on { model.lobby.joinLobby() }
        assertEquals("Finish your current call before joining the voice lobby.", state.lobbyError)
        on { model.calls.startCall(NodeUser(bea.memberHex(), "Bea"), video = false) }
        assertEquals("You are already in a call.", state.callError)
        on { model.calls.clearCallError() }
        assertNull(state.callError)
        assertTrue(groupNotes().isEmpty() && lobbySteps().isEmpty())
    }

    @Test
    fun aGroupCallKeepsMeOutOfTheLobbyAndOfAnotherGroupCall() {
        on { model.groupCalls.startGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        on { model.lobby.joinLobby() }
        assertEquals("Finish your group call before joining the voice lobby.", state.lobbyError)
        on { model.groupCalls.startGroupCall(group) }
        assertEquals("You are already in a group call.", state.groupCallError)
        assertEquals(1, groupNotes().size)
    }

    @Test
    fun callingSomeoneWhosePhoneIsNotHereSaysSo() {
        on { model.calls.startCall(NodeUser(bea.memberHex(), "Bea"), video = false) }
        eventually("told") { state.callError?.startsWith("We could not find Bea's phone in this family") == true }
        assertEquals(CallPhase.IDLE, state.call.phase)
    }

    /**
     * The fresh bulletin is picked by the box's flag, never by comparing
     * member sets against the stale house roster: even with no bulletin
     * known and nobody loaded, the call asks the bulletin's
     * share-recipients (and only then refuses, when it has no device).
     */
    @Test
    fun callingWithNoKnownBulletinAsksTheFreshBulletinShareRecipients() {
        answers["/a/groups"] = """{"groups":[{"group_id":"${group.groupIdHex}","name":"Living Room","creator":"${me.id}","bulletin":true,"members":["${me.id}","${bea.memberHex()}"]}]}"""
        answers["/a/groups/${group.groupIdHex}/share-recipients"] = """{"devices":[]}"""
        on { model.calls.startCall(NodeUser(bea.memberHex(), "Bea"), video = false) }
        eventually("told") { state.callError?.startsWith("We could not find Bea's phone in this family") == true }
        assertTrue(server.asked.any { it == "GET /a/groups/${group.groupIdHex}/share-recipients" })
        assertEquals(CallPhase.IDLE, state.call.phase)
    }

    @Test
    fun aNeighborhoodHasNoCalls() {
        val maple = on { checkNotNull(model.neighborhoodModel(hood)) }
        assertFalse(maple.canCall)
        on { maple.calls.startCall(NodeUser(bea.memberHex(), "Bea"), video = false) }
        on { maple.groupCalls.startGroupCall(group) }
        Thread.sleep(200)
        assertNull(maple.state.value.callError)
        assertFalse(maple.state.value.inGroupCall)
        assertTrue(server.asked.none { it == "GET /a/d/hood/groups" || it == "POST /a/d/hood/content/submit" })
    }

    @Test
    fun steppingIntoTheLobbyAndOutAgain() {
        answers["/a/lobby/presence"] = """{"members":[{"member_pubkey":"${me.id}","device_pubkey":"${me.identity.deviceHex()}","action":"join","ts":1}]}"""
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        eventually("listed") { state.lobbyOccupants.size == 1 }
        assertTrue(saved.families.single().hasJoinedLobbyOnce)
        on { model.lobby.setLobbyMuted(true) }
        on { model.lobby.setLobbyAudioRoute(CallAudioPolicy.LobbyAudioRoute.entries.first { it != CallAudioPolicy.LOBBY_DEFAULT_ROUTE }) }
        assertTrue(state.lobbyMuted && state.lobbyAudioRoute != CallAudioPolicy.LOBBY_DEFAULT_ROUTE)
        on { model.lobby.leaveLobby() }
        eventually("out of the lobby") { !state.inLobby }
        assertFalse(state.lobbyMuted)
        assertEquals(CallAudioPolicy.LOBBY_DEFAULT_ROUTE, state.lobbyAudioRoute)
        assertEquals(listOf("join", "leave"), lobbySteps())
        assertFalse("a lobby is not a call", model.isInAnyCall)
    }

    /** The box stops listing me: I step back in once; lost again, I am out and told. */
    @Test
    fun droppedByTheBoxIStepBackInOnceThenAmToldImOut() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        eventually("listed") { state.lobbyOccupants.size == 1 }
        assertEquals(listOf("join"), lobbySteps())

        listNobody()
        on { model.lobby.refreshLobbyPresenceSuspending() }
        assertEquals(listOf("join", "join"), lobbySteps())
        assertTrue(state.inLobby)

        listMe()
        on { model.lobby.refreshLobbyPresenceSuspending() }
        assertTrue(state.inLobby)
        assertNull(state.lobbyError)
        assertEquals(listOf("join", "join"), lobbySteps())

        listNobody()
        on { model.lobby.refreshLobbyPresenceSuspending() }
        assertTrue(state.inLobby)
        on { model.lobby.refreshLobbyPresenceSuspending() }
        assertFalse("never shown as joined once dropped", state.inLobby)
        assertFalse(state.lobbyMuted)
        assertEquals(LobbySession.DROPPED_MESSAGE, state.lobbyError)
        eventually("said goodbye") { lobbySteps() == listOf("join", "join", "join", "leave") }

        // Join again works as before.
        listMe()
        on { model.lobby.joinLobby() }
        eventually("back in") { state.inLobby }
        assertNull(state.lobbyError)
    }

    /** If the box won't take me back, I am out at once and told. */
    @Test
    fun ifTheBoxWontLetMeBackInImToldImOut() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        listNobody()
        answers.remove("/a/lobby/signals")
        on { model.lobby.refreshLobbyPresenceSuspending() }
        // The 3 s poll may be part way through its own round, waiting on the
        // box; this list then runs as soon as that round ends.
        eventually("told I'm out") { !state.inLobby }
        assertEquals(LobbySession.DROPPED_MESSAGE, state.lobbyError)
        eventually("said goodbye") { lobbySteps() == listOf("join", "leave") }
    }

    @Test
    fun aCallTakesMeOutOfTheLobby() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        on { phone.leaveLobbies("incoming") }
        assertFalse(state.inLobby)
        assertEquals(listOf("join", "leave"), lobbySteps())
    }

    @Test
    fun startingAGroupCallTakesMeOutOfTheLobby() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        on { model.groupCalls.startGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        assertFalse(state.inLobby)
        assertEquals(listOf("join", "leave"), lobbySteps())
    }

    @Test
    fun joiningAGroupCallTakesMeOutOfTheLobbyOnlyIfICanJoin() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        on { model.groupCalls.joinGroupCall(group) }
        eventually("told") { state.groupCallError != null }
        assertTrue(state.inLobby)

        note(bea, GroupCalls.KIND_STARTED, now - 5)
        on { model.groupCalls.joinGroupCall(group) }
        eventually("in the call") { state.inGroupCall }
        assertFalse(state.inLobby)
        assertEquals(listOf("join", "leave"), lobbySteps())
    }

    @Test
    fun leavingTheScreenEndsTheLobbyAndTheGroupCall() {
        listMe()
        on { model.lobby.joinLobby() }
        eventually("in the lobby") { state.inLobby }
        on { model.leaveScreen() }
        eventually("left the lobby") { lobbySteps() == listOf("join", "leave") }
        assertFalse(state.inLobby)

        val again = model
        on { again.groupCalls.startGroupCall(group) }
        eventually("in the call") { again.state.value.inGroupCall }
        on { again.leaveScreen() }
        assertFalse(again.state.value.inGroupCall)
    }

    @Test
    fun aFullLobbyTurnsMeAway() {
        answers["/a/lobby/presence"] = """{"members":[${(1..win.tinyweb.wire.Lobby.MAX_OCCUPANTS).joinToString(",") { """{"member_pubkey":"m$it","device_pubkey":"d$it","action":"join","ts":1}""" }}]}"""
        on { model.lobby.refreshLobbyPresence() }
        eventually("listed") { state.lobbyOccupants.isNotEmpty() }
        on { model.lobby.joinLobby() }
        assertTrue(state.lobbyError!!.startsWith("The voice lobby is full"))
        assertTrue(lobbySteps().isEmpty())
    }

    @Test
    fun aMissedCallStaysUntilItIsDismissed() {
        ring()
        signal("end")
        eventually("missed") { state.missedCalls.containsKey(bea.memberHex()) }
        assertEquals(CallPhase.IDLE, state.call.phase)
        assertTrue(saved.families.single().missedCalls.containsKey(bea.memberHex()))
        on { model.missed.dismissMissed(bea.memberHex().uppercase()) }
        assertTrue(state.missedCalls.isEmpty())
        assertTrue(saved.families.single().missedCalls.isEmpty())
    }

    @Test
    fun theVoiceNoteShownIsTheOneLeftAroundTheMissedCall() {
        ring()
        signal("end")
        eventually("missed") { state.missedCalls.isNotEmpty() }
        val at = state.missedCalls.values.single().atSeconds
        fun row(id: String, after: Long, blob: String) =
            """{"call_id":"$id","caller_member_pubkey":"${bea.memberHex()}","caller_device_pubkey":"dd","callee_member_pubkey":"${me.id}","created_at":${at + after},"voice_blob_id":"$blob","voice_duration_seconds":3,"voice_format":"m4a"}"""
        answers["/a/missed-notes"] = """{"notes":[${row("late", 3601, "b1")},${row("early", -301, "b2")},${row("silent", 5, "")},${row("right", 10, "b3")}]}"""
        on { model.missed.refreshMissedNotes() }
        eventually("loaded") { state.missedNotes.size == 4 }
        assertEquals("right", model.missed.voiceNoteFor(bea.memberHex())?.callId)
        assertNull(model.missed.voiceNoteFor("99".repeat(32)))
    }

    @Test
    fun leavingAVoiceNoteSendsTheSoundThenTheNote() {
        val sound = byteArrayOf(1, 2, 3)
        on { model.missed.sendVoiceNote(VoiceNoteOffer(callId, bea.memberHex()), sound, 7) }
        eventually("sent") { posted(ContentTypes.MISSED_CALL_NOTE).size == 1 }
        val note = MissedCallRecord.parse(posted(ContentTypes.MISSED_CALL_NOTE).single())
        assertEquals(listOf(callId, bea.memberHex(), "m4a"), listOf(Hex.encode(note.callId), Hex.encode(note.calleeMemberPubkey), note.voiceFormat))
        assertEquals(7L, note.voiceDurationSeconds)
        val (path, bytes) = server.sentBytes.first { it.first.startsWith("/a/blobs/") }
        assertEquals("/a/blobs/${Hex.encode(note.voiceBlobId)}", path)
        assertTrue(sound.contentEquals(bytes))
    }
}
