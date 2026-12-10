package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.GroupCalls
import java.io.File

/** K30 app-side group-call wiring that JVM tests cannot execute, pinned from the shipped sources. */
class GroupCallTest {

    private fun source(rel: String): String {
        val candidates = listOf(File("src/main/$rel"), File("app/src/main/$rel"))
        val file = candidates.firstOrNull { it.isFile } ?: error("$rel not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test fun groupCallStartsOutOfCallByDefault() {
        val s = UiState()
        assertFalse(s.inGroupCall)
        assertTrue(s.groupCallTiles.isEmpty())
        assertTrue(s.groupCallLiveByGroup.isEmpty())
        assertTrue(s.groupCallSummaries.isEmpty())
    }

    @Test fun systemBackNeverLeavesAGroupCall() {
        assertEquals(BackAction.Ignore, backActionFor(UiState(screen = Screen.CHAT, inGroupCall = true)))
        assertEquals(BackAction.Ignore, backActionFor(UiState(screen = Screen.LIVING_ROOM, inGroupCall = true)))
        // Without a live group call the normal up-one-level rule stands.
        assertEquals(BackAction.GoHouse, backActionFor(UiState(screen = Screen.LIVING_ROOM)))
    }

    @Test fun viewModelPostsNotesAndRunsPairwiseMesh() {
        val vm = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
        assertTrue(vm.contains("KIND_STARTED"))
        assertTrue(vm.contains("KIND_JOINED"))
        assertTrue(vm.contains("KIND_LEFT"))
        assertTrue(vm.contains("KIND_ENDED"))
        assertTrue(vm.contains("GroupCallMesh.desiredPairs"))
        assertTrue(vm.contains("routeGroupSignalRow"))
        assertTrue(vm.contains("GroupCalls.FULL_MESSAGE"))
        assertTrue(vm.contains("fetchRelayServers"))
        // Pair machines reuse the 1:1 machinery, per pair.
        assertTrue(vm.contains("CallStateMachine"))
        assertTrue(vm.contains("newGroupPairEngine"))
        // Group calls never ring: pair invites are auto-answered in the pair listener.
        assertTrue(vm.contains("Group calls never ring"))
    }

    @Test fun roomShowsJoinBannerFullMessageAndSummary() {
        val ui = source("java/win/tinyweb/tinyweb/MainActivity.kt")
        assertTrue(ui.contains("Group call going on — Join"))
        // One Join only: creating a call is never offered
        // as its own action (William, Nov 20, 2026).
        assertFalse(ui.contains("Start group call"))
        assertTrue(ui.contains("GroupCalls.FULL_MESSAGE"))
        assertTrue(ui.contains("groupCallSummaries"))
        assertEquals("Group call · 24 min · 3 people", GroupCalls.summaryLine(24 * 60, 3))
    }

    @Test fun groupCallScreenIsAGridWithNamesAndControls() {
        val ui = source("java/win/tinyweb/tinyweb/MainActivity.kt")
        assertTrue(ui.contains("GroupCallOverlay"))
        assertTrue(ui.contains("groupCallTiles"))
        assertTrue(ui.contains("setGroupCallMuted"))
        // Group calls are voice-only (William, Nov 20,
        // 2026): the group screen offers no camera control
        // and does not bind WebRTC video renderers.
        assertFalse(ui.contains("setGroupCallCameraOn"))
        assertFalse(ui.contains("bindGroupCallLocalRenderer"))
        assertTrue(ui.contains("leaveGroupCall"))
        assertTrue(ui.contains("End for everyone"))
    }

    @Test fun groupPairEnginesStartVoiceOnly() {
        val vm = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
        assertTrue(vm.contains("groupPairIsVideo"))
        assertTrue(vm.contains("engine.start(groupPairIsVideo, answering = false, iceServers = groupCallRelayServers)"))
        assertTrue(vm.contains("engine.start(groupPairIsVideo, answering = true, iceServers = groupCallRelayServers)"))
        assertFalse(vm.contains("engine.start(true, answering = false, iceServers = groupCallRelayServers)"))
        // Real group pairs never carry the lobby audio route: the lobby is its own 177/178 session.
        assertFalse(vm.contains("lobbyRouteForGroup"))
    }

    @Test fun capMessageNamesSixPeople() {
        assertTrue(GroupCalls.FULL_MESSAGE.contains("6 people"))
        assertEquals(6, GroupCalls.MAX_PARTICIPANTS)
    }
}
