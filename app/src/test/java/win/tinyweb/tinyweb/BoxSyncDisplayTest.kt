package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BoxSyncDisplayTest {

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
    val next = Regex("\n(private fun |@Composable\nprivate fun )").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  @Test
  fun utilityRoomShowsBoxSyncSection() {
    val settings = section(source("MainActivity.kt"), "SettingsScreen")
    assertTrue(settings.contains("BoxSyncSection"))
    val boxSync = section(source("MainActivity.kt"), "BoxSyncSection")
    assertTrue(boxSync.contains("Box sync"))
    assertTrue(boxSync.contains("No other boxes yet."))
    assertTrue(boxSync.contains("This box holds"))
  }

  @Test
  fun viewModelLoadsSyncWhenUtilityRoomOpens() {
    val vm = source("AppViewModel.kt")
    val open = vmFunction(vm, "openSettings")
    assertTrue(open.contains("loadSyncStatus()"))
    assertTrue(vm.contains("fun loadSyncStatus()"))
    assertTrue(vm.contains("Couldn't reach the box to check sync."))
  }

  private fun vmFunction(source: String, name: String): String {
    val start = source.indexOf("fun $name")
    assertTrue("missing function $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n    fun ").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }
}