package win.tinyweb.tinyweb

import win.tinyweb.wire.Hex
import win.tinyweb.wire.NodeGroup
import win.tinyweb.wire.NodeUser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/** One row in Chats: the family chat, another group, or a person. */
data class ChatRow(
    val kind: Kind,
    /** The group's id or the person's key, lowercase: what its count of new messages is kept under. */
    val key: String,
    val name: String,
    /** The last message in a few words. */
    val preview: String?,
    /** When the last message was written, in seconds; null when there is none. */
    val timestamp: Long?,
    val unread: Int,
) {
    enum class Kind { FAMILY_CHAT, GROUP, PERSON }
}

/** The newest message of one chat, opened on this phone. */
data class NewestLine(
    val senderHex: String,
    val timestamp: Long,
    /** Null when this phone can't open it. */
    val text: String?,
)

/** The list of chats, worked out from what the phone has loaded. Free of screens, storage and the network. */
object ChatList {
    const val PICTURE = "Photo or video"

    fun preview(line: NewestLine, isGroup: Boolean, myHex: String?, names: Map<String, String>): String? {
        val sender = names[line.senderHex.lowercase()] ?: line.senderHex.take(8)
        val mine = line.senderHex.equals(myHex, ignoreCase = true)
        val text = line.text ?: return if (mine) null else "$sender sent a message"
        return if (mine) "You: $text" else if (isGroup) "$sender: $text" else text
    }

    /**
     * The family chat first, then whoever wrote last. People nobody has
     * written with yet stand at the end, by name.
     */
    fun rows(
        people: List<NodeUser>,
        groups: List<NodeGroup>,
        bulletin: NodeGroup?,
        isClan: Boolean,
        lines: Map<String, NewestLine>,
        /** When each person last wrote or was written to, as the box says. */
        lastWritten: Map<String, Long>,
        unread: Map<String, Int>,
        myHex: String?,
        names: Map<String, String>,
    ): List<ChatRow> {
        fun row(group: NodeGroup, kind: ChatRow.Kind): ChatRow {
            val key = group.groupIdHex.lowercase()
            return ChatRow(
                kind, key, ClanSpaces.groupChatName(isClan, group),
                lines[key]?.let { preview(it, isGroup = true, myHex, names) }, lines[key]?.timestamp, unread[key] ?: 0,
            )
        }
        val others = groups.filter { !isBulletinGroup(it, bulletin) }.map { row(it, ChatRow.Kind.GROUP) } +
            people.map { person ->
                val key = person.pubkeyHex.lowercase()
                ChatRow(
                    ChatRow.Kind.PERSON, key, person.username,
                    lines[key]?.let { preview(it, isGroup = false, myHex, names) },
                    listOfNotNull(lines[key]?.timestamp, lastWritten[key]).maxOrNull()?.takeIf { it > 0 }, unread[key] ?: 0,
                )
            }
        return listOfNotNull(bulletin?.let { row(it, ChatRow.Kind.FAMILY_CHAT) }) +
            others.sortedWith(compareByDescending<ChatRow> { it.timestamp ?: 0L }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.key })
    }

    /**
     * As in other messaging apps: the time today, then the day, then the
     * date. [timeOfDay] writes a time the way this phone is set to.
     */
    fun whenWords(
        timestamp: Long, nowSeconds: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault(),
        timeOfDay: (Date) -> String,
    ): String {
        val day = Instant.ofEpochSecond(timestamp).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(nowSeconds).atZone(zone).toLocalDate()
        return when (ChronoUnit.DAYS.between(day, today)) {
            // A clock that is a little ahead still reads as today.
            in Long.MIN_VALUE..0L -> timeOfDay(Date(timestamp * 1000))
            1L -> "Yesterday"
            in 2L..6L -> day.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
            else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale))
        }
    }

    /** A group made without a name is called after who is in it. */
    fun groupName(names: List<String>): String =
        names.take(3).joinToString(", ") + if (names.size > 3) " +${names.size - 3}" else ""
}

/** The people this person can write to: everyone but themselves, and nobody for a helper or in a neighborhood. */
fun UiState.people(): List<NodeUser> {
    val me = identity?.memberHex()
    return peopleForClanViewer(members, me, isHelperMember(familyRoles, me), isClanSpace())
}

/** The list of chats as this screen holds it. */
fun UiState.chatRows(): List<ChatRow> = ChatList.rows(
    people = people(), groups = groups, bulletin = bulletin, isClan = isClanSpace(), lines = newestLines,
    lastWritten = conversations.associate { Hex.encode(it.partnerPubkey).lowercase() to it.lastMessageTimestamp },
    unread = badges, myHex = identity?.memberHex(),
    names = members.associate { it.pubkeyHex.lowercase() to it.username },
)
