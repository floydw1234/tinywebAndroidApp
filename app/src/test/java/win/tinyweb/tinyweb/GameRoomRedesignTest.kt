package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeHttpException
import java.io.File
import java.net.ConnectException

/** Game Room redesign (Nov 27, 2026): Android mirror of the reviewed iOS layout. */
class GameRoomRedesignTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  private fun section(source: String, name: String): String {
    val start = source.indexOf("private fun $name")
    assertTrue("missing composable $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n(private fun |@Composable\nprivate fun |private data class |private val )").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  private fun vmFunction(source: String, name: String): String {
    val start = source.indexOf("fun $name")
    assertTrue("missing function $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n    fun ").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  @Test
  fun gameRoomOrdersSectionsMostAliveFirst() {
    val room = section(source("MainActivity.kt"), "GameRoomScreen")
    val table = room.indexOf("\"On the table\"")
    val shelf = room.indexOf("\"Game shelf\"")
    val group = room.indexOf("\"Group events\"")
    val picker = room.indexOf("\"What is the cup played at?\"")
    val trophy = room.indexOf("TrophyShelf(vm, s)")
    val lobby = room.indexOf("\"Voice lobby\"")
    assertTrue(table >= 0 && shelf > table && group > shelf && picker > group && trophy > picker && lobby > trophy)
  }

  @Test
  fun shelfHasExactlyTenTilesAndNoSetOutTextInGameRoom() {
    val main = source("MainActivity.kt")
    val tilesStart = main.indexOf("private val gameShelfTiles")
    assertTrue(tilesStart >= 0)
    val tiles = main.substring(tilesStart, main.indexOf("private fun GameRoomLobbyBar", tilesStart))
    assertEquals(10, Regex("GameShelfTile\\(").findAll(tiles).count())
    listOf(
      "checkers" to "Checkers", "chess" to "Chess", "connectfour" to "Connect Four",
      "dominoes" to "Dominoes", "backgammon" to "Backgammon", "battleship" to "Battleship",
      "crazyeights" to "Crazy Eights", "telephone" to "Drawing Telephone", "pictionary" to "Pictionary",
      "yahtzee" to "Yahtzee",
    ).forEach { (kind, name) ->
      assertTrue(tiles.contains("\"$kind\", \"$name\""))
    }
    listOf(
      "2 players · 10 min", "2 players · 20 min", "2 players · 5 min", "2–4 players · 15 min",
      "2 players · 15 min", "2–5 players · 10 min", "4+ players · 15 min", "2–6 players · 20 min",
    ).forEach { assertTrue(tiles.contains(it)) }
    assertFalse(tiles.contains("charades"))
    val room = section(main, "GameRoomScreen")
    assertTrue(room.contains("\"Tap one to set it out\""))
    assertFalse(room.contains("\"Set out"))
    assertFalse(room.contains("Set out "))
  }

  @Test
  fun tableCardsShowPlayOrWatchOnOpenMatchAction() {
    val row = section(source("MainActivity.kt"), "GameTableRow")
    assertTrue(row.contains("vm.games.openGame(g.gameIdHex)"))
    assertTrue(row.contains("if (iPlay) \"Play\" else \"Watch\""))
    assertTrue(row.contains("gameStatusText(s, g)"))
  }

  @Test
  fun groupEventsAreSlimTilesSeparateFromShelf() {
    val room = section(source("MainActivity.kt"), "GameRoomScreen")
    assertTrue(room.contains("\"Tournament\""))
    assertTrue(room.contains("\"Family cup\""))
    assertTrue(room.contains("\"Trivia night\""))
    assertTrue(room.contains("\"Group quiz\""))
    assertTrue(room.contains("clickable { pickingTournamentKind = true }"))
    assertTrue(room.contains("clickable { pickingFor = \"trivia\" }"))
    assertTrue(room.contains("RoundedCornerShape(16.dp)"))
  }

  @Test
  fun trophyShelfIsCompactWithDetailScreen() {
    val main = source("MainActivity.kt")
    val compact = section(main, "TrophyShelf")
    assertTrue(compact.contains("\"See all\""))
    assertTrue(compact.contains("vm.games.openTrophyShelf()"))
    assertFalse(compact.contains("recentResults"))
    val data = section(main, "trophyShelfData")
    assertTrue(data.contains("leads the family cup"))
    val detail = section(main, "TrophyShelfDetailScreen")
    assertTrue(detail.contains("data.lines"))
    assertTrue(detail.contains("data.recentResults"))
    assertTrue(detail.contains("vm.games.backToRoom()"))
    val vm = source("GamesController.kt")
    assertTrue(vm.contains("fun openTrophyShelf()"))
    assertTrue(vm.contains("Screen.TROPHY_SHELF"))
    assertTrue(source("Navigation.kt").contains("Screen.TROPHY_SHELF -> BackAction.OpenGameRoom"))
  }

  @Test
  fun lobbyBarIsSlimAndExplanationShowsOnlyUntilFirstJoin() {
    val main = source("MainActivity.kt")
    val room = section(main, "GameRoomScreen")
    assertTrue(room.contains("hasJoinedLobbyOnce"))
    assertTrue(room.contains("if (!hasJoinedLobbyOnce)"))
    assertTrue(room.contains("Step in and talk while you play — a standing room, not a call. It never rings anyone."))
    assertTrue(room.contains("GameRoomLobbyBar(vm, s)"))
    val bar = section(main, "GameRoomLobbyBar")
    assertTrue(bar.contains("\"Quiet right now\""))
    assertTrue(bar.contains("\"In the lobby:"))
    assertTrue(bar.contains("Text(\"Join\")"))
    assertTrue(bar.contains("vm.joinLobby()"))
    assertFalse(bar.contains("joinGroupCall"))
    assertTrue(source("FamilyStore.kt").contains("hasJoinedLobbyOnce"))
    val vm = source("AppViewModel.kt")
    val mark = vmFunction(vm, "markLobbyJoinedOnce")
    assertFalse(mark.contains("bulletin"))
    assertTrue(mark.contains("copy(hasJoinedLobbyOnce = true)"))
    assertTrue(vmFunction(vm, "joinLobby").contains("markLobbyJoinedOnce()"))
    assertFalse(vmFunction(vm, "startGroupCall").contains("markLobbyJoinedOnce"))
    assertFalse(vmFunction(vm, "joinGroupCall").contains("markLobbyJoinedOnce"))
  }

  @Test
  fun lobbyStaysInTheRoomAndRealGroupCallKeepsItsScreen() {
    // The lobby is its own 177/178 session state, never a group call.
    val inLobby = UiState(inLobby = true, lobbyOccupants = listOf(win.tinyweb.wire.NodeLobbyOccupant("aa", "dd")))
    assertTrue(inLobby.inLobby)
    assertFalse(inLobby.inGroupCall)
    assertFalse(showsGroupCallOverlay(inLobby))
    val realCall = UiState(
      inGroupCall = true, groupCallGroupIdHex = "g9", groupCallMinimized = false,
    )
    assertTrue(showsGroupCallOverlay(realCall))
    assertFalse(showsGroupCallOverlay(realCall.copy(groupCallMinimized = true)))
    assertFalse(showsGroupCallOverlay(realCall.copy(inGroupCall = false)))
    // No bulletin-group facade remains in the shipped sources.
    val vmSrc = source("AppViewModel.kt")
    assertFalse(vmSrc.contains("isLobbyGroupId"))
    assertFalse(vmSrc.contains("lobbyRouteForGroup"))
    assertFalse(vmSrc.contains("fun isLobbyCall"))
    val main = source("MainActivity.kt")
    assertTrue(main.contains("if (showsGroupCallOverlay(s)) GroupCallOverlay(vm, s)"))
    val bar = section(main, "LobbyBar")
    assertTrue(bar.contains("\"In the voice lobby\""))
    assertTrue(bar.contains("\"Unmute\" else \"Mute\""))
    assertTrue(bar.contains("\"Leave\""))
    assertFalse(bar.contains("Show call"))
    assertFalse(bar.contains("setGroupCallMinimized(false)"))
    val roomBar = section(main, "GameRoomLobbyBar")
    assertTrue(roomBar.contains("\"Someone is in the lobby\""))
    assertTrue(roomBar.contains("\"In the lobby:"))
    // The in-lobby bar carries the audio-route selector and the
    // named occupant line; it never reopens a call surface.
    assertTrue(bar.contains("lobbyRouteLabel(s.lobbyAudioRoute)"))
    assertTrue(bar.contains("vm.setLobbyAudioRoute(route)"))
    assertTrue(bar.contains("\"In the lobby:"))
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("fun setLobbyAudioRoute"))
    assertTrue(vm.contains("lobbySession.setAudioRoute"))
    assertTrue(source("LobbySession.kt").contains("LobbyRecords.buildPresenceEnvelope"))
    assertTrue(source("LobbySession.kt").contains("LobbyRecords.buildSignalEnvelope"))
    val engine = source("CallEngine.kt")
    assertTrue(engine.contains("fun setLobbyAudioRoute"))
    assertTrue(engine.contains("lobbyRoute: CallAudioPolicy.LobbyAudioRoute? = null"))
    // The real video/group call screens keep their own speaker toggle.
    assertTrue(main.contains("if (s.callSpeakerOn) \"Speaker on\" else \"Speaker off\""))
  }

  @Test
  fun everySetOutSiteRoutesThroughNamedGameErrorHelper() {
    val vm = source("GamesController.kt")
    assertTrue(vm.contains("private fun surfaceSetOutError"))
    assertTrue(vm.contains("setOutErrorMessage(error, gameName)"))
    assertEquals(7, Regex("runSetOut\\(").findAll(vm).count())
    assertTrue(vmFunction(vm, "setOutTelephone").contains("runSetOut(\"Drawing Telephone\")"))
    assertTrue(vmFunction(vm, "setOutTrivia").contains("runSetOut(\"Trivia night\")"))
    assertTrue(vmFunction(vm, "setOutPromptGame").contains("runSetOut(gameKindTitle(kind))"))
    assertTrue(vmFunction(vm, "setOutTournament").contains("runSetOut(\"Tournament\")"))
    assertTrue(vmFunction(vm, "setOutYahtzee").contains("runSetOut(\"Yahtzee\")"))
    val generic = vm.substring(vm.indexOf("private fun setOut(gameKind"))
    assertTrue(generic.lineSequence().first().contains("runSetOut(gameKindTitle(gameKind))"))
    listOf("setOutTelephone", "setOutTrivia", "setOutPromptGame", "setOutTournament").forEach { name ->
      assertFalse(vmFunction(vm, name).contains("run {"))
    }
  }

  @Test
  fun setOutErrorMessageNamesTheGameInPlainWords() {
    assertEquals(
      "Chess didn't set out — the box didn't answer.",
      setOutErrorMessage(NodeHttpException("games", 500, ""), "Chess"),
    )
    assertEquals(
      "Checkers didn't set out — the family box can't be reached.",
      setOutErrorMessage(ConnectException("refused"), "Checkers"),
    )
    assertEquals(
      "Chess didn't set out — this phone isn't part of the family yet.",
      setOutErrorMessage(NodeHttpException("games", 403, ""), "Chess"),
    )
    assertEquals(
      "Chess didn't set out — something went wrong.",
      setOutErrorMessage(IllegalStateException("broken {pipe}"), "Chess"),
    )
    assertEquals(
      "Chess didn't set out — the table is busy.",
      setOutErrorMessage(NodeHttpException("games", 400, "{\"error\":\"The table is busy.\"}"), "Chess"),
    )
  }
}
