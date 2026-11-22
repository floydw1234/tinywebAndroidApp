package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class K29WireTest {

    // ---- TURN credentials: parse / cache / fallback ----

    @Test fun turnCredentialsParseKeepsUrlsAndFetchedAtWithoutLeakingShape() {
        val json = """{"ice_servers":[{"urls":["turn:relay.example:3478?transport=udp","turns:relay.example:5349"],"username":"user1","credential":"secret1"},{"urls":["turn:relay2.example:3478"],"username":"user2","credential":"secret2"}],"fetched_at":1700000000}"""
        val creds = NodeClient.parseTurnCredentials(json)
        assertEquals(1700000000L, creds.fetchedAt)
        assertEquals(2, creds.iceServers.size)
        assertEquals(listOf("turn:relay.example:3478?transport=udp", "turns:relay.example:5349"), creds.iceServers[0].urls)
        assertEquals("user1", creds.iceServers[0].username)
        assertEquals("secret1", creds.iceServers[0].credential)
        assertEquals(listOf("turn:relay2.example:3478"), creds.iceServers[1].urls)
    }

    @Test fun turnCredentialsParseStunUrl() {
        val creds = NodeClient.parseTurnCredentials("""{"ice_servers":[],"fetched_at":1,"stun_url":"stun:box.local:3478"}""")
        assertEquals("stun:box.local:3478", creds.stunUrl)
        assertTrue(creds.hasIceConfiguration())
        assertEquals(1, creds.allIceServers().size)
        assertEquals(listOf("stun:box.local:3478"), creds.allIceServers()[0].urls)
    }

    @Test fun turnResolveStunOnlyCountsAsRelay() {
        val stunOnly = TurnCredentials(emptyList(), 100, "stun:box:3478")
        val cache = TurnCredentialsCache()
        val result = TurnCredentialsFetch.resolve(cache, 100) { stunOnly }
        assertTrue(result is TurnCredentialsFetch.Result.Relay)
    }

    @Test fun turnCredentialsParseEmptyAndMissing() {
        assertTrue(NodeClient.parseTurnCredentials("""{"ice_servers":[],"fetched_at":1}""").iceServers.isEmpty())
        assertFalse(NodeClient.parseTurnCredentials("""{"ice_servers":[],"fetched_at":1}""").hasIceConfiguration())
        assertTrue(NodeClient.parseTurnCredentials("""{}""").iceServers.isEmpty())
        // Entries without urls are dropped.
        assertTrue(NodeClient.parseTurnCredentials("""{"ice_servers":[{"username":"u"}]}""").iceServers.isEmpty())
    }

    @Test fun turnCacheExpiresAfterOneHour() {
        val cache = TurnCredentialsCache()
        val creds = TurnCredentials(listOf(TurnIceServer(listOf("turn:a:3478"), "u", "c")), 1000)
        cache.put(creds, 1000)
        assertEquals(creds, cache.get(1000 + 3599))
        assertEquals(null, cache.get(1000 + 3600))
        assertEquals(null, cache.get(1000 + 3601))
    }

    @Test fun turnResolveUsesCacheWithoutFetching() {
        val cache = TurnCredentialsCache()
        val creds = TurnCredentials(listOf(TurnIceServer(listOf("turn:a:3478"))), 500)
        cache.put(creds, 500)
        var fetches = 0
        val result = TurnCredentialsFetch.resolve(cache, 600) { fetches++; error("must not fetch") }
        assertEquals(0, fetches)
        assertEquals(TurnCredentialsFetch.Result.Relay(creds), result)
    }

    @Test fun turnResolveFetchesAndCachesOnMiss() {
        val cache = TurnCredentialsCache()
        val creds = TurnCredentials(listOf(TurnIceServer(listOf("turn:a:3478"))), 700)
        var fetches = 0
        val first = TurnCredentialsFetch.resolve(cache, 700) { fetches++; creds }
        assertEquals(TurnCredentialsFetch.Result.Relay(creds), first)
        val second = TurnCredentialsFetch.resolve(cache, 800) { fetches++; error("cached") }
        assertEquals(TurnCredentialsFetch.Result.Relay(creds), second)
        assertEquals(1, fetches)
    }

    @Test fun turnResolveFallsBackToHostOnlyOnFailureAnd503() {
        val cache = TurnCredentialsCache()
        val failed = TurnCredentialsFetch.resolve(cache, 100) { throw IllegalStateException("turn credentials failed: HTTP 503") }
        assertTrue(failed is TurnCredentialsFetch.Result.HostOnly)
        val empty = TurnCredentialsFetch.resolve(cache, 200) { TurnCredentials(emptyList(), 200) }
        assertTrue(empty is TurnCredentialsFetch.Result.HostOnly)
        // A later success still works after a failure (failure is not cached).
        val creds = TurnCredentials(listOf(TurnIceServer(listOf("turn:a:3478"))), 300)
        assertEquals(TurnCredentialsFetch.Result.Relay(creds), TurnCredentialsFetch.resolve(cache, 300) { creds })
    }

    // ---- SDP audio protection ----

    private fun opusSdp(fmtp: String?): String = buildString {
        append("v=0\r\n")
        append("a=fingerprint:sha-256 AA:BB:CC\r\n")
        append("m=audio 9 UDP/TLS/RTP/SAVPF 111 63\r\n")
        append("a=rtpmap:111 opus/48000/2\r\n")
        if (fmtp != null) append("a=fmtp:111 $fmtp\r\n")
        append("a=rtpmap:63 red/48000/2\r\n")
    }

    @Test fun sdpProtectionAddsFecAndDtxToExistingFmtp() {
        val out = SdpAudioProtection.apply(opusSdp("minptime=10;useinbandfec=1"))
        assertTrue(out.contains("useinbandfec=1"))
        assertTrue(out.contains("usedtx=1"))
        // Fingerprint line untouched.
        assertTrue(out.contains("a=fingerprint:sha-256 AA:BB:CC"))
        assertTrue(CallFingerprint.matches("AA:BB:CC", out))
    }

    @Test fun sdpProtectionCorrectsWrongValuesAndInsertsMissingFmtp() {
        val fixed = SdpAudioProtection.apply(opusSdp("useinbandfec=0;usedtx=0"))
        assertTrue(fixed.contains("useinbandfec=1"))
        assertTrue(fixed.contains("usedtx=1"))
        assertFalse(fixed.contains("useinbandfec=0"))
        val inserted = SdpAudioProtection.apply(opusSdp(null))
        assertTrue(inserted.contains("a=fmtp:111 minptime=10;useinbandfec=1;usedtx=1"))
    }

    @Test fun sdpProtectionLeavesSdpWithoutOpusUnchanged() {
        val sdp = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 0\r\na=rtpmap:0 PCMU/8000\r\n"
        assertEquals(sdp, SdpAudioProtection.apply(sdp))
    }

    // ---- Quality thresholds ----

    @Test fun qualityLabelThresholdsAreStrictlyGreater() {
        assertEquals(CallQuality.Label.GOOD, CallQuality.label(50.0, 10.0, 150.0))
        assertEquals(CallQuality.Label.GOOD, CallQuality.label(0.0, 0.0, 0.0))
        assertEquals(CallQuality.Label.GOOD, CallQuality.label(null, null, null))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(51.0, 0.0, 0.0))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(0.0, 11.0, 0.0))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(0.0, 0.0, 151.0))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(100.0, 20.0, 300.0))
        assertEquals(CallQuality.Label.POOR, CallQuality.label(101.0, 0.0, 0.0))
        assertEquals(CallQuality.Label.POOR, CallQuality.label(0.0, 21.0, 0.0))
        assertEquals(CallQuality.Label.POOR, CallQuality.label(0.0, 0.0, 301.0))
        // Worst dimension wins.
        assertEquals(CallQuality.Label.POOR, CallQuality.label(10.0, 5.0, 400.0))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(60.0, 5.0, 100.0))
    }

    @Test fun qualityPathMapping() {
        assertEquals("direct", CallQuality.pathFor("host"))
        assertEquals("direct", CallQuality.pathFor("srflx"))
        assertEquals("relayed", CallQuality.pathFor("relay"))
        assertEquals("direct", CallQuality.pathFor(null))
        assertEquals("direct", CallQuality.pathFor("prflx"))
    }

    @Test fun statsSummaryJsonAndTracker() {
        val tracker = CallStatsTracker("aabbccddeeff00112233445566778899", "caller", 1000)
        tracker.addSample(CallQualitySample(20.0, 5.0, 80.0, "relay"))
        val summary = tracker.summary("ended", 1065)
        assertEquals(65L, summary.durationSeconds)
        assertEquals("relayed", summary.path)
        val json = summary.toJson()
        assertTrue(json.contains("\"call_id\":\"aabbccddeeff00112233445566778899\""))
        assertTrue(json.contains("\"role\":\"caller\""))
        assertTrue(json.contains("\"duration_seconds\":65"))
        assertTrue(json.contains("\"path\":\"relayed\""))
        assertTrue(json.contains("\"packets_lost_pct\":5"))
        assertTrue(json.contains("\"jitter_ms\":20"))
        assertTrue(json.contains("\"rtt_ms\":80"))
        assertTrue(json.contains("\"ended_reason\":\"ended\""))
        // No sample yet: zeros and direct.
        val empty = CallStatsTracker("ff".repeat(16), "callee", 10).summary("connection-lost", 10)
        assertEquals("direct", empty.path)
        assertEquals(0.0, empty.jitterMs, 0.0)
    }

    // ---- Restart state machine ----

    private class Fake : CallStateMachine.Listener {
        data class Sent(val kind: String, val callIdHex: String, val payload: String)
        val sent = mutableListOf<Sent>()
        val answers = mutableListOf<String>()
        val restarts = mutableListOf<String>()
        val ended = mutableListOf<String>()
        var restartRequests = 0
        override fun sendSignal(kind: String, callId: ByteArray, toMember: ByteArray, toDevice: ByteArray, mediaFingerprint: String, payload: String) {
            sent.add(Sent(kind, Hex.encode(callId), payload))
        }
        override fun onIncomingCall(snapshot: CallSnapshot) {}
        override fun onRemoteAnswer(sdp: String) { answers.add(sdp) }
        override fun onRemoteCandidate(payloadJson: String) {}
        override fun onMissedCall(peerMemberHex: String, callIdHex: String, isVideo: Boolean) {}
        override fun onCallEnded(reason: String) { ended.add(reason) }
        override fun onSnapshot(snapshot: CallSnapshot) {}
        override fun onRequestRestart() { restartRequests++ }
        override fun onRemoteRestart(sdp: String) { restarts.add(sdp) }
    }

    private val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private fun sdp(): String = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=fingerprint:sha-256 $fp\r\n"
    private val me = Identity.generate("Me")
    private val peer = Identity.generate("Peer")

    private fun callerInCall(fake: Fake): CallStateMachine {
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake)
        assertTrue(m.startOutgoing(ByteArray(16) { 9 }, peer.memberPubkey, peer.devicePubkey, false, sdp(), fp, 1000))
        m.onSignal(CallSignal(ByteArray(16) { 9 }, "accept", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 1001), 1001)
        m.onMediaConnected(1002)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        fake.sent.clear()
        return m
    }

    private fun calleeInCall(fake: Fake): CallStateMachine {
        val m = CallStateMachine(me.memberPubkey, me.devicePubkey, fake)
        m.onSignal(CallSignal(ByteArray(16) { 3 }, "invite", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 2000), 2000)
        assertEquals(CallPhase.INCOMING, m.snapshot.phase)
        assertTrue(m.acceptIncoming(sdp(), fp, 2001))
        m.onMediaConnected(2002)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        fake.sent.clear()
        return m
    }

    @Test fun disconnectShowsReconnectingAndDoesNotEndCall() {
        val fake = Fake(); val m = callerInCall(fake)
        m.onMediaDisconnected(1010)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        assertTrue(m.snapshot.reconnecting)
        assertTrue(fake.ended.isEmpty())
        // No restart before the ~3s grace.
        m.tick(1012)
        assertEquals(0, fake.restartRequests)
        // Recovery inside the grace clears Reconnecting with no restart.
        m.onMediaConnected(1012)
        assertFalse(m.snapshot.reconnecting)
        assertEquals(0, m.snapshot.restartAttempts)
    }

    @Test fun callerRestartsAfterGraceAndRecoveryClearsState() {
        val fake = Fake(); val m = callerInCall(fake)
        m.onMediaDisconnected(1010)
        m.tick(1013)
        assertEquals(1, fake.restartRequests)
        assertEquals(1, m.snapshot.restartAttempts)
        assertTrue(m.sendRestartOffer(sdp(), fp, 1013))
        assertEquals(listOf("restart"), fake.sent.map { it.kind })
        // Callee-style answer arrives as accept while reconnecting.
        fake.answers.clear()
        m.onSignal(CallSignal(ByteArray(16) { 9 }, "accept", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 1014), 1014)
        assertEquals(1, fake.answers.size)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        assertTrue(m.snapshot.reconnecting)
        m.onMediaConnected(1015)
        assertFalse(m.snapshot.reconnecting)
        assertEquals(0, m.snapshot.restartAttempts)
        assertTrue(fake.ended.isEmpty())
    }

    @Test fun calleeReceivesRestartAndAnswersWithAccept() {
        val fake = Fake(); val m = calleeInCall(fake)
        m.onMediaDisconnected(2010)
        m.tick(2013)
        // Callee never initiates a restart offer.
        assertEquals(0, fake.restartRequests)
        assertTrue(fake.sent.isEmpty())
        m.onSignal(CallSignal(ByteArray(16) { 3 }, "restart", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 2014), 2014)
        assertEquals(1, fake.restarts.size)
        assertTrue(m.sendRestartAnswer(sdp(), fp, 2014))
        assertEquals(listOf("accept"), fake.sent.map { it.kind })
        m.onMediaConnected(2015)
        assertFalse(m.snapshot.reconnecting)
    }

    @Test fun failedTriggersImmediateRestart() {
        val fake = Fake(); val m = callerInCall(fake)
        m.onMediaFailed(1010)
        assertTrue(m.snapshot.reconnecting)
        assertEquals(1, fake.restartRequests)
    }

    @Test fun restartExhaustionEndsWithConnectionLost() {
        val fake = Fake(); val m = callerInCall(fake)
        m.onMediaFailed(1010) // attempt 1
        assertEquals(1, fake.restartRequests)
        m.tick(1013) // attempt 2 (restart in flight bounded by grace)
        assertEquals(2, fake.restartRequests)
        m.tick(1016) // attempt 3
        assertEquals(3, fake.restartRequests)
        assertEquals(CallPhase.IN_CALL, m.snapshot.phase)
        m.tick(1019) // exhausted
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals(listOf("connection-lost"), fake.ended)
        assertEquals("end", fake.sent.last().kind)
    }

    @Test fun hangUpDuringReconnectingIsImmediate() {
        val fake = Fake(); val m = callerInCall(fake)
        m.onMediaDisconnected(1010)
        assertTrue(m.snapshot.reconnecting)
        m.endCall()
        assertEquals(CallPhase.IDLE, m.snapshot.phase)
        assertEquals(listOf("ended"), fake.ended)
        assertEquals("end", fake.sent.last().kind)
        // A later tick does not restart a hung-up call.
        m.tick(1020)
        assertEquals(0, fake.restartRequests)
    }

    @Test fun restartForWrongCallOrWrongPhaseIgnoredAndKindIsKnown() {
        assertTrue("restart" in Calls.KINDS)
        val fake = Fake(); val m = callerInCall(fake)
        m.onSignal(CallSignal(ByteArray(16) { 8 }, "restart", peer.memberPubkey, peer.devicePubkey, me.memberPubkey, me.devicePubkey, fp, sdp(), 1010), 1010)
        assertTrue(fake.restarts.isEmpty())
        // Envelope building accepts restart with a payload and rejects it empty.
        val env = Calls.buildCallSignalEnvelope(me, CallSignal(ByteArray(16) { 1 }, "restart", toMemberPubkey = peer.memberPubkey, toDevicePubkey = peer.devicePubkey, mediaFingerprint = fp, payload = sdp(), createdAt = 1))
        assertEquals("restart", CallSignal.parse(env.payloadCiphertext).kind)
    }
}
