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
  fun bulletinAcceptsSupersetGroup() {
    val subset = NodeGroup("g1", "Small", me, listOf(me))
    val superset = NodeGroup("g2", "Big", me, listOf(me, bob, carol))
    assertEquals("g2", bulletinGroup(listOf(subset, superset), users)?.groupIdHex)
  }

  @Test
  fun bulletinFallsBackToFirstGroupAndHandlesEmpty() {
    val first = NodeGroup("g1", "First", me, listOf(me))
    val second = NodeGroup("g2", "Second", me, listOf(carol))
    assertEquals("g1", bulletinGroup(listOf(first, second), users)?.groupIdHex)
    assertEquals("g1", bulletinGroup(listOf(first, second), emptyList())?.groupIdHex)
    assertNull(bulletinGroup(emptyList(), users))
  }

  @Test
  fun bulletinSelectionIsCaseInsensitive() {
    val group = NodeGroup("g1", "Big", me, listOf(me.uppercase(), bob.uppercase()))
    assertEquals("g1", bulletinGroup(listOf(group), users)?.groupIdHex)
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
