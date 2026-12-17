package win.tinyweb.tinyweb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * The "Calls" notification for a push-woken incoming call (K24): a
 * high-importance channel with a full-screen intent that opens
 * [IncomingCallActivity] (K28: a dedicated activity that shows over
 * the lock screen and turns the screen on), which hands the call id
 * to the existing K7 incoming-call UI. The notification itself
 * carries no caller name — the wake payload had none, and the name
 * appears in the call UI once the box's signals have been loaded there.
 */
object CallWakeNotifier {
    const val CHANNEL_ID = "tinyweb_calls"
    const val EXTRA_WAKE_CALL_ID = "win.tinyweb.tinyweb.WAKE_CALL_ID"
    /** Which of this phone's families the call rang for. */
    const val EXTRA_WAKE_FAMILY_ID = "win.tinyweb.tinyweb.WAKE_FAMILY_ID"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Incoming family calls"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
    }

    fun notificationId(callIdHex: String): Int = 10_000 + (callIdHex.hashCode() and 0x3FFF)

    /** Full-screen intent that opens the incoming call [callIdHex] over the lock screen. */
    fun openCallIntent(context: Context, callIdHex: String, familyId: String): Intent =
        Intent(context, IncomingCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_WAKE_CALL_ID, callIdHex)
            putExtra(EXTRA_WAKE_FAMILY_ID, familyId)
        }

    /** Post the incoming-call notification; false (and a log line) when it could not be posted. */
    @Suppress("DEPRECATION") // PRIORITY_MAX only for pre-channel (pre-O) heads-up priority.
    fun showIncomingCall(context: Context, callIdHex: String, familyId: String): Boolean {
        ensureChannel(context)
        val intent = openCallIntent(context, callIdHex, familyId)
        val pending = PendingIntent.getActivity(
            context, notificationId(callIdHex), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Generic content only (no caller name), so it may show on the lock screen.
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("Incoming call")
            .setContentText("A family member is calling.")
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setPriority(Notification.PRIORITY_MAX)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .build()
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm == null) {
            android.util.Log.w(PUSH_LOG_TAG, "push: notification manager unavailable; incoming-call notification NOT posted")
            return false
        }
        val fullScreenGranted = Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()
        if (!fullScreenGranted) {
            // The OS has not granted full-screen calls to this app; the
            // high-importance notification still rings as a heads-up.
            android.util.Log.i(PUSH_LOG_TAG, "push: full-screen intent not granted by the OS; posting a heads-up call notification")
        }
        return try {
            nm.notify(notificationId(callIdHex), notification)
            android.util.Log.i(
                PUSH_LOG_TAG,
                "push: incoming-call notification posted id=${notificationId(callIdHex)} call=${callIdHex.take(8)} fullScreenGranted=$fullScreenGranted",
            )
            true
        } catch (e: Exception) {
            android.util.Log.w(PUSH_LOG_TAG, "push: incoming-call notification NOT posted: ${e.message}")
            false
        }
    }

    fun cancel(context: Context, callIdHex: String) {
        if (callIdHex.isBlank()) return
        try {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(notificationId(callIdHex))
        } catch (e: Exception) { }
    }
}
