package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeUser
import java.io.File

/** Own-room removal (iOS commit 4ad93a0): House bedroom filter + enterBedroom self-guard. */
class OwnRoomTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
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

  private val amy = NodeUser("aa".repeat(32), "Amy")
  private val ben = NodeUser("bb".repeat(32), "Ben")
  private val zoe = NodeUser("cc".repeat(32), "Zoe")
  private val members = listOf(zoe, amy, ben)

  @Test
  fun bedroomListExcludesExactlyTheViewersOwnPubkey() {
    val doors = bedroomMembers(members, ben.pubkeyHex)
    assertEquals(listOf("cc".repeat(32), "aa".repeat(32)), doors.map { it.pubkeyHex })
    assertEquals(listOf("Zoe", "Amy"), doors.map { it.username })
    assertFalse(doors.contains(ben))
  }

  @Test
  fun bedroomListExclusionIsCaseInsensitive() {
    val doors = bedroomMembers(members, ben.pubkeyHex.uppercase())
    assertEquals(listOf(zoe, amy), doors)
    assertTrue(isOwnBedroomMember(ben.pubkeyHex, ben.pubkeyHex.uppercase()))
    assertTrue(isOwnBedroomMember(ben.pubkeyHex.uppercase(), ben.pubkeyHex))
  }

  @Test
  fun bedroomListKeepsEveryoneWhenViewerNotInMemberList() {
    assertEquals(members, bedroomMembers(members, "dd".repeat(32)))
    assertEquals(members, bedroomMembers(members, null))
    assertFalse(isOwnBedroomMember(ben.pubkeyHex, "dd".repeat(32)))
    assertFalse(isOwnBedroomMember(ben.pubkeyHex, null))
  }

  @Test
  fun bedroomListFromAnotherMemberStillIncludesEveryoneElse() {
    assertEquals(listOf(zoe, ben), bedroomMembers(members, amy.pubkeyHex))
    assertEquals(listOf(amy, ben), bedroomMembers(members, zoe.pubkeyHex))
  }

  @Test
  fun selfGuardMatchesOnlyTheViewer() {
    assertTrue(isOwnBedroomMember(amy.pubkeyHex, amy.pubkeyHex))
    assertFalse(isOwnBedroomMember(amy.pubkeyHex, ben.pubkeyHex))
    assertFalse(isOwnBedroomMember(ben.pubkeyHex, amy.pubkeyHex))
  }

  @Test
  fun houseScreenRendersFilteredBedroomsWithoutOwnLabels() {
    val main = source("MainActivity.kt")
    assertTrue(main.contains("bedroomsForViewer(s.members, s.identity?.memberHex(), vm.iAmHelper())"))
    assertFalse(main.contains("(You)"))
    assertFalse(main.contains("Your door"))
  }

  @Test
  fun enterBedroomGuardsSelfBeforeAnyStateChange() {
    val enter = vmFunction(source("AppViewModel.kt"), "enterBedroom")
    val guard = enter.indexOf("isOwnBedroomMember(member.pubkeyHex, identity()?.memberHex())")
    assertTrue("enterBedroom must guard self", guard >= 0)
    assertTrue(enter.contains("if (isOwnBedroomMember(member.pubkeyHex, identity()?.memberHex())) return"))
    // The guard runs before the navigation/state update, so self leaves state unchanged.
    assertTrue(guard < enter.indexOf("bedroomMember = member"))
    assertTrue(guard < enter.indexOf("Screen.BEDROOM"))
    // Another member still navigates.
    assertTrue(enter.contains("it.copy(bedroomMember = member, screen = Screen.BEDROOM)"))
  }
}
