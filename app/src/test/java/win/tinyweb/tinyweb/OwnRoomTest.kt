package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.NodeUser
import java.io.File

/** Nobody stands in their own list of people, or can open a screen about themselves (iOS commit 4ad93a0). */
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
  fun peopleListExcludesExactlyTheViewersOwnPubkey() {
    val doors = otherMembers(members, ben.pubkeyHex)
    assertEquals(listOf("cc".repeat(32), "aa".repeat(32)), doors.map { it.pubkeyHex })
    assertEquals(listOf("Zoe", "Amy"), doors.map { it.username })
    assertFalse(doors.contains(ben))
  }

  @Test
  fun peopleListExclusionIsCaseInsensitive() {
    val doors = otherMembers(members, ben.pubkeyHex.uppercase())
    assertEquals(listOf(zoe, amy), doors)
    assertTrue(isThisMember(ben.pubkeyHex, ben.pubkeyHex.uppercase()))
    assertTrue(isThisMember(ben.pubkeyHex.uppercase(), ben.pubkeyHex))
  }

  @Test
  fun peopleListKeepsEveryoneWhenViewerNotInMemberList() {
    assertEquals(members, otherMembers(members, "dd".repeat(32)))
    assertEquals(members, otherMembers(members, null))
    assertFalse(isThisMember(ben.pubkeyHex, "dd".repeat(32)))
    assertFalse(isThisMember(ben.pubkeyHex, null))
  }

  @Test
  fun peopleListFromAnotherMemberStillIncludesEveryoneElse() {
    assertEquals(listOf(zoe, ben), otherMembers(members, amy.pubkeyHex))
    assertEquals(listOf(amy, ben), otherMembers(members, zoe.pubkeyHex))
  }

  @Test
  fun selfGuardMatchesOnlyTheViewer() {
    assertTrue(isThisMember(amy.pubkeyHex, amy.pubkeyHex))
    assertFalse(isThisMember(amy.pubkeyHex, ben.pubkeyHex))
    assertFalse(isThisMember(ben.pubkeyHex, amy.pubkeyHex))
  }

  @Test
  fun theListOfChatsHasNobodyTwice() {
    val main = screenSources()
    val s = UiState(members = members)
    assertEquals(3, s.chatRows().size)
    assertFalse(main.contains("(You)"))
  }

  @Test
  fun openProfileGuardsSelfBeforeAnyStateChange() {
    val enter = vmFunction(modelSources(), "openProfile")
    val guard = enter.indexOf("isThisMember(member.pubkeyHex, identity()?.memberHex())")
    assertTrue("openProfile must guard self", guard >= 0)
    assertTrue(enter.contains("if (isThisMember(member.pubkeyHex, identity()?.memberHex())) return"))
    // The guard runs before the navigation/state update, so self leaves state unchanged.
    assertTrue(guard < enter.indexOf("profileMember = member"))
    assertTrue(guard < enter.indexOf("Screen.PROFILE"))
    // Another member still navigates.
    assertTrue(enter.contains("it.copy(profileMember = member, screen = Screen.PROFILE, cameFrom = it.screen)"))
  }
}
