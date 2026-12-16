package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeAnnouncement
import win.tinyweb.wire.NodeUser
import java.io.File

/** House intercom wiring: banner placement, parent-only composer, post guards, dismiss. */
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

  private val aliceHex = "aa".repeat(32)
  private val bobHex = "bb".repeat(32)

  @Test
  fun postGuardNoticesInIosOrder() {
    assertEquals("Write something to announce.", announcementPostNotice("", isParent = true, hasClient = true))
    assertEquals("Write something to announce.", announcementPostNotice("   ", isParent = false, hasClient = false))
    assertEquals("That announcement is too long.", announcementPostNotice("x".repeat(501), isParent = true, hasClient = true))
    // The length guard fires before the parent and connection guards.
    assertEquals("That announcement is too long.", announcementPostNotice("x".repeat(501), isParent = false, hasClient = false))
    assertEquals("Only parents can use the intercom.", announcementPostNotice("hi", isParent = false, hasClient = true))
    assertEquals("Only parents can use the intercom.", announcementPostNotice("hi", isParent = false, hasClient = false))
    assertEquals("Not connected to the family box.", announcementPostNotice("hi", isParent = true, hasClient = false))
    assertNull(announcementPostNotice("hi", isParent = true, hasClient = true))
  }

  @Test
  fun postGuardCounts500CharactersOfTrimmedText() {
    assertNull(announcementPostNotice("x".repeat(500), isParent = true, hasClient = true))
    assertEquals(
      "That announcement is too long.",
      announcementPostNotice("x".repeat(501), isParent = true, hasClient = true),
    )
    // Surrounding whitespace is trimmed before counting.
    assertNull(announcementPostNotice("  " + "x".repeat(500) + "  ", isParent = true, hasClient = true))
  }

  @Test
  fun bannerVisibilityFollowsDismissedId() {
    val old = NodeAnnouncement("old", aliceHex, bobHex, 1L)
    val new = NodeAnnouncement("new", aliceHex, bobHex, 2L)
    val list = listOf(new, old)
    assertEquals(new, houseAnnouncementBanner(list, null))
    assertNull(houseAnnouncementBanner(list, new.id))
    assertEquals(new, houseAnnouncementBanner(list, old.id))
    assertNull(houseAnnouncementBanner(emptyList(), null))
    // A newer announcement after a dismiss shows again.
    assertEquals(new, houseAnnouncementBanner(list, old.id))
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
  fun houseShowsBannerAtTopAndParentsOnlyIntercom() {
    val main = source("MainActivity.kt")
    val house = section(main, "HouseScreen")
    // Banner sits at the top of the House, above Bedrooms.
    assertTrue(house.contains("AnnouncementBanner"))
    assertTrue(house.indexOf("AnnouncementBanner") < house.indexOf("\"Bedrooms\""))
    assertTrue(house.contains("vm.houseAnnouncementBanner()"))
    // The Intercom button is parents-only.
    assertTrue(house.contains("vm.iAmHouseholdParent()"))
    assertTrue(house.contains("\"Intercom\""))
    assertTrue(house.contains("IntercomDialog"))
    val banner = section(main, "AnnouncementBanner")
    assertTrue(banner.contains("Icons.Filled.Campaign"))
    assertTrue(banner.contains("vm.announcementAuthorName"))
    assertTrue(banner.contains("announcement.text"))
    assertTrue(banner.contains("\"Dismiss announcement\""))
    assertTrue(banner.contains("vm.dismissHouseAnnouncement"))
  }

  @Test
  fun intercomDialogMirrorsIosWording() {
    val dialog = section(source("MainActivity.kt"), "IntercomDialog")
    assertTrue(dialog.contains("\"Intercom\""))
    assertTrue(dialog.contains("Everyone in the house will see this at the top of Home."))
    assertTrue(dialog.contains("\"Announcement\""))
    assertTrue(dialog.contains("minLines = 2"))
    assertTrue(dialog.contains("maxLines = 6"))
    assertTrue(dialog.contains("intercomNotice"))
    assertTrue(dialog.contains("\"Cancel\""))
    assertTrue(dialog.contains("\"Announce\""))
    assertTrue(dialog.contains("draft.trim().isNotEmpty()"))
    assertTrue(dialog.contains("vm.postAnnouncement"))
  }

  @Test
  fun viewModelLoadsMergesAndKeepsLastGoodOnFailure() {
    val vm = source("AppViewModel.kt")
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
    // Family switch clears the intercom state with the chores state.
    // Switch clearing is owned by FamilyStateManifest (was SettingsScoping).
    val scoping = source("FamilyStateManifest.kt")
    assertTrue(scoping.contains("announcements = emptyList()"))
    assertTrue(scoping.contains("announcementsError = null"))
    assertTrue(scoping.contains("intercomNotice = null"))
  }

  @Test
  fun viewModelPostsDismissesAndClearsDismissOnPost() {
    val vm = source("AppViewModel.kt")
    val post = vmFunction(vm, "postAnnouncement")
    assertTrue(post.contains("announcementPostNotice"))
    assertTrue(post.contains("Announcements.buildEnvelope"))
    assertTrue(post.contains("submitAnnouncement"))
    assertTrue(post.contains("dismissedAnnouncementId = null"))
    assertTrue(post.contains("loadAnnouncementsInternal"))
    assertTrue(post.contains("HumanError.forThrowable(e)"))
    assertTrue(vmFunction(vm, "dismissHouseAnnouncement").contains("dismissedAnnouncementId = announcement.id"))
    assertTrue(vm.contains("houseAnnouncementBanner(_state.value.announcements, family()?.dismissedAnnouncementId)"))
    // Dismissed id lives on the Family record, appended at the end of its format.
    val store = source("FamilyStore.kt")
    assertTrue(store.contains("dismissedAnnouncementId"))
    assertTrue(store.contains("optField(p, 25"))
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
    assertTrue(announcements.contains("MAX_TEXT_LENGTH"))
  }
}
