package win.tinyweb.tinyweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Group chat as a tile (Dec 22, 2026): on the family home and the
 * neighborhood home the bulletin group chat is a tile like the
 * photo wall — it is not shown on the home surface — and tapping
 * it opens the one chat surface (ChatsController.openGroupChat ->
 * Screen.CHAT -> ChatScreen). No second chat implementation.
 */
class GroupChatTileUiTest {

  @Test
  fun livingRoomBulletinIsAGlassTileLikeThePhotoWall() {
    val living = screenSection("LivingRoomScreen")
    // Same tile owner as the photo wall tile, same tap-to-open shape.
    assertTrue(living.contains("GlassRoomCard(onClick = { vm.photos.openPhotoWall() }"))
    assertTrue(living.contains("GlassRoomCard(onClick = { vm.chats.openGroupChat(b) }"))
    assertTrue(living.contains("Icons.AutoMirrored.Filled.Chat"))
    assertTrue(living.contains("Icons.Filled.ChevronRight"))
  }

  @Test
  fun livingRoomDoesNotEmbedTheChat() {
    val living = screenSection("LivingRoomScreen")
    assertFalse(living.contains("chatLines"))
    assertFalse(living.contains("ChatScreen"))
    val house = screenSection("HouseScreen")
    assertFalse(house.contains("chatLines"))
    assertFalse(house.contains("ChatScreen"))
  }

  @Test
  fun tileCarriesTheBulletinUnreadCountForBothScopes() {
    val living = screenSection("LivingRoomScreen")
    assertTrue(living.contains("s.badges[b.groupIdHex.lowercase()]"))
    assertTrue(living.contains("\$unread new"))
    // Family and neighborhood wording stay on the one tile.
    assertTrue(living.contains("Everyone in the family"))
    assertTrue(living.contains("Everyone in the neighborhood"))
    assertTrue(living.contains("No family chat yet."))
    assertTrue(living.contains("No bulletin board yet."))
  }

  @Test
  fun tapOpensTheSingleChatSurfaceAndClearsTheBadge() {
    val model = modelSources()
    assertTrue(model.contains("fun openGroupChat(group: NodeGroup)"))
    assertTrue(model.contains("markEntered(group.groupIdHex)"))
    assertTrue(model.contains("screen = Screen.CHAT"))
    assertTrue(screenSources().contains("Screen.CHAT -> ChatScreen(vm, s)"))
  }
}
