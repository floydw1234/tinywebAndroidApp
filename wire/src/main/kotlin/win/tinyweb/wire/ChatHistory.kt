package win.tinyweb.wire

/**
 * The messages of one chat this phone has read, oldest first: always the
 * newest, and as many pages before those as were scrolled up to.
 */
class ChatHistory(private val idOf: (TinyMessage) -> String = ThreadIds::itemId) {
    var messages: List<TinyMessage> = emptyList()
        private set

    /** Where the next page further back begins. Empty at the chat's beginning, and with a box that knows no pages. */
    var older: String = ""
        private set

    /** How many messages came with older pages. */
    var addedOnTop: Int = 0
        private set

    /**
     * Takes the newest page, newest first as the box gives it. Older ones
     * stay as they were read, unless so much was written since that
     * something is missing in between.
     */
    @Synchronized
    fun lay(page: MessageList) {
        val newest = oldestFirst(page)
        val place = newest.firstOrNull()?.let { first -> messages.indexOfFirst { idOf(it) == idOf(first) } } ?: -1
        if (place > 0) {
            messages = messages.take(place) + newest
        } else {
            messages = newest; older = page.older; addedOnTop = 0
        }
    }

    /**
     * Puts the page that was asked for with [before] on top. False when the
     * chat has moved on since, and that is no longer the place.
     */
    @Synchronized
    fun addOlder(page: MessageList, before: String): Boolean {
        if (before.isEmpty() || before != older) return false
        val known = messages.mapTo(mutableSetOf(), idOf)
        val new = oldestFirst(page).filter { idOf(it) !in known }
        messages = new + messages
        addedOnTop += new.size
        older = page.older
        return true
    }

    /** Those of one second stay in the order the box has them. */
    private fun oldestFirst(page: MessageList) = page.messages.reversed().sortedBy { it.header.timestamp }
}

/**
 * The reactions of the open chat. The box is asked for all of them once for
 * as far back as the chat was read, and then for what is new.
 */
class ReactionLog {
    private var from = Long.MAX_VALUE
    private var latest = 0L
    private val byKey = LinkedHashMap<Pair<String, String>, NodeClient.ReactionRow>()

    /** What to ask the box for, with a chat read back to [oldest]. A reaction is never older than its message. */
    @Synchronized
    fun since(oldest: Long): Long = if (oldest < from) oldest else maxOf(from, latest - OVERLAP)

    @Synchronized
    fun take(rows: List<NodeClient.ReactionRow>, since: Long) {
        for (row in rows) {
            val key = row.targetId to row.actorHex.lowercase()
            if ((byKey[key]?.updatedAt ?: 0L) <= row.updatedAt) byKey[key] = row
            latest = maxOf(latest, row.updatedAt)
        }
        from = minOf(from, since)
    }

    /** Those that stand, taken away ones left out. */
    val standing: List<NodeClient.ReactionRow> @Synchronized get() = byKey.values.filter { !it.removed }

    private companion object {
        /** Phones' clocks differ, and a second box passes some on late. */
        const val OVERLAP = 3600L
    }
}
