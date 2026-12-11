package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Call-while-in-lobby auto-leave (DECIDED Dec 10, 2026): starting an
 * outgoing call or accepting an incoming call while lobby-joined
 * leaves the lobby first (177 leave + 178 mesh teardown), with no
 * prompt, and a failed leave never blocks the call (168 proceeds).
 * JVM tests cannot run the Android view model, so the wiring is
 * pinned from the shipped sources, as in LobbyProtocolTest.
 */
class CallLobbyAutoLeaveTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile } ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun vmFunction(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("missing function $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n    fun ").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    private fun vmPrivateFunction(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("missing function $name", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n    (private fun |fun )").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    @Test fun outgoingCallLeavesLobbyBeforeCallEngineStarts() {
        val startCall = vmFunction(source("AppViewModel.kt"), "startCall")
        val leaveAt = startCall.indexOf("leaveLobbyForCall(\"outgoing\")")
        assertTrue("outgoing call must auto-leave the lobby", leaveAt >= 0)
        // The leave completes before any call engine (and thus any
        // 168 invite via startOutgoing) is created.
        assertTrue(leaveAt < startCall.indexOf("newCallEngine"))
        assertTrue(leaveAt < startCall.indexOf("engine.start"))
        assertTrue(startCall.contains("machine.startOutgoing"))
    }

    @Test fun acceptingCallLeavesLobbyBeforeAnswerEngineStarts() {
        val acceptCall = vmFunction(source("AppViewModel.kt"), "acceptCall")
        val leaveAt = acceptCall.indexOf("leaveLobbyForCall(\"incoming\")")
        assertTrue("accepting a call must auto-leave the lobby", leaveAt >= 0)
        // The leave completes before the answer engine (and thus any
        // 168 accept via acceptIncoming) is created.
        assertTrue(leaveAt < acceptCall.indexOf("newCallEngine"))
        assertTrue(leaveAt < acceptCall.indexOf("engine.start"))
        assertTrue(acceptCall.contains("machine.acceptIncoming"))
    }

    @Test fun autoLeaveIsNoPromptAndNeverBlocksTheCall() {
        val helper = vmPrivateFunction(source("AppViewModel.kt"), "leaveLobbyForCall")
        // No-op when not in the lobby, and no user prompt anywhere.
        assertTrue(helper.contains("if (!_state.value.inLobby) return"))
        assertFalse(helper.contains("callError"))
        // The real 177 leave + mesh teardown runs through the session.
        assertTrue(helper.contains("lobbySession.leave()"))
        // Failure is logged, swallowed, and local state is cleared in
        // finally so the caller proceeds with the call either way.
        assertTrue(helper.contains("proceeding with call"))
        assertTrue(helper.contains("finally"))
        assertTrue(helper.contains("inLobby = false"))
    }

    @Test fun lobbyLeaveSends177BeforeMeshTeardownAndTeardownSurvivesFailure() {
        val session = source("LobbySession.kt")
        val leaveStart = session.indexOf("suspend fun leave()")
        assertTrue(leaveStart >= 0)
        val leave = session.substring(leaveStart, session.indexOf("fun setMuted", leaveStart))
        val sendAt = leave.indexOf("LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_LEAVE)")
        val teardownAt = leave.indexOf("tearDownPeers()")
        assertTrue("leave must send the 177 leave record", sendAt >= 0)
        assertTrue("leave must tear down lobby mesh peers", teardownAt >= 0)
        assertTrue("177 leave is sent before mesh teardown", sendAt < teardownAt)
        // Teardown sits after the try/catch, so a failed 177 submit
        // still tears the mesh down instead of stranding peers.
        assertTrue(leave.indexOf("leave record failed") in 0 until teardownAt)
    }

    @Test fun decliningOrMissingACallDoesNotLeaveTheLobby() {
        val vm = source("AppViewModel.kt")
        val decline = vmFunction(vm, "declineCall")
        assertFalse(decline.contains("leaveLobbyForCall"))
        // An outgoing attempt that never resolves a peer phone returns
        // before the auto-leave, so a failed start keeps the lobby.
        val startCall = vmFunction(vm, "startCall")
        assertTrue(startCall.indexOf("deviceHex == null") < startCall.indexOf("leaveLobbyForCall(\"outgoing\")"))
        assertTrue(startCall.indexOf("return@launch") < startCall.indexOf("leaveLobbyForCall(\"outgoing\")"))
    }
}
