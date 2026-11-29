package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Kitchen RSVP wiring: section in the event card, state refresh, posting. */
class EventRsvpsUiTest {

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
  fun kitchenEventCardShowsAnswerSection() {
    val kitchen = section(source("MainActivity.kt"), "KitchenScreen")
    assertTrue(kitchen.contains("EventRsvpSection"))
    val rsvp = section(source("MainActivity.kt"), "EventRsvpSection")
    assertTrue(rsvp.contains("\"Going\""))
    assertTrue(rsvp.contains("\"Not going\""))
    assertTrue(rsvp.contains("No answers yet."))
    assertTrue(rsvp.contains("Answers aren't available right now."))
    assertTrue(rsvp.contains("vm.postRsvp"))
  }

  @Test
  fun viewModelRefreshesAnswersWithEventsAndAfterPosting() {
    val vm = source("AppViewModel.kt")
    assertTrue(vmFunction(vm, "loadEvents").contains("loadRsvpsForEvents"))
    assertTrue(vmFunction(vm, "postRsvp").contains("submitEventRsvp"))
    assertTrue(vmFunction(vm, "postRsvp").contains("loadRsvpsForEvent"))
    assertTrue(vm.contains("rsvpsByEvent"))
    assertTrue(vm.contains("rsvpErrorsByEvent"))
    assertTrue(vm.contains("rsvpPostingEventIds"))
  }

  @Test
  fun clientFetchesAndPostsRsvpsOnTheBoxContract() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("/events/rsvps"))
    assertTrue(client.contains("fun eventRsvps"))
    assertTrue(client.contains("fun submitEventRsvp"))
    assertTrue(client.contains("\"member_pubkey\""))
    assertTrue(client.contains("\"device_pubkey\""))
    assertTrue(client.contains("\"updated_at\""))
  }
}
