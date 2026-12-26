package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import win.tinyweb.wire.EventRsvps
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeEventRsvp
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Records

/** The family's events and who is coming. */
class EventsController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    fun loadEvents() = host.run {
        val id = host.identity() ?: return@run
        val evs = host.client().events(id)
        host.update { it.copy(events = evs) }
        loadRsvpsForEvents(id, evs)
    }

    /**
     * The house load's read of the calendar: the events, and the answers
     * for those not over yet, so the Kitchen can show a dot for one this
     * person has not answered before anyone opens it. A failed events
     * read is rethrown for the house load's banner.
     */
    internal suspend fun loadEventsThrowing(id: Identity) {
        val evs = withContext(Dispatchers.IO) { host.client().events(id) }
        host.update { it.copy(events = evs) }
        val now = nowSeconds()
        loadRsvpsForEvents(id, evs.filter { !it.deleted && it.endUnix > now })
    }

    private fun rsvpKey(eventIdHex: String): String = eventIdHex.trim().lowercase()

    /** Resolved answers (latest per member) already loaded for one event. */
    fun rsvpsForEvent(eventIdHex: String): List<NodeEventRsvp> =
        state.rsvpsByEvent[rsvpKey(eventIdHex)] ?: emptyList()

    /** This phone's current answer for one event: "yes", "no", or null when there is no response yet. */
    fun myRsvpStatus(eventIdHex: String): String? =
        EventRsvps.myStatus(rsvpsForEvent(eventIdHex), host.identity()?.memberHex())

    /**
     * Fetches answers for one event and folds them latest-per-member.
     * A failure is recorded on that event in plain words and the
     * last good answers are kept — it never reads as an empty list.
     */
    private suspend fun loadRsvpsForEvent(id: Identity, eventIdHex: String) {
        val key = rsvpKey(eventIdHex)
        try {
            // Off the main thread here, whoever calls: after an RSVP this ran
            // on the main thread, Android refused the network call, and the
            // card said "Answers aren't available right now" until the next
            // refresh (bug 4, Dec 25).
            val fetched = withContext(Dispatchers.IO) { host.client().eventRsvps(id, key) }
            host.update {
                it.copy(
                    rsvpsByEvent = it.rsvpsByEvent + (key to EventRsvps.resolve(fetched)),
                    rsvpErrorsByEvent = it.rsvpErrorsByEvent - key,
                )
            }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "event answers fetch failed event=${key.take(8)}: ${HumanError.detail(e)}")
            host.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to HumanError.forThrowable(e))) }
        }
    }

    /** Refreshes answers for every loaded event, one event at a time. */
    private suspend fun loadRsvpsForEvents(id: Identity, evs: List<NodeClient.EventRow>) {
        for (event in evs) loadRsvpsForEvent(id, event.eventIdHex)
    }

    /**
     * Posts this phone's answer for one event ("yes" or "no") as a
     * newer type-180 RSVP, then reloads that event's answers so the
     * screen shows the box's answer, not just the tap. A failure is
     * recorded on that event's answer section.
     */
    fun postRsvp(eventIdHex: String, status: String) {
        val key = rsvpKey(eventIdHex)
        if (status != EventRsvps.GOING_STATUS && status != EventRsvps.NOT_GOING_STATUS) {
            host.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to "That answer could not be sent. Please try again.")) }
            return
        }
        if (state.rsvpPostingEventIds.contains(key)) return
        // Tapping your current answer again posts nothing new.
        if (myRsvpStatus(key) == status) return
        host.update { it.copy(rsvpPostingEventIds = it.rsvpPostingEventIds + key) }
        host.request(
            failing = { e ->
                android.util.Log.w("TinyWeb", "event answer post failed event=${key.take(8)}: ${HumanError.detail(e)}")
                host.update { it.copy(rsvpErrorsByEvent = it.rsvpErrorsByEvent + (key to HumanError.forThrowable(e))) }
            },
            always = {
                host.update { it.copy(rsvpPostingEventIds = it.rsvpPostingEventIds - key) }
            },
        ) { id ->
            val now = System.currentTimeMillis() / 1000
            val envelope = withContext(Dispatchers.IO) {
                EventRsvps.buildEnvelope(id, key, status, now)
            }
            withContext(Dispatchers.IO) { host.client().submitEventRsvp(id, envelope) }
            loadRsvpsForEvent(id, key)
        }
    }

    fun createEvent(title: String, startUnix: Long, endUnix: Long, onSaved: () -> Unit = {}) {
        host.run {
            val id = host.signedIn()
            require(title.trim().isNotEmpty()) { "Event needs a title." }
            require(endUnix >= startUnix) { "Event end is before its start." }
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventEnvelope(id, Records.newEvent(id, title.trim(), startUnix, endUnix, now))
            host.client().submitEvent(id, env)
            onSaved()
            host.update { it.copy(notice = "Event created.") }
            val evs = host.client().events(id); host.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }

    /** True when this phone created [event] (the only viewer offered Edit/Delete). */
    fun isMyEvent(event: NodeClient.EventRow): Boolean = isEventCreator(event, host.identity()?.memberHex())

    /**
     * Saves a new version of an existing event: same id/creator/creation
     * time, updatedAt strictly later, stored notes/location/timezone/
     * all_day/rrule carried unchanged. A box refusal surfaces in plain words.
     */
    fun updateEvent(event: NodeClient.EventRow, title: String, startUnix: Long, endUnix: Long, onSaved: () -> Unit = {}) {
        host.run {
            val id = host.signedIn()
            require(title.trim().isNotEmpty()) { "Event needs a title." }
            require(endUnix >= startUnix) { "Event end is before its start." }
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventVersionEnvelope(id, Records.existingRecord(event), title.trim(), startUnix, endUnix, now)
            host.client().updateEvent(id, event.eventIdHex, env)
            onSaved()
            host.update { it.copy(notice = "Event updated.") }
            val evs = host.client().events(id); host.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }

    /**
     * Deletes an event via its signed tombstone version. RSVPs are
     * separate records keyed by event id, so there is no RSVP cleanup.
     */
    fun deleteEvent(event: NodeClient.EventRow) {
        host.run {
            val id = host.signedIn()
            val now = System.currentTimeMillis() / 1000
            val env = Records.buildEventTombstoneEnvelope(id, Records.existingRecord(event), now)
            host.client().deleteEvent(id, event.eventIdHex, env)
            host.update { it.copy(notice = "Event deleted.") }
            val evs = host.client().events(id); host.update { it.copy(events = evs) }
            loadRsvpsForEvents(id, evs)
        }
    }
}
