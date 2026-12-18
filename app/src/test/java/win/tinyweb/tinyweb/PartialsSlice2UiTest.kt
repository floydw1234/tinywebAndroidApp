package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.io.File

/** Audit rows 25-33 (slice 2): bulletin selection and app wiring for the fixed routes. */
class PartialsSlice2UiTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
    )
    return (candidates.firstOrNull { it.isFile } ?: error("$fileName not found")).readText()
  }

  private val me = "aa".repeat(32)
  private val bob = "bb".repeat(32)
  private val carol = "cc".repeat(32)
  private val users = listOf(NodeUser(me, "Me"), NodeUser(bob, "Bob"))

  @Test
  fun bulletinIsTheGroupTheBoxMarks() {
    val small = NodeGroup("g1", "Small", me, listOf(me))
    val board = NodeGroup("g2", "Living Room", me, listOf(me, bob, carol), isBulletin = true)
    assertEquals("g2", bulletinGroup(listOf(small, board))?.groupIdHex)
  }

  @Test
  fun handMadeGroupIsNeverTheBulletin() {
    val everyone = NodeGroup("g1", "Everyone", me, listOf(me, bob))
    val first = NodeGroup("g2", "First", me, listOf(me))
    assertNull(bulletinGroup(listOf(everyone, first)))
    assertNull(bulletinGroup(emptyList()))
  }

  @Test
  fun bulletinFlagParsesAndDefaultsOff() {
    val marked = win.tinyweb.wire.NodeClient.parseGroup(
      """{"group_id":"g2","name":"Living Room","creator":"$me","created_at":1,"archived":false,"archived_at":null,"bulletin":true,"members":["$me"]}""")
    assertEquals(true, marked?.isBulletin)
    val older = win.tinyweb.wire.NodeClient.parseGroup(
      """{"group_id":"g1","name":"Chat","creator":"$me","created_at":1,"members":["$me"]}""")
    assertEquals(false, older?.isBulletin)
  }

  @Test
  fun appWiringUsesFixedRoutesAndMerges() {
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("client().submitEvent(id, env)"))
    assertFalse(vm.contains("createGroup(id, \"Living Room\""))
    assertTrue(vm.contains("Photos.mergeCommentsFromRecent"))
    assertTrue(vm.contains("Announcements.withResolvedMember"))
    assertTrue(vm.contains("ContentTypes.PHOTO_COMMENT, 200"))
  }
}
