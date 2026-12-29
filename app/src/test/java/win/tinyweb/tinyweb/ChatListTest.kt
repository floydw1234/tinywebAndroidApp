package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** The list of chats: the same rows, order and words as on the iPhone (ChatListTests). */
class ChatListTest {
    private val me = "aa".repeat(32)
    private val kim = NodeUser("bb".repeat(32), "Kim")
    private val lou = NodeUser("cc".repeat(32), "lou")
    private val zoe = NodeUser("dd".repeat(32), "Zoe")
    private val family = NodeGroup("f1", "Living Room", me, listOf(me), isBulletin = true)
    private val trip = NodeGroup("E2", "Lake trip", me, listOf(me))
    private val names = mapOf(me to "Me", kim.pubkeyHex to "Kim", lou.pubkeyHex to "lou")

    private fun rows(
        people: List<NodeUser> = listOf(zoe, lou, kim), groups: List<NodeGroup> = listOf(trip, family), bulletin: NodeGroup? = family,
        lines: Map<String, NewestLine> = emptyMap(), lastWritten: Map<String, Long> = emptyMap(), unread: Map<String, Int> = emptyMap(), isClan: Boolean = false,
    ) = ChatList.rows(people, groups, bulletin, isClan, lines, lastWritten, unread, me, names)

    @Test
    fun theFamilyChatIsFirstThenWhoeverWroteLastThenTheRestByName() {
        val list = rows(lines = mapOf("e2" to NewestLine(kim.pubkeyHex, 50, "Packed?")), lastWritten = mapOf(zoe.pubkeyHex to 90L))
        assertEquals(listOf("Family chat", "Zoe", "Lake trip", "Kim", "lou"), list.map { it.name })
        assertEquals(listOf(null, 90L, 50L, null, null), list.map { it.timestamp })
    }

    @Test
    fun theFamilysChatHasOneNameWhateverTheBoxCallsIt() {
        assertEquals("Family chat", rows(people = emptyList()).first().name)
        assertEquals("Group chat", rows(people = emptyList(), isClan = true).first().name)
        assertEquals(listOf("Lake trip"), rows(people = emptyList(), groups = listOf(trip), bulletin = null).map { it.name })
    }

    @Test
    fun unreadCountsComeFromTheBadges() {
        val list = rows(unread = mapOf("e2" to 2, kim.pubkeyHex to 1))
        assertEquals(mapOf("Family chat" to 0, "Lake trip" to 2, "Kim" to 1, "lou" to 0, "Zoe" to 0), list.associate { it.name to it.unread })
    }

    @Test
    fun theLastMessageInAFewWords() {
        assertEquals("On my way", ChatList.preview(NewestLine(kim.pubkeyHex, 1, "On my way"), isGroup = false, me, names))
        assertEquals("Kim: On my way", ChatList.preview(NewestLine(kim.pubkeyHex.uppercase(), 1, "On my way"), isGroup = true, me, names))
        assertEquals("You: Ok", ChatList.preview(NewestLine(me.uppercase(), 1, "Ok"), isGroup = true, me, names))
        // One this phone can't open says who wrote it, and nothing for your own.
        assertEquals("Kim sent a message", ChatList.preview(NewestLine(kim.pubkeyHex, 1, null), isGroup = true, me, names))
        assertNull(ChatList.preview(NewestLine(me, 1, null), isGroup = true, me, names))
        assertEquals("ee".repeat(4) + " sent a message", ChatList.preview(NewestLine("ee".repeat(32), 1, null), isGroup = true, me, names))
    }

    @Test
    fun timeTodayThenTheDayThenTheDate() {
        val zone = ZoneId.of("America/Los_Angeles")
        fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 5).atZone(zone).toEpochSecond()
        fun words(ts: Long) = ChatList.whenWords(ts, at(28, 1), zone, Locale.US) { "the time" }
        assertEquals("the time", words(at(28, 0)))
        assertEquals("the time", words(at(28, 2)))
        assertEquals("Yesterday", words(at(27, 23)))
        assertEquals("Saturday", words(at(26, 9)))
        assertEquals("Tuesday", words(at(22, 9)))
        assertEquals("12/21/26", words(at(21, 9)))
    }

    @Test
    fun aGroupWithoutANameIsCalledAfterWhoIsInIt() {
        assertEquals("Kim, lou", ChatList.groupName(listOf("Kim", "lou")))
        assertEquals("Kim, lou, Zoe +2", ChatList.groupName(listOf("Kim", "lou", "Zoe", "Ann", "Bo")))
    }
}
