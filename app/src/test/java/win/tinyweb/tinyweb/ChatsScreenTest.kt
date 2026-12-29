package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chats, from its source: a list that opens chats and never shows one,
 * and names that take the lines they need (Will, Dec 28: "with larger
 * text the tiles don't show enough of the name").
 */
class ChatsScreenTest {

  @Test
  fun everyRowOpensTheOneChatSurface() {
    val chats = screenSection("ChatsScreen")
    assertTrue(chats.contains("{ vm.chats.open(row) }"))
    assertFalse(chats.contains("chatLines"))
    assertTrue(screenSources().contains("Screen.CHAT -> ChatScreen(vm, s)"))
    val model = modelSources()
    assertTrue(model.contains("fun openGroupChat(group: NodeGroup)"))
    assertTrue(model.contains("markEntered(group.groupIdHex)"))
  }

  @Test
  fun aNameIsNeverCut() {
    val words = screenSection("ChatRowWords")
    assertTrue(words.contains("Text(row.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)"))
    for (part in listOf("BackTitleRow", "TabTitleRow", "TitleWithDot", "RoomRow", "ProfileScreen", "GameTableRow", "GameTiles")) {
      val section = screenSection(part)
      assertFalse(part, Regex("""maxLines = \d""").containsMatchIn(section))
      assertFalse(part, section.contains("softWrap = false"))
    }
  }

  @Test
  fun theChatsNameOpensThePersonOrWhoIsInTheGroup() {
    val chat = screenSection("ChatScreen")
    assertTrue(chat.contains("vm.openProfile(partner)"))
    assertTrue(chat.contains("showGroupMembers = true"))
    // The list keeps clear of the header and the message box, however tall the text makes them.
    assertTrue(chat.contains("onSizeChanged { headerHeight = it.height }"))
    assertTrue(chat.contains("onSizeChanged { composerHeight = it.height }"))
  }
}
