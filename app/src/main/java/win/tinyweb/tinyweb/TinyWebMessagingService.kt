package win.tinyweb.tinyweb

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import win.tinyweb.wire.Calls
import win.tinyweb.wire.NodeClient

/**
 * FCM service (K24). Token rotation re-registers with the family box;
 * a {"kind":"call-wake"} data message asks the box for this device's
 * pending call signals and raises the incoming call only when a live
 * invite is actually waiting — never a fake call.
 */
class TinyWebMessagingService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        Log.i(PUSH_LOG_TAG, "push: call-wake received, checking the family box for a waiting call")
        scope.launch { handleCallWake() }
    }

    private fun handleCallWake() {
        val families = try {
            FamilyStore(applicationContext).loadAll().filter { it.identity.enrolled }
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
            val nodeUrl = identity.nodeBaseUrl.ifBlank { "https://dev.tinyweb.win/api" }
            // Full list for this device, WITHOUT the foreground poll
            // cursor: polling may already have advanced past a waiting
            // invite, so liveness is judged from this list itself.
            val rows = try {
                NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY)
                    .callSignals(identity, since = 0L)
            } catch (e: Exception) {
                Log.w(PUSH_LOG_TAG, "push: call-wake could not ask the family box for waiting calls: ${e.message}")
                continue
            }
            val decision = CallWake.decide(rows, now, ActiveCallRegistry.activeCallIdHex)
            Log.i(
                PUSH_LOG_TAG,
                "push: wake check saw ${rows.size} signal(s), ${rows.count { it.kind == Calls.KIND_INVITE }} invite(s); " +
                    "decision: ${CallWake.decisionReason(rows, decision)}",
            )
            when (decision) {
                is CallWake.Decision.Ring -> {
                    val callIdHex = decision.invite.callIdHex
                    Log.i(PUSH_LOG_TAG, "push: live call invite found, raising the incoming call")
                    ActiveCallRegistry.markActive(callIdHex)
                    CallWakeNotifier.showIncomingCall(applicationContext, callIdHex)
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
}
