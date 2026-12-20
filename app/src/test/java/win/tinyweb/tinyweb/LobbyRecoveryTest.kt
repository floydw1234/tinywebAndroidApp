package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The voice lobby recovers or says it is out, never shows joined when
 * dropped (mirrors iOS `LobbySession`). The rules are [LobbyStanding]
 * and [LobbyJoinTimes]; the wiring is pinned from the shipped sources,
 * since JVM tests cannot run WebRTC.
 */
class LobbyRecoveryTest {

    @Test fun listedStays() {
        val standing = LobbyStanding()
        assertEquals(LobbyStanding.Step.STAY, standing.listed(true))
        assertEquals(LobbyStanding.Step.STAY, standing.listed(true))
        assertFalse(standing.isComingBack)
    }

    @Test fun missingOnceComesBackMissingTwiceDrops() {
        val standing = LobbyStanding()
        assertEquals(LobbyStanding.Step.COME_BACK, standing.listed(false))
        assertTrue(standing.isComingBack)
        assertEquals(LobbyStanding.Step.DROP, standing.listed(false))
    }

    @Test fun backOnTheListStartsCountingAgain() {
        val standing = LobbyStanding()
        assertEquals(LobbyStanding.Step.COME_BACK, standing.listed(false))
        assertEquals(LobbyStanding.Step.STAY, standing.listed(true))
        assertEquals(LobbyStanding.Step.COME_BACK, standing.listed(false))
    }

    @Test fun aNewVisitForgetsTheLastOne() {
        val standing = LobbyStanding()
        standing.listed(false)
        standing.reset()
        assertEquals(LobbyStanding.Step.COME_BACK, standing.listed(false))
    }

    @Test fun heartbeatFailuresDropOnlyAfterAWholeLifetimeUnheard() {
        val standing = LobbyStanding(lifetimeMillis = 60_000)
        standing.heard(1_000_000)
        assertFalse(standing.heartbeatFailedDrops(1_020_000))
        assertFalse(standing.heartbeatFailedDrops(1_059_999))
        assertTrue(standing.heartbeatFailedDrops(1_060_000))
        standing.heard(1_060_000)
        assertFalse(standing.heartbeatFailedDrops(1_080_000))
    }

    private val low = "0".repeat(63) + "1"
    private val high = "f".repeat(64)

    @Test fun aPeerWhoSteppedInAgainIsOfferedAfreshByTheOfferer() {
        val joins = LobbyJoinTimes()
        // First sighting of their join while we already hold a voice.
        assertTrue(joins.startOver(low, high, "join", 100, haveVoice = true))
        // Same join: nothing to do.
        assertFalse(joins.startOver(low, high, "join", 100, haveVoice = true))
        // Heartbeats are not a new visit.
        assertFalse(joins.startOver(low, high, "heartbeat", 120, haveVoice = true))
        // A newer join: their app restarted.
        assertTrue(joins.startOver(low, high, "join", 200, haveVoice = true))
    }

    @Test fun theAnswererWaitsForTheNewOfferAndNoVoiceMeansNothingToHangUp() {
        val joins = LobbyJoinTimes()
        assertFalse(joins.startOver(high, low, "join", 100, haveVoice = true))
        assertFalse(joins.startOver(high, low, "join", 200, haveVoice = true))
        assertFalse(joins.startOver(low, high, "join", 300, haveVoice = false))
        assertFalse(joins.startOver(low, high, "join", 300, haveVoice = true))
        joins.forget(high)
        assertTrue(joins.startOver(low, high, "join", 300, haveVoice = true))
    }

    private fun source(fileName: String): String {
        val file = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        ).firstOrNull { it.isFile } ?: error("$fileName not found")
        return file.readText()
    }

    private fun section(src: String, from: String, to: String): String {
        val start = src.indexOf(from)
        assertTrue("missing $from", start >= 0)
        val end = src.indexOf(to, start + from.length)
        assertTrue("missing $to after $from", end > start)
        return src.substring(start, end)
    }

    @Test fun pollStepsBackInOnceThenDrops() {
        val session = source("LobbySession.kt")
        val poll = section(session, "suspend fun poll(", "private suspend fun comeBack()")
        assertTrue(poll.contains("asked != visit"))
        assertTrue(poll.contains("standing.listed(listed)"))
        assertTrue(poll.contains("LobbyStanding.Step.DROP -> { drop(DROPPED_MESSAGE); return }"))
        assertTrue(poll.contains("LobbyStanding.Step.COME_BACK -> { comeBack(); return }"))
        assertTrue(poll.contains("joinTimes.startOver("))
        val comeBack = section(session, "private suspend fun comeBack()", "private fun drop(")
        assertTrue(comeBack.indexOf("tearDownPeers()") < comeBack.indexOf("enter(client, identity)"))
        assertTrue(comeBack.contains("if (visit == mine) drop(DROPPED_MESSAGE)"))
        assertTrue(comeBack.contains("sayGoodbye(client, identity)"))
    }

    @Test fun droppingEndsEverythingAndTellsTheScreen() {
        val session = source("LobbySession.kt")
        val drop = section(session, "private fun drop(", "private suspend fun sayGoodbye(")
        assertTrue(drop.contains("isJoined = false"))
        assertTrue(drop.contains("heartbeatJob?.cancel()"))
        assertTrue(drop.contains("tearDownPeers()"))
        assertTrue(drop.indexOf("tearDownPeers()") < drop.indexOf("onDropped(message)"))
        val controller = source("LobbyController.kt")
        val dropped = section(controller, "onDropped = { message ->", "},")
        assertTrue(dropped.contains("inLobby = false"))
        assertTrue(dropped.contains("lobbyError = message"))
        assertTrue(controller.contains("lobbySession.poll(occupants, visit)"))
        assertTrue(controller.indexOf("val visit = lobbySession.visit") < controller.indexOf("getLobbyPresence(id)"))
    }

    @Test fun heartbeatsDropAfterALifetimeUnheardAndGoToTheJoinedBox() {
        val beat = section(source("LobbySession.kt"), "private suspend fun sendHeartbeat()", "private suspend fun ingestSignals()")
        assertTrue(beat.contains("joinedIdentity ?: return"))
        assertTrue(beat.contains("joinedClient ?: return"))
        assertTrue(beat.contains("if (visit == mine) standing.heard(now())"))
        assertTrue(beat.contains("standing.heartbeatFailedDrops(now())"))
        assertTrue(beat.contains("drop(DROPPED_MESSAGE)"))
    }

    @Test fun joiningSkipsSignalsLeftFromAnEarlierVisit() {
        val enter = section(source("LobbySession.kt"), "private suspend fun enter(", "suspend fun leave()")
        assertTrue(enter.indexOf("getLobbySignals(identity)") < enter.indexOf("Lobby.ACTION_JOIN"))
        assertTrue(enter.contains("processedSignalKeys.add(it.dedupeKey)"))
        assertTrue(enter.contains("standing.heard(now())"))
    }

    @Test fun offersBeforeCandidatesAndAStartedOverPeerIsHungUp() {
        val session = source("LobbySession.kt")
        val ingest = section(session, "private suspend fun ingestSignals()", "private suspend fun handle(")
        assertTrue(ingest.contains("fresh.filter { it.kind != Lobby.KIND_ICE } + fresh.filter { it.kind == Lobby.KIND_ICE }"))
        val offer = section(session, "Lobby.KIND_OFFER -> {", "Lobby.KIND_ANSWER -> {")
        assertTrue(offer.contains("if (peers[peerHex]?.remoteSet == true) disconnect(peerHex)"))
        assertTrue(offer.contains("if (peers[peerHex]?.engine == null) connect(peerHex, asAnswerer = true)"))
        val answer = section(session, "Lobby.KIND_ANSWER -> {", "Lobby.KIND_ICE -> {")
        assertTrue(answer.indexOf("if (peer.remoteSet)") < answer.indexOf("setRemoteAnswer"))
        assertTrue(answer.contains("disconnect(peerHex)"))
    }
}
