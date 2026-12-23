package win.tinyweb.tinyweb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeUrlGate
import win.tinyweb.wire.PushNotice
import win.tinyweb.wire.PushNotices

/**
 * Notifications for everything but calls. The push says only that there is
 * something ({"kind":"notice"}); this phone asks its families' boxes what,
 * and shows it in the box's own words. The family on screen shows its news
 * itself, so nothing is posted for that one.
 */
object Notices {
    const val DATA_KIND_NOTICE = "notice"
    const val CHANNEL_ID = "tinyweb_notices"
    /** Which of this phone's families the tapped notification came from. */
    const val EXTRA_FAMILY_ID = "win.tinyweb.tinyweb.NOTICE_FAMILY_ID"

    fun isNotice(data: Map<String, String>): Boolean = data[CallWake.DATA_KIND_KEY] == DATA_KIND_NOTICE

    /** A notification to post: from [familyId], or from a family that could not be asked (null). */
    data class Shown(val familyId: String?, val notice: PushNotice)

    /** Posted when a push came and a box it may have come from could not be asked. */
    val UNKNOWN = PushNotice(0, "TinyWeb", "Something new in TinyWeb")

    /** How far each family has been read on this phone. Null is never. */
    class Seen(private val prefs: SharedPreferences) {
        fun after(familyId: String): Long? =
            FamilyStateManifest.noticesSeenKey(familyId).let { if (prefs.contains(it)) prefs.getLong(it, 0) else null }

        fun set(familyId: String, latest: Long) =
            prefs.edit().putLong(FamilyStateManifest.noticesSeenKey(familyId), latest).apply()
    }

    /**
     * Ask [families] what is new and remember how far each was read. [ask]
     * answers null when a box cannot be reached; that family is asked for
     * the same again next time.
     */
    fun check(families: List<String>, onScreen: String?, seen: Seen, ask: (String, Long?) -> PushNotices?): List<Shown> {
        var unanswered = false
        val shown = mutableListOf<Shown>()
        for (id in families) {
            val answer = ask(id, seen.after(id))
            if (answer == null) {
                if (id != onScreen) unanswered = true
                continue
            }
            seen.set(id, answer.latest)
            if (id != onScreen) answer.notices.mapTo(shown) { Shown(id, it) }
        }
        // The push may have been about the one who did not answer, whatever the others say.
        if (unanswered) shown += Shown(null, UNKNOWN)
        return shown
    }

    @Volatile private var familyOnScreen: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A notice push arrived. Blocks: call it off the main thread. */
    fun pushed(context: Context) {
        val families = enrolled(context) ?: return
        val shown = read(context, families)
        Log.i(PUSH_LOG_TAG, "push: notice checked with ${families.size} family box(es), ${shown.size} to show")
        // Everyone answered: an earlier one from nobody in particular is explained now.
        if (shown.none { it.familyId == null }) clear(context, "")
        shown.forEach { post(context, it) }
    }

    /** [familyId]'s screens are showing: its notifications have done their work, and what is new is seen there. */
    fun onScreen(context: Context, familyId: String?) {
        familyOnScreen = familyId
        if (familyId == null) return
        scope.launch {
            clear(context, familyId)
            enrolled(context)?.filter { it.id == familyId }?.let { read(context, it) }
        }
    }

    fun offScreen() { familyOnScreen = null }

    /** One at a time, so that nothing is shown twice. */
    @Synchronized
    private fun read(context: Context, families: List<Family>): List<Shown> {
        val byId = families.associateBy { it.id }
        val seen = Seen(context.getSharedPreferences(FamilyStateManifest.NOTICES_SEEN_PREFS, Context.MODE_PRIVATE))
        return check(byId.keys.toList(), familyOnScreen, seen) { id, after -> ask(byId.getValue(id), after) }
    }

    /** One retry: a radio still waking from doze can fail the first ask. */
    private fun ask(family: Family, after: Long?): PushNotices? {
        val nodeUrl = NodeUrlGate.resolvedBaseUrl(family.identity.nodeBaseUrl) ?: return null
        for (attempt in 1..2) {
            try {
                return NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, family.tlsCertSha256).pushNotices(family.identity, after)
            } catch (e: Exception) {
                Log.w(PUSH_LOG_TAG, "push: could not ask a family box what is new (try $attempt): ${e.message}")
            }
            if (attempt == 1) Thread.sleep(2_000)
        }
        return null
    }

    private fun enrolled(context: Context): List<Family>? =
        try {
            FamilyStore(context.applicationContext).loadAll().filter { it.identity.enrolled }
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: notices could not load this phone's families: ${e.message}")
            null
        }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Messages and news", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Messages, visits, games and news from your family and neighborhoods"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
    }

    private fun post(context: Context, shown: Shown) {
        ensureChannel(context)
        val id = shown.notice.id.toInt()
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Its own address, so that each family's notifications open that family.
            data = android.net.Uri.fromParts("tinyweb-notice", shown.familyId.orEmpty(), null)
            putExtra(EXTRA_FAMILY_ID, shown.familyId)
        }
        val pending = PendingIntent.getActivity(
            context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(shown.notice.title)
            .setContentText(shown.notice.text)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(shown.familyId.orEmpty(), id, notification)
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: a notice was NOT posted: ${e.message}")
        }
    }

    /** Take down [familyId]'s notifications, and the one from nobody in particular. */
    private fun clear(context: Context, familyId: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.activeNotifications
                .filter { it.notification.channelId == CHANNEL_ID && it.tag.orEmpty() in listOf(familyId, "") }
                .forEach { nm.cancel(it.tag, it.id) }
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: clearing notices failed: ${e.message}")
        }
    }
}
