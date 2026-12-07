package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.io.File

/** Group member management + event edit/delete: pure gating helpers and UI wiring. */
class GroupEventMgmtUiTest {

  private val me = "aa".repeat(32)
  private val bob = "bb".repeat(32)
  private val carol = "cc".repeat(32)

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

  @Test
  fun creatorOnlyGating() {
    val mine = NodeClient.EventRow("e1", "Party", 10L, 20L, me, false)
    val theirs = NodeClient.EventRow("e2", "Party", 10L, 20L, bob, false)
    assertTrue(isEventCreator(mine, me))
    assertTrue(isEventCreator(mine, me.uppercase()))
    assertFalse(isEventCreator(theirs, me))
    assertFalse(isEventCreator(mine, null))
  }

  @Test
  fun membersPickerExcludesAlreadyInGroup() {
    val members = listOf(NodeUser(me, "Me"), NodeUser(bob, "Bob"), NodeUser(carol, "Carol"))
    val group = NodeGroup("g1", "Book club", me, listOf(me, bob.uppercase()))
    assertEquals(listOf(carol), groupMemberCandidates(members, group).map { it.pubkeyHex })
  }

  @Test
  fun leaveClosesConversationToChatList() {
    val group = NodeGroup("g1", "Book club", me, listOf(me, bob))
    val before = UiState(screen = Screen.CHAT, chatGroup = group, chatTitle = "Book club", chatLines = listOf(ChatLine("1", "hi", false, "Bob", 1L, false)))
    val after = leftGroupState(before, groups = emptyList(), bulletin = null)
    assertEquals(Screen.LIVING_ROOM, after.screen)
    assertEquals(null, after.chatGroup)
    assertTrue(after.chatLines.isEmpty())
  }

  @Test
  fun bulletinHidesMemberManagement() {
    val bulletin = NodeGroup("b1", "Living Room", me, listOf(me, bob))
    val other = NodeGroup("g1", "Book club", me, listOf(me, bob))
    assertTrue(isBulletinGroup(bulletin, bulletin))
    assertFalse(groupAllowsMemberManagement(bulletin, bulletin))
    assertTrue(groupAllowsMemberManagement(other, bulletin))
    assertTrue(groupAllowsMemberManagement(other, null))
  }

  @Test
  fun groupMembersUiIsWired() {
    val main = source("MainActivity.kt")
    assertTrue(main.contains("GroupMembersDialog"))
    assertTrue(main.contains("Add people"))
    assertTrue(main.contains("Leave group"))
    assertTrue(main.contains("from this group? They won't see new messages in it."))
    assertTrue(main.contains("Leave this group? You won't see new messages in it."))
    assertTrue(main.contains("members\""))
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("fun addGroupMember"))
    assertTrue(vm.contains("fun removeGroupMember"))
    assertTrue(vm.contains("addGroupMember(id"))
    assertTrue(vm.contains("removeGroupMember(id"))
  }

  @Test
  fun eventDetailEditDeleteUiIsWired() {
    val main = source("MainActivity.kt")
    assertTrue(main.contains("EventDetailDialog"))
    assertTrue(main.contains("EditEventDialog"))
    assertTrue(main.contains("EventFormFields"))
    assertTrue(main.contains("Delete this event? It will be removed from the family calendar."))
    assertTrue(main.contains("vm.updateEvent"))
    assertTrue(main.contains("vm.deleteEvent"))
    // The shared form is used by both the New event form and Edit.
    assertTrue(main.split("EventFormFields(title").size >= 3)
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("fun updateEvent"))
    assertTrue(vm.contains("fun deleteEvent"))
    assertTrue(vm.contains("buildEventVersionEnvelope"))
    assertTrue(vm.contains("buildEventTombstoneEnvelope"))
  }

  @Test
  fun clientCarriesGroupAndEventContracts() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun addGroupMember"))
    assertTrue(client.contains("fun removeGroupMember"))
    assertTrue(client.contains("/members"))
    assertTrue(client.contains("fun updateEvent"))
    assertTrue(client.contains("fun deleteEvent"))
    assertTrue(client.contains("\"application/x-protobuf\""))
    // Extended EventRow fields the edit path needs.
    assertTrue(client.contains("\"notes\""))
    assertTrue(client.contains("\"rrule\""))
    assertTrue(client.contains("\"created_at\""))
    assertTrue(client.contains("\"updated_at\""))
  }
}
