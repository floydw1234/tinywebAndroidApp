package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Announcements
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.NodeAnnouncement
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.HouseAnnouncements

/** The house intercom: announcements to everyone in the house. */
class AnnouncementsController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    /** The message to show at the top of the House at [now]: the newest still showing and not closed, or null. */
    fun houseAnnouncementBanner(now: Long = nowSeconds()): NodeAnnouncement? =
        houseAnnouncementBanner(state.announcements, host.family()?.dismissedAnnouncementIds.orEmpty(), now)

    /** The banner author's name, from the loaded members; "Announcement" when unknown. */
    fun announcementAuthorName(announcement: NodeAnnouncement): String =
        announcementAuthorName(state.members, announcement)

    fun clearIntercomNotice() = host.update { it.copy(intercomNotice = null) }

    fun loadAnnouncements() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch { loadAnnouncementsInternal(id) }
    }

    /**
     * Mirrors iOS `loadAnnouncements`: (1) GET /announcements,
     * newest first; (2) /content/recent type 179 envelopes via
     * [Announcements.nodeAnnouncement], with the member resolved
     * from the household roster by device pubkey; (3)
     * merge. Any failure keeps the last-good list and surfaces
     * "Could not load announcements. <plain error>" as the house
     * warning in [UiState.announcementsError] (the Android
     * equivalent of iOS's refresh-step warning, following how
     * chores surface `choresError`).
     */
    internal suspend fun loadAnnouncementsInternal(id: Identity) {
        var firstError: Exception? = null
        var fromEndpoint: List<NodeAnnouncement> = emptyList()
        try {
            val listed = withContext(Dispatchers.IO) { host.client().announcements(id) }
            host.update { it.copy(announcementsCan = listed.can) }
            fromEndpoint = listed.rows.sortedByDescending { it.createdAt }
        } catch (e: Exception) {
            firstError = e
        }
        var fromRecent: List<NodeAnnouncement> = emptyList()
        try {
            val envelopes = withContext(Dispatchers.IO) {
                host.client().contentRecent(id, id.deviceHex(), ContentTypes.ANNOUNCEMENT, 20)
            }
            var roster = state.householdDevices
            if (roster.isEmpty()) {
                try {
                    val devices = withContext(Dispatchers.IO) { host.client().householdDevices(id) }
                    roster = devices.members
                    host.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
                } catch (e: Exception) { /* recent members stay empty when the roster cannot be read */ }
            }
            fromRecent = envelopes
                .filter { it.contentType == ContentTypes.ANNOUNCEMENT }
                .mapNotNull { Announcements.nodeAnnouncement(it.envelope) }
                .map { Announcements.withResolvedMember(it, roster) }
        } catch (e: Exception) {
            if (firstError == null) firstError = e
        }
        val error = firstError
        if (error != null) {
            android.util.Log.w("TinyWeb", "announcements fetch failed: ${HumanError.detail(error)}")
            host.update { it.copy(announcementsError = "Could not load announcements. ${HumanError.forThrowable(error)}") }
            return
        }
        host.update {
            it.copy(announcements = Announcements.merge(fromEndpoint, fromRecent), announcementsError = null)
        }
    }

    /**
     * Posts one house-wide announcement that shows for [showForSeconds]
     * (4 hours, 1 day or 1 week). The box says who may; [onSuccess]
     * clears what was typed. Messages closed before stay closed.
     */
    fun postAnnouncement(text: String, showForSeconds: Long = Announcements.DEFAULT_SHOW_FOR_SECONDS, onSuccess: () -> Unit = {}) {
        val notice = announcementPostNotice(text)
        host.update { it.copy(intercomNotice = notice) }
        if (notice != null) return
        host.request(
            failing = { e ->
                android.util.Log.w("TinyWeb", "announcement post failed: ${HumanError.detail(e)}")
                host.update { it.copy(intercomNotice = HumanError.forThrowable(e)) }
            },
        ) { id ->
            withContext(Dispatchers.IO) {
                host.client().submitAnnouncement(id, Announcements.buildEnvelope(id, text.trim(), nowSeconds(), showForSeconds))
            }
            onSuccess()
            loadAnnouncementsInternal(id)
        }
    }

    /**
     * Closes the banner: the id is kept per family on this phone, with
     * the ids closed before that the box still lists, so an older
     * message that comes back is one never closed here.
     */
    fun dismissHouseAnnouncement(announcement: NodeAnnouncement) {
        host.updateFamily {
            it.copy(dismissedAnnouncementIds = HouseAnnouncements.closedAfter(it.dismissedAnnouncementIds, announcement, state.announcements))
        }
    }
}
