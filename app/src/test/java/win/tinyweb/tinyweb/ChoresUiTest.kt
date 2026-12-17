package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Kitchen chore chart wiring: placement, viewer-correct actions, add-a-chore flow. */
class ChoresUiTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  private fun wireSource(fileName: String): String {
    val candidates = listOf(
      File("../wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
      File("wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  private fun section(source: String, name: String): String {
    val start = source.indexOf("private fun $name")
    assertTrue("missing composable $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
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
  fun kitchenShowsChoreChartNextToCalendarWithoutMovingIt() {
    val main = source("MainActivity.kt")
    val kitchen = section(main, "KitchenScreen")
    assertTrue(kitchen.contains("ChoreChartSection"))
    // The chart sits on the fridge before the calendar events list; the calendar itself stays put.
    assertTrue(kitchen.indexOf("ChoreChartSection") < kitchen.indexOf("items(s.events"))
    assertTrue(kitchen.contains("EventRsvpSection"))
    val chart = section(main, "ChoreChartSection")
    assertTrue(chart.contains("\"Chore chart\""))
    assertTrue(chart.contains("No chores yet — the chart is clear."))
    assertTrue(chart.contains("Chores couldn't load:"))
    assertTrue(chart.contains("Couldn't refresh the chart:"))
  }

  @Test
  fun choreRowShowsPlainWordsAndViewerCorrectActions() {
    val row = section(source("MainActivity.kt"), "ChoreRow")
    assertTrue(row.contains("vm.choreKidName"))
    assertTrue(row.contains("chore.stateLabel"))
    assertTrue(row.contains("repeatKind.chartLabel"))
    assertTrue(row.contains("\"Mark done\""))
    assertTrue(row.contains("vm.isMyChore(chore) && chore.state == \"open\""))
    assertTrue(row.contains("\"Confirm\""))
    assertTrue(row.contains("\"Send back\""))
    assertTrue(row.contains("vm.iAmHouseholdParent() && chore.state == \"awaiting_confirmation\""))
    assertTrue(row.contains("vm.deleteChore"))
    assertTrue(row.contains("\"Delete \${chore.title}\""))
  }

  @Test
  fun parentsGetAddAChoreFlow() {
    val chart = section(source("MainActivity.kt"), "ChoreChartSection")
    assertTrue(chart.contains("vm.iAmHouseholdParent()"))
    assertTrue(chart.contains("\"Add a chore\""))
    assertTrue(chart.contains("AddChoreDialog"))
    val dialog = section(source("MainActivity.kt"), "AddChoreDialog")
    assertTrue(dialog.contains("\"Title\""))
    assertTrue(dialog.contains("\"Who is it for?\""))
    assertTrue(dialog.contains("\"How often?\""))
    assertTrue(dialog.contains("No family members to choose from yet."))
    assertTrue(dialog.contains("ChoreRepeat.entries"))
    assertTrue(dialog.contains("pickerLabel"))
    assertTrue(dialog.contains("vm.createChore"))
  }

  @Test
  fun viewModelKeepsLastGoodChartAndClearsOnFamilySwitch() {
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("val chores: List<NodeChore>"))
    assertTrue(vm.contains("val choresError: String?"))
    assertTrue(vm.contains("val choreNotice: String?"))
    assertTrue(vm.contains("val familyRoles: List<NodeFamilyRole>"))
    val load = vmFunction(vm, "loadChoresInternal")
    assertTrue(load.contains("client().chores"))
    assertTrue(load.contains("choresError = HumanError.forThrowable(e)"))
    assertTrue(vmFunction(vm, "openKitchen").contains("loadChores"))
    assertTrue(vmFunction(vm, "loadHouseInternal").contains("loadChoresThrowing"))
    // Switch clearing is owned by FamilyStateManifest (was SettingsScoping).
    val scoping = source("FamilyStateManifest.kt")
    assertTrue(scoping.contains("chores = emptyList()"))
    assertTrue(scoping.contains("choresError = null"))
    assertTrue(scoping.contains("familyRoles = emptyList()"))
  }

  @Test
  fun viewModelPostsActionsAndRefreshesAfterEach() {
    val vm = source("AppViewModel.kt")
    assertTrue(vmFunction(vm, "createChore").contains("submitChoreDefinition"))
    assertTrue(vmFunction(vm, "createChore").contains("Give the chore a name first."))
    assertTrue(vmFunction(vm, "createChore").contains("Only parents can add chores."))
    assertTrue(vmFunction(vm, "markChoreDone").contains("MARK_DONE"))
    assertTrue(vmFunction(vm, "confirmChore").contains("CONFIRM"))
    assertTrue(vmFunction(vm, "reopenChore").contains("REOPEN"))
    assertTrue(vmFunction(vm, "deleteChore").contains("DELETE"))
    val post = vmFunction(vm, "postChoreUpdate")
    assertTrue(post.contains("submitChoreUpdate"))
    assertTrue(post.contains("loadChoresInternal"))
    assertTrue(post.contains("Only parents can check chores."))
    assertTrue(post.contains("can mark this chore done."))
  }

  @Test
  fun clientFetchesAndPostsChoresOnTheBoxContract() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun chores"))
    assertTrue(client.contains("\"/chores\""))
    assertTrue(client.contains("fun submitChoreDefinition"))
    assertTrue(client.contains("fun submitChoreUpdate"))
    assertTrue(client.contains("fun familyRoles"))
    assertTrue(client.contains("\"/family/roles\""))
    assertTrue(client.contains("\"chore_id\""))
    assertTrue(client.contains("\"kid_pubkey\""))
    assertTrue(client.contains("\"creator_pubkey\""))
    val chores = wireSource("Chores.kt")
    assertTrue(chores.contains("CHORE_DEFINITION"))
    assertTrue(chores.contains("CHORE_UPDATE"))
    assertTrue(chores.contains("ByteArray(24)"))
  }
}
