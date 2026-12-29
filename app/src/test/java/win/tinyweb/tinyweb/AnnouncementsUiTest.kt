package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeAnnouncement
import win.tinyweb.wire.NodeUser
import java.io.File

/** Announcement wiring: banner placement, parent-only composer, post guards, dismiss. */
class AnnouncementsUiTest {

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

  private fun vmFunction(source: String, name: String): String {
    val start = source.indexOf("fun $name")
    assertTrue("missing function $name", start >= 0)
    val rest = source.substring(start)
    val next = Regex("\n    fun ").find(rest, 1)
    return if (next == null) rest else rest.substring(0, next.range.first)
  }

  private val aliceHex = "aa".repeat(32)
  private val bobHex = "bb".repeat(32)

  @Test
  fun onlyTheTextIsCheckedBeforeTheBoxIsAsked() {
    assertEquals("Write something to announce.", announcementPostNotice("   "))
    // How long one may be is the box's to say (TextLimitsTest).
    assertNull(announcementPostNotice("x".repeat(5000)))
    assertNull(announcementPostNotice("hi"))
  }

  @Test
  fun bannerVisibilityFollowsClosedIdsAndTime() {
    val old = NodeAnnouncement("old", aliceHex, bobHex, 1L)
    val new = NodeAnnouncement("new", aliceHex, bobHex, 2L)
    val list = listOf(new, old)
    assertEquals(new, houseAnnouncementBanner(list, emptySet(), 3L))
    assertEquals(old, houseAnnouncementBanner(list, setOf(new.id), 3L))
    assertNull(houseAnnouncementBanner(list, setOf(new.id, old.id), 3L))
    assertEquals(new, houseAnnouncementBanner(list, setOf(old.id), 3L))
    assertNull(houseAnnouncementBanner(emptyList(), emptySet(), 3L))
    // A day after posting, neither shows.
    assertNull(houseAnnouncementBanner(list, emptySet(), 2L + 86_400L))
  }

  @Test
  fun authorNameFallsBackToAnnouncementLabel() {
    val members = listOf(NodeUser(aliceHex, "Mom"), NodeUser(bobHex, "Kid"))
    assertEquals("Mom", announcementAuthorName(members, NodeAnnouncement("hi", aliceHex, bobHex, 1L)))
    assertEquals("Mom", announcementAuthorName(members, NodeAnnouncement("hi", aliceHex.uppercase(), bobHex, 1L)))
    assertEquals("Announcement", announcementAuthorName(members, NodeAnnouncement("hi", "", bobHex, 1L)))
    assertEquals("Announcement", announcementAuthorName(members, NodeAnnouncement("hi", "cc".repeat(32), bobHex, 1L)))
    assertEquals("Announcement", announcementAuthorName(emptyList(), NodeAnnouncement("hi", aliceHex, bobHex, 1L)))
  }

  @Test
  fun chatsShowTheBannerFirstAndOnlyParentsMayPost() {
    val chats = screenSection("ChatsScreen")
    // It stands above the chats, and in More when the family has those off.
    assertTrue(chats.indexOf("NewsFromTheFamily(vm, s)") in 0 until chats.indexOf("s.chatRows().forEach"))
    val more = screenSection("MoreScreen")
    assertTrue(more.contains("if (AppTab.CHATS !in s.visibleTabs()) NewsFromTheFamily(vm, s)"))
    assertTrue(screenSection("NewsFromTheFamily").contains("vm.intercom.houseAnnouncementBanner(bannerNow)"))
    // Writing one shows to whoever the box says may post.
    assertTrue(more.contains("if (Capability.POST in s.announcementsCan) RoomRow(Icons.Filled.Campaign, \"Announcement\")"))
    assertTrue(more.contains("IntercomDialog"))
    val banner = screenSection("AnnouncementBanner")
    assertTrue(banner.contains("Icons.Filled.Campaign"))
    assertTrue(banner.contains("vm.intercom.announcementAuthorName"))
    assertTrue(banner.contains("announcement.text"))
    assertTrue(banner.contains("\"Dismiss announcement\""))
    assertTrue(banner.contains("vm.intercom.dismissHouseAnnouncement"))
  }

  @Test
  fun intercomDialogMirrorsIosWording() {
    val dialog = screenSection("IntercomDialog")
    assertTrue(dialog.contains("Everyone in the family will see this at the top of Chats."))
    assertTrue(dialog.contains("\"Announcement\""))
    assertTrue(dialog.contains("minLines = 2"))
    assertTrue(dialog.contains("maxLines = 6"))
    assertTrue(dialog.contains("intercomNotice"))
    assertTrue(dialog.contains("\"Cancel\""))
    assertTrue(dialog.contains("\"Announce\""))
    assertTrue(dialog.contains("draft.trim().isNotEmpty()"))
    assertTrue(dialog.contains("vm.intercom.postAnnouncement"))
  }

  @Test
  fun viewModelLoadsMergesAndKeepsLastGoodOnFailure() {
    val vm = modelSources()
    assertTrue(vm.contains("val announcements: List<NodeAnnouncement>"))
    assertTrue(vm.contains("val intercomNotice: String?"))
    assertTrue(vm.contains("val announcementsError: String?"))
    val load = vmFunction(vm, "loadAnnouncementsInternal")
    assertTrue(load.contains("client().announcements"))
    assertTrue(load.contains("contentRecent"))
    assertTrue(load.contains("ContentTypes.ANNOUNCEMENT"))
    assertTrue(load.contains("Announcements.nodeAnnouncement"))
    assertTrue(load.contains("Announcements.merge"))
    assertTrue(load.contains("Could not load announcements."))
    assertTrue(vmFunction(vm, "loadHouseInternal").contains("loadAnnouncementsInternal"))
  }

  @Test
  fun viewModelPostsDismissesAndClearsDismissOnPost() {
    val vm = modelSources()
    val post = vmFunction(vm, "postAnnouncement")
    assertTrue(post.contains("announcementPostNotice"))
    assertTrue(post.contains("Announcements.buildEnvelope"))
    assertTrue(post.contains("submitAnnouncement"))
    // Posting never reopens messages closed before.
    assertTrue(!post.contains("dismissedAnnouncementIds"))
    assertTrue(post.contains("Announcements.buildEnvelope(id, text.trim(), nowSeconds(), showForSeconds)"))
    assertTrue(post.contains("loadAnnouncementsInternal"))
    assertTrue(post.contains("HumanError.forThrowable(e)"))
    assertTrue(vmFunction(vm, "dismissHouseAnnouncement").contains("HouseAnnouncements.closedAfter(it.dismissedAnnouncementIds, announcement, state.announcements)"))
    assertTrue(vm.contains("houseAnnouncementBanner(state.announcements, host.family()?.dismissedAnnouncementIds.orEmpty(), now)"))
    // Dismissed id lives on the Family record at index 25, saved as base64 (see DismissedAnnouncementSaveTest).
    val store = source("FamilyStore.kt")
    assertTrue(store.contains("dismissedAnnouncementIds"))
    assertTrue(store.contains("dismissedIdsField(p.getOrNull(25))"))
  }

  @Test
  fun clientFetchesAnnouncementsOnTheBoxContract() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun announcements"))
    assertTrue(client.contains("\"/announcements\""))
    assertTrue(client.contains("parseAnnouncements"))
    assertTrue(client.contains("extractJsonObjects(json, \"announcements\")"))
    assertTrue(client.contains("fun submitAnnouncement"))
    val announcements = wireSource("Announcements.kt")
    assertTrue(announcements.contains("ANNOUNCEMENT"))
    assertTrue(announcements.contains("ByteArray(24)"))
  }
}
