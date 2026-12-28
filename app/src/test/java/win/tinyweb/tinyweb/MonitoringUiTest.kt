package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.FlexibleID
import win.tinyweb.wire.MonitoringChat
import win.tinyweb.wire.MonitoringChatRow
import win.tinyweb.wire.MonitoringEnvelope
import win.tinyweb.wire.MonitoringFlag
import win.tinyweb.wire.MonitoringLogic
import win.tinyweb.wire.MonitoringRecord
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.VisibilityLevel
import java.io.File

/** Monitoring (A2/A3) UI-state helpers + Utility Room / thread wiring. */
class MonitoringUiTest {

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

  private val kid = "a".repeat(64)
  private val digest = "c".repeat(64)
  private val groupHex = "abcd"

  private fun record(id: Long, messageId: String): MonitoringRecord =
    MonitoringRecord(id, messageId, groupHex, kid, null, 1764800000L, MonitoringEnvelope(senderPubkey = kid))

  @Test
  fun badgeCountIsCaseInsensitiveAndZeroWhenAbsent() {
    val counts = mapOf(kid to 3)
    assertEquals(3, monitoringBadgeCount(counts, kid.uppercase()))
    assertEquals(0, monitoringBadgeCount(counts, "b".repeat(64)))
    assertEquals(0, monitoringBadgeCount(emptyMap(), kid))
  }

  @Test
  fun aChatIsNamedAfterThePeopleInItAndSaysWhyItCannotBeOpened() {
    val leo = NodeUser("e".repeat(64), "Leo")
    val stranger = "f".repeat(64)
    fun row(vararg people: String) = MonitoringChatRow(MonitoringChat.Direct(people[0]), people.toList(), 1L, 1)
    assertEquals("Leo", monitoringChatTitle(row(leo.pubkeyHex), listOf(leo)))
    assertEquals("Leo, Someone in another family", monitoringChatTitle(row(leo.pubkeyHex, stranger), listOf(leo)))
    assertEquals(MonitoringLogic.unopenedNote, monitoringUnopenedNote(MonitoringChat.Direct(leo.pubkeyHex), listOf(leo)))
    assertEquals(MonitoringLogic.unopenedNeighborNote, monitoringUnopenedNote(MonitoringChat.Direct(stranger), listOf(leo)))
    assertEquals(MonitoringLogic.unopenedNote, monitoringUnopenedNote(MonitoringChat.Group(groupHex), listOf(leo)))
  }

  @Test
  fun flagSnippetComesFromTargetRecordText() {
    val feed = listOf(record(9L, digest), record(8L, "d".repeat(64)))
    val texts = mapOf(9L to "meet at the park", 8L to "other")
    val flag = MonitoringFlag(FlexibleID.Number(17), kid, groupHex, FlexibleID.Text(digest), null, "meet_up", 0.42, 1764800000L)
    assertEquals("meet at the park", monitoringFlagSnippet(flag, feed, texts))
    val numeric = flag.copy(messageId = FlexibleID.Number(999))
    assertNull(monitoringFlagSnippet(numeric, feed, texts))
  }

  @Test
  fun searchResultsMatchDecryptedTextOnly() {
    val feed = listOf(record(9L, digest))
    val texts = mapOf(9L to "Hello there")
    assertEquals(listOf(9L), monitoringSearchResults("hello", feed, texts).map { it.id })
    assertTrue(monitoringSearchResults("hello", feed, emptyMap()).isEmpty())
    assertTrue(monitoringSearchResults("", feed, texts).isEmpty())
  }

  @Test
  fun contentsGateAndBannerFollowLevel() {
    assertTrue(monitoringShowsContents(VisibilityLevel.FULL))
    assertFalse(monitoringShowsContents(VisibilityLevel.RECIPIENTS_AND_TIMES))
    assertFalse(monitoringShowsContents(VisibilityLevel.NONE))
    assertFalse(monitoringShowsContents(null))
    assertEquals("Full access", monitoringLevelBanner(VisibilityLevel.FULL))
    assertEquals("People & times only", monitoringLevelBanner(VisibilityLevel.RECIPIENTS_AND_TIMES))
    assertNull(monitoringLevelBanner(VisibilityLevel.NONE))
  }

  @Test
  fun utilityRoomHostsPeopleAndPermissions() {
    val main = screenSources()
    assertTrue(main.contains("PeoplePermissionsSection"))
    assertTrue(main.contains("\"People & permissions\""))
    assertTrue(main.contains("monitoringBadgeCount"))
    assertTrue(main.contains("vm.people.openPerson"))
    assertTrue(main.contains("\"Messages\""))
    assertTrue(main.contains("Screen.PERSON"))
    assertTrue(main.contains("Screen.MONITORING_MEMBER"))
    assertTrue(main.contains("Screen.MONITORING_THREAD"))
  }

  @Test
  fun monitoringScreensAreReadOnlyWithExactWording() {
    val main = screenSources()
    assertTrue(main.contains("Messages of "))
    assertTrue(main.contains("Monitoring isn't on for this member"))
    assertTrue(main.contains("Flags can miss things and flag innocent things — a flag is worth a look, not a verdict."))
    assertTrue(main.contains("Nothing flagged."))
    assertTrue(main.contains("No matches."))
    assertTrue(main.contains("Message contents are off at this level."))
    assertTrue(main.contains("Load older messages"))
    assertTrue(main.contains("Flagged message not in this thread view") || modelSources().contains("Flagged message not in this thread view"))
    assertTrue(main.contains("monitoringUnopenedNote("))
    val thread = screenSection("MonitoringThreadScreen")
    assertFalse(thread.contains("OutlinedTextField"))
    assertFalse(thread.contains("Send"))
  }

  @Test
  fun viewModelReusesChatDecryptionAndVisibilityWrites() {
    val vm = modelSources()
    assertTrue(vm.contains("Monitoring.openDirect("))
    assertTrue(vm.contains("groupSessions().decryptPayload("))
    assertTrue(vm.contains("PayloadV2.parse"))
    assertTrue(vm.contains("MonitoringLogic.searchIndexLimit"))
    assertTrue(vm.contains("fun setFamilyVisibilityLevel"))
    assertTrue(vm.contains("fun setFamilyMonitored"))
    assertTrue(vm.contains("Monitoring is disabled"))
    assertTrue(vm.contains("familyVisibilityNotice = FamilyVisibilityPresentation.dormantNote") || vm.contains("FamilyVisibilityPresentation.dormantNote"))
  }

  @Test
  fun clientIssuesOnlyMonitoringGetsPlusVisibility() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun monitoringConversations"))
    assertTrue(client.contains("\"/monitoring/conversations\""))
    assertTrue(client.contains("fun monitoringThread"))
    assertTrue(client.contains("\"/monitoring/thread\""))
    assertTrue(client.contains("fun monitoringMessages"))
    assertTrue(client.contains("\"/monitoring/messages\""))
    assertTrue(client.contains("fun monitoringFlags"))
    assertTrue(client.contains("\"/monitoring/flags\""))
    assertTrue(client.contains("fun familyVisibility"))
    assertTrue(client.contains("fun familyVisibilityFor"))
    assertTrue(client.contains("fun setFamilyVisibility"))
    assertTrue(client.contains("\"/family/visibility\""))
  }
}
