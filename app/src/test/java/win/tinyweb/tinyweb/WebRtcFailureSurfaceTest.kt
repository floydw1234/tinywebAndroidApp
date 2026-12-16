package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallIce
import java.io.File

/**
 * CL-3 terminal ICE/SDP failure surfacing. The engine, view-model, and lobby
 * session wiring needs Android/native WebRTC, which JVM tests cannot
 * execute, so the ownership wiring is pinned from the shipped sources (the
 * CallReliabilityTest pattern); the pure candidate-parse boundary is
 * exercised directly.
 */
class WebRtcFailureSurfaceTest {

    private fun source(rel: String): String {
        val candidates = listOf(File("src/main/$rel"), File("app/src/main/$rel"))
        val file = candidates.firstOrNull { it.isFile } ?: error("$rel not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun engine() = source("java/win/tinyweb/tinyweb/CallEngine.kt")
    private fun viewModel() = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
    private fun lobby() = source("java/win/tinyweb/tinyweb/LobbySession.kt")

    private fun section(src: String, from: String, to: String): String {
        val start = src.indexOf(from)
        assertTrue("missing section start: $from", start >= 0)
        val end = src.indexOf(to, start)
        assertTrue("missing section end: $to", end > start)
        return src.substring(start, end)
    }

    @Test fun engineRemoteAnswerFailureSurfacesAsTerminalMediaFailure() {
        val body = section(engine(), "fun setRemoteAnswer(", "fun addRemoteCandidate(")
        // The bare SimpleSdpObserver() swallowed onSetFailure: the call
        // spun in CONNECTING (no tick timeout) forever.
        assertFalse(body.contains("setRemoteDescription(SimpleSdpObserver()"))
        assertTrue(body.contains("object : SimpleSdpObserver()"))
        assertTrue(body.contains("override fun onSetFailure"))
        assertTrue(body.contains("remote answer setup failed"))
        assertTrue(body.contains("listener.onMediaFailure("))
        assertTrue(body.contains("Could not apply the other phone's call setup. Try again."))
    }

    @Test fun engineCandidateFailureIsLoggedAndNonTerminal() {
        val body = section(engine(), "fun addRemoteCandidate(", "fun setMuted(")
        assertTrue(body.contains("ignoring malformed remote ICE candidate"))
        assertTrue(body.contains("adding remote ICE candidate failed"))
        // A single candidate must never end the call at the engine owner.
        assertFalse(body.contains("onMediaFailure"))
        assertTrue(body.contains("Non-terminal by design"))
    }

    @Test fun malformedCandidateParsesToNullSoEngineLogPathApplies() {
        assertNull(CallIce.parse("not json"))
        assertNull(CallIce.parse(""))
        assertNotNull(CallIce.parse(CallIce.toJson("audio", 0, "candidate:1 1 udp 1 127.0.0.1 9 typ host")))
    }

    @Test fun viewModelTerminalFailuresRouteThroughSingleOwners() {
        val vm = viewModel()
        assertTrue(vm.contains("private fun failOneToOneCall(message: String)"))
        assertTrue(vm.contains("private fun failGroupPair(pair: GroupPair, message: String)"))
        // 1:1 owner: definition + engine-listener call + sync-throw call.
        assertTrue("failOneToOneCall call sites", vm.split("failOneToOneCall(").size - 1 >= 3)
        // Group owner: definition + engine listener + remote-answer catch +
        // pair connect catch + pair answer catch.
        assertTrue("failGroupPair call sites", vm.split("failGroupPair(").size - 1 >= 5)
        assertTrue(vm.contains("it.copy(callError = message)"))
        assertTrue(vm.contains("it.copy(groupCallError = message)"))
        // The old silent synchronous SDP catches are gone.
        assertFalse(vm.contains("try { callEngine?.setRemoteAnswer(sdp) } catch (e: Exception) { }"))
        assertFalse(vm.contains("try { pair.engine?.setRemoteAnswer(sdp) } catch (e: Exception) { }"))
        assertFalse(vm.contains("try { pair.engine?.createRestartOffer() } catch (e: Exception) { }"))
        assertFalse(vm.contains("try { pair.engine?.setRemoteOfferAndAnswer(sdp) } catch (e: Exception) { }"))
        assertFalse(vm.contains("try { pair.engine?.close() } catch (e: Exception) { }"))
    }

    @Test fun lobbyHasNoEmptyCatchesAndKeepsTerminalSurfaces() {
        val lobby = lobby()
        assertFalse(lobby.contains("catch (e: Exception) { }"))
        // Pre-existing terminal propagation at the lobby owner is unchanged:
        // offer/answer SDP failures log and surface via onError (lobbyError).
        assertTrue(lobby.contains("lobby: remote answer failed"))
        assertTrue(lobby.contains("lobby: answer failed"))
        assertTrue(lobby.contains("lobby: engine start failed"))
        assertTrue(lobby.contains("lobby: adding remote ICE candidate failed"))
        assertTrue(lobby.contains("lobby: adding queued remote ICE candidate failed"))
    }

    @Test fun lobbyMediaFailedIsTerminalAndDisconnectedIsNonTerminal() {
        val lobby = lobby()
        // PeerConnectionState.FAILED/CLOSED maps to onMediaFailed, not
        // onMediaFailure (CallEngine.peerObserver). In the lobby it must
        // be terminal at this owner: log with peer, surface via the
        // existing lobby error, and disconnect so poll() can recreate
        // the peer instead of connect() early-returning on it forever.
        assertFalse(lobby.contains("override fun onMediaFailed() {}"))
        val failed = section(lobby, "override fun onMediaFailed()", "override fun onMediaFailure")
        assertTrue(failed.contains("lobby: media failed (ICE FAILED) peer="))
        assertTrue(failed.contains("onError(\"Lobby voice hit a problem"))
        assertTrue(failed.contains("disconnect(peerHex)"))
        // DISCONNECTED is transient and stays non-terminal in the lobby:
        // named in a comment + log line, with no error surface or teardown.
        assertFalse(lobby.contains("override fun onMediaDisconnected() {}"))
        assertTrue(lobby.contains("Non-terminal: DISCONNECTED is transient"))
        val disconnected = section(lobby, "override fun onMediaDisconnected()", "// Terminal at the lobby owner")
        assertTrue(disconnected.contains("lobby: media disconnected (non-terminal"))
        assertTrue(disconnected.contains("peer="))
        assertFalse(disconnected.contains("onError"))
        assertFalse(disconnected.contains("disconnect("))
    }

    @Test fun callSectionEmptyCatchesAreNamedNonTerminalOrOwners() {
        val vm = viewModel()
        // Every former empty catch on the 1:1/group/lobby call paths now
        // either propagates through a fail owner or logs with its operation.
        val markers = listOf(
            "call: applying remote answer failed",
            "group call: applying remote answer failed",
            "call: adding remote ICE candidate failed",
            "group call: adding remote ICE candidate failed",
            "group call: create restart offer failed",
            "group call: applying restart offer failed",
            "group call: pair connect failed",
            "group call: pair answer failed",
            "lobby: leave failed",
        )
        for (marker in markers) {
            assertTrue("missing failure log: $marker", vm.contains(marker))
        }
        assertEquals(true, vm.contains("Non-terminal per attempt"))
    }
}
