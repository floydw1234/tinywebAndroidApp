package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Yahtzee (mirror iPhone a54d654): shelf, picker, board and ViewModel wiring. */
class YahtzeeUiTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  @Test
  fun shelfPickerAndMatchMirrorIPhoneWording() {
    val main = source("MainActivity.kt")
    assertTrue(main.contains("GameShelfTile(\"yahtzee\", \"Yahtzee\", \"2–6 players · 20 min\")"))
    assertTrue(main.contains("\"yahtzee\" -> \"Yahtzee\""))
    assertTrue(main.contains("Who's rolling? Pick at least one other player — up to six can sit at the table."))
    assertTrue(main.contains("\"Start Yahtzee\""))
    assertTrue(main.contains("vm.setOutYahtzee(chosen)"))
    assertTrue(main.contains("\"yahtzee\" -> YahtzeeBoard(vm, s, g)"))
    // Board wording from YahtzeeBoardView.
    assertTrue(main.contains("This game did not fold — the scorecards are lost, but the company is still good."))
    assertTrue(main.contains("wins!"))
    assertTrue(main.contains("A tie at the top — the glory is shared."))
    assertTrue(main.contains("This game was resigned."))
    assertTrue(main.contains("Tap dice to hold them, then roll again."))
    assertTrue(main.contains("Roll the dice to start your turn."))
    assertTrue(main.contains("Score this roll"))
    assertTrue(main.contains("Joker: score the matching upper box"))
    assertTrue(main.contains("Yahtzee bonus chips"))
    assertTrue(main.contains("vm.rollYahtzee(g, rollDice, holdMask)"))
    assertTrue(main.contains("vm.scoreYahtzee(g, category)"))
  }

  @Test
  fun viewModelMirrorsAppModelYahtzee() {
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("fun setOutYahtzee(opponents: List<NodeUser>) = runSetOut(\"Yahtzee\")"))
    assertTrue(vm.contains("gameKind = win.tinyweb.wire.Yahtzee.GAME_KIND"))
    assertTrue(vm.contains("fun rollYahtzee(game: win.tinyweb.wire.FoldedGame, dice: List<Int>, holdMask: Int)"))
    assertTrue(vm.contains("win.tinyweb.wire.Yahtzee.encodeRoll(dice, holdMask)"))
    assertTrue(vm.contains("fun scoreYahtzee(game: win.tinyweb.wire.FoldedGame, category: Int)"))
    assertTrue(vm.contains("win.tinyweb.wire.Yahtzee.encodeScore(category)"))
  }
}
