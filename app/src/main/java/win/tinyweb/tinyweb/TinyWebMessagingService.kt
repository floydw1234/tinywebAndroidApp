package win.tinyweb.tinyweb

import android.os.PowerManager
import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import win.tinyweb.wire.Calls
import win.tinyweb.wire.NodeClient

/**
 * FCM service (K24, wake reliability K27). Token rotation re-registers
 * with the family box; a {"kind":"call-wake"} data message asks the box
 * for this device's pending call signals and raises the incoming call
 * only when a live invite is actually waiting — never a fake call.
 *
 * Locked/asleep path: this Firebase version's messaging service has
 * no goAsync()-style handle, and returning from [onMessageReceived]
 * lets the service stop and Android doze/reclaim the process before a
 * fire-and-forget coroutine finishes asking the box — the wake then
 * silently does nothing and the invite rings out. The wake is
 * therefore handled synchronously on FCM's worker thread (blocking
 * HTTP is safe there) under a partial wake lock with a bounded
 * timeout, released in `finally`. Every step logs under
 * [PUSH_LOG_TAG]: wake received, fetch result count, decision,
 * notification posted; a wake that does nothing says why.
 */
class TinyWebMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Log.i(PUSH_LOG_TAG, "push: new FCM token prefix=${PushRegistrationLogic.tokenPrefix(token)}")
        PushRegistrar.registerToken(applicationContext, token)
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        val data = remoteMessage.data
        if (!CallWake.isCallWake(data)) {
            Log.i(PUSH_LOG_TAG, "push: ignoring a push that is not a call wake (kind=${data[CallWake.DATA_KIND_KEY]})")
            return
        }
        Log.i(
            PUSH_LOG_TAG,
            "push: call-wake received priority=${remoteMessage.priority}, " +
                "checking the family box for a waiting call",
        )
        val wakeLock = try {
            getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TinyWeb:CallWake")
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: could not create a wake lock for the call wake: ${e.message}")
            null
        }
        try {
            try {
                wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
            } catch (e: Exception) {
                Log.w(PUSH_LOG_TAG, "push: could not hold the wake lock for the call wake: ${e.message}")
            }
            handleCallWake()
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: call-wake handling failed: ${e.message}")
        } finally {
            try {
                if (wakeLock?.isHeld == true) wakeLock.release()
            } catch (e: Exception) {
                Log.w(PUSH_LOG_TAG, "push: releasing the call-wake lock failed: ${e.message}")
            }
        }
    }

    private fun handleCallWake() {
        val families = try {
            FamilyStore(applicationContext).loadAll().filter { it.identity.enrolled }
        } catch (e: FamilyStoreOpenException) {
            Log.e(PUSH_LOG_TAG, "push: family store could not be opened; call-wake refused: ${e.cause?.message ?: e.message}", e)
            return
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: call-wake could not load this phone's families: ${e.message}")
            return
        }
        if (families.isEmpty()) {
            Log.i(PUSH_LOG_TAG, "push: call-wake received but this phone is not enrolled; doing nothing")
            return
        }
        val now = System.currentTimeMillis() / 1000
        for (family in families) {
            val identity = family.identity
            val nodeUrl = win.tinyweb.wire.NodeUrlGate.resolvedBaseUrl(identity.nodeBaseUrl)
            if (nodeUrl == null) {
                Log.i(PUSH_LOG_TAG, "push: call-wake skipped — family box URL not set")
                continue
            }
            // Full list for this device, WITHOUT the foreground poll
            // cursor: polling may already have advanced past a waiting
            // invite, so liveness is judged from this list itself.
            // One retry: a radio/network still waking from doze can
            // fail the first ask inside the wake's short window.
            var rows = try {
                NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, family.tlsCertSha256)
                    .callSignals(identity, since = 0L)
            } catch (e: Exception) {
                Log.w(PUSH_LOG_TAG, "push: call-wake could not ask the family box for waiting calls (will retry once): ${e.message}")
                null
            }
            if (rows == null) {
                Thread.sleep(2_000)
                rows = try {
                    NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, family.tlsCertSha256)
                        .callSignals(identity, since = 0L)
                } catch (e: Exception) {
                    Log.w(PUSH_LOG_TAG, "push: call-wake could not ask the family box for waiting calls: ${e.message}")
                    continue
                }
            }
            val signalRows = rows ?: continue
            val decision = CallWake.decide(signalRows, now, ActiveCallRegistry.activeCallIdHex)
            Log.i(
                PUSH_LOG_TAG,
                "push: wake check saw ${signalRows.size} signal(s), ${signalRows.count { it.kind == Calls.KIND_INVITE }} invite(s); " +
                    "decision: ${CallWake.decisionReason(signalRows, decision)}",
            )
            when (decision) {
                is CallWake.Decision.Ring -> {
                    val callIdHex = decision.invite.callIdHex
                    Log.i(PUSH_LOG_TAG, "push: live call invite found, raising the incoming call")
                    ActiveCallRegistry.markActive(callIdHex)
                    val posted = CallWakeNotifier.showIncomingCall(applicationContext, callIdHex)
                    Log.i(PUSH_LOG_TAG, "push: incoming-call notification posted=$posted for call=${callIdHex.take(8)}")
                    return
                }
                is CallWake.Decision.AlreadyHandling -> {
                    Log.i(PUSH_LOG_TAG, "push: call-wake for a call already being shown; not ringing again")
                    return
                }
                CallWake.Decision.NoLiveInvite -> {
                    // This family has nothing waiting; another family might.
                }
            }
        }
        Log.i(PUSH_LOG_TAG, "push: call-wake checked, no live call invite is waiting; doing nothing")
    }

    private companion object {
        /** Bounded: long enough for the fetch + one retry, never an open-ended hold. */
        const val WAKE_LOCK_TIMEOUT_MS: Long = 60_000L
    }
}
