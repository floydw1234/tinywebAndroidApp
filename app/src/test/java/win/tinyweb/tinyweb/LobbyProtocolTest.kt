package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The real 177/178 lobby (not the bulletin group call), pinned from the shipped sources. */
class LobbyProtocolTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile } ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test fun sessionSubmitsPresenceAndSignalsAndHeartbeats() {
        val session = source("LobbySession.kt")
        assertTrue(session.contains("LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_JOIN)"))
        assertTrue(session.contains("LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_LEAVE)"))
        assertTrue(session.contains("LobbyRecords.buildPresenceEnvelope(identity, Lobby.ACTION_HEARTBEAT)"))
        assertTrue(session.contains("Lobby.HEARTBEAT_INTERVAL_SECONDS"))
        assertTrue(session.contains("LobbyRecords.buildSignalEnvelope"))
        assertTrue(session.contains("getLobbySignals"))
        assertTrue(session.contains("LobbyPairing.isOfferer"))
        assertTrue(session.contains("Lobby.MAX_OCCUPANTS - 1"))
    }

    @Test fun lobbyBarDrivesTheRealSessionNotTheGroupCall() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("vm.joinLobby()"))
        assertTrue(main.contains("vm.leaveLobby()"))
        assertTrue(main.contains("vm.setLobbyMuted(!s.lobbyMuted)"))
        assertTrue(main.contains("s.lobbyOccupants"))
        assertFalse(main.contains("The lobby rides on the family bulletin"))
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("fun joinLobby()"))
        assertTrue(vm.contains("fun leaveLobby()"))
        assertTrue(vm.contains("getLobbyPresence"))
        assertFalse(vm.contains("isLobbyGroupId"))
    }

    @Test fun realGroupCallsStillUseTheirNotes() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("GroupCalls.buildNoteEnvelope"))
        assertTrue(vm.contains("fun startGroupCall"))
        assertTrue(vm.contains("fun joinGroupCall"))
        assertTrue(vm.contains("fun leaveGroupCall"))
    }
}
