package win.tinyweb.tinyweb

/**
 * One piece of work at a time, with at most one more queued: a request
 * that comes in while the work runs is not dropped (a push landing in
 * the middle of a refresh still gets its refresh), and requests never
 * pile up or overlap.
 */
class SingleFlight {
    private var running = false
    private var again = false

    /** True when the caller should start the work now; false when it is queued behind the running one. */
    @Synchronized
    fun tryStart(): Boolean {
        if (running) { again = true; return false }
        running = true
        return true
    }

    /** At the end of one run: true when another was asked for meanwhile (run again), else the work is over. */
    @Synchronized
    fun runAgain(): Boolean {
        if (again) { again = false; return true }
        running = false
        return false
    }

    /** Ends the work whatever happened (a failure or a cancelled run). */
    @Synchronized
    fun finish() { running = false; again = false }

    @Synchronized
    fun isRunning(): Boolean = running
}

/**
 * Where the phone is in each family's notice list, and which families
 * have something new this person has not opened yet (the dot on a family
 * in the family list).
 *
 * The light check asks each family's box for its notices after the
 * family's mark (`POST /push/notices`, one small request): an answer
 * with notices means something arrived for this person since the last
 * check. For the family on screen that is a reason to reload its dots;
 * for another family it lights that family's dot, until it is opened.
 * The very first answer from a family only sets the mark, so what came
 * before this phone ever asked is not shown as new.
 */
class DotsWatch(private val marks: Marks) {

    /** What one family's answer means for the phone. */
    enum class Outcome { NOTHING, RELOAD_ON_SCREEN, FAMILY_DOT }

    /** Where the marks and dots are kept (saved, so a restart does not show seen things as new). */
    interface Marks {
        fun mark(familyId: String): Long?
        fun setMark(familyId: String, latest: Long)
        fun hasNew(familyId: String): Boolean
        fun setHasNew(familyId: String, value: Boolean)
    }

    /** The `after` to ask [familyId]'s box with: null the first time. */
    fun after(familyId: String): Long? = marks.mark(familyId)

    @Synchronized
    fun answered(familyId: String, newNotices: Int, latest: Long, onScreen: Boolean): Outcome {
        val before = marks.mark(familyId)
        marks.setMark(familyId, latest)
        // First answer, or a box whose list started over (its numbers are
        // below the mark): only learn where the list is now.
        if (before == null || latest < before) return Outcome.NOTHING
        if (newNotices <= 0) return Outcome.NOTHING
        if (onScreen) return Outcome.RELOAD_ON_SCREEN
        marks.setHasNew(familyId, true)
        return Outcome.FAMILY_DOT
    }

    /** [familyId] is on screen: whatever lit its dot is in front of this person now. */
    @Synchronized
    fun opened(familyId: String) { if (marks.hasNew(familyId)) marks.setHasNew(familyId, false) }

    fun withNew(familyIds: Collection<String>): Set<String> = familyIds.filter { marks.hasNew(it) }.toSet()
}

/** [DotsWatch.Marks] in the phone's preferences. */
class PrefsDotsMarks(private val prefs: android.content.SharedPreferences) : DotsWatch.Marks {
    private fun markKey(id: String) = FamilyStateManifest.dotsMarkKey(id)
    private fun newKey(id: String) = FamilyStateManifest.dotsNewKey(id)
    override fun mark(familyId: String): Long? =
        if (prefs.contains(markKey(familyId))) prefs.getLong(markKey(familyId), 0L) else null
    override fun setMark(familyId: String, latest: Long) { prefs.edit().putLong(markKey(familyId), latest).apply() }
    override fun hasNew(familyId: String): Boolean = prefs.getBoolean(newKey(familyId), false)
    override fun setHasNew(familyId: String, value: Boolean) { prefs.edit().putBoolean(newKey(familyId), value).apply() }
}

/**
 * How many new messages each chat dot shows, counted from the messages
 * themselves against the time this person last had that chat open.
 *
 * The box's conversation list always says 0 unread (it does not track
 * reads per person), so a count taken from it hides every dot of a
 * one-to-one chat that already has a row. The route's number still
 * counts if a box ever sends a real one.
 */
object DotCounts {
    /** Messages from [partnerHex] to this person, outside any group, after [since] (seconds). */
    fun direct(recent: List<win.tinyweb.wire.TinyMessage>, partnerHex: String, since: Long, routeUnread: Int = 0): Int {
        val partner = win.tinyweb.wire.Hex.decode(partnerHex)
        val counted = recent.count {
            it.sessionId.isEmpty() &&
                it.header.timestamp > since && it.header.senderPubkey.contentEquals(partner)
        }
        return maxOf(routeUnread, counted)
    }

    /** Messages in the group [groupHex] after [since] (seconds) that someone else sent. */
    fun group(recent: List<win.tinyweb.wire.TinyMessage>, groupHex: String, myPubkey: ByteArray, since: Long): Int =
        recent.count {
            it.sessionId.isNotEmpty() && win.tinyweb.wire.Hex.encode(it.header.groupId).equals(groupHex, true) &&
                it.header.timestamp > since && !it.header.senderPubkey.contentEquals(myPubkey)
        }
}
