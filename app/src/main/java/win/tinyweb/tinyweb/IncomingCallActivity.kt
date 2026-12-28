package win.tinyweb.tinyweb

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import win.tinyweb.tinyweb.ui.theme.TinyWebTheme
import win.tinyweb.wire.CallPhase

/**
 * K28: dedicated incoming-call activity launched by the wake
 * notification's full-screen intent. Unlike [MainActivity] (the normal
 * launcher activity), this activity exists only to take over the lock
 * screen like a phone call: it is declared/configured to show when
 * locked and turn the screen on, requests keyguard dismissal where the
 * platform needs it, shows the call and only the call ([LockScreenCall],
 * driven by [PhoneModel.handleCallWake]), and finishes once the call ends
 * or turns out to be over already: nothing else of the app may be
 * reachable from a locked phone. Created only from the
 * full-screen/content intent in [CallWakeNotifier]; never a launcher.
 */
class IncomingCallActivity : ComponentActivity() {
    private val phone: PhoneModel by lazy { androidx.lifecycle.ViewModelProvider(this)[PhoneViewModel::class.java].phone }
    private var sawLiveCall = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val keyguardManager = getSystemService(KeyguardManager::class.java)
        val keyguardLocked = keyguardManager?.isKeyguardLocked == true
        val deviceLocked = if (Build.VERSION.SDK_INT >= 24) {
            keyguardManager?.isDeviceLocked == true
        } else {
            keyguardLocked
        }
        val callIdHex = intent?.getStringExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID)
        Log.i(
            PUSH_LOG_TAG,
            "push: incoming-call activity created call=${callIdHex?.take(8) ?: "none"} " +
                "keyguardLocked=$keyguardLocked deviceLocked=$deviceLocked " +
                "shownOverLockScreen=$keyguardLocked showWhenLocked=true turnScreenOn=true",
        )
        // Where the platform needs it: a non-secure keyguard can be
        // dismissed outright so the call takes the whole screen; a
        // secure keyguard stays in place and this activity shows over
        // it (dismissing it would demand the user's credential before
        // they could even see who is calling).
        if (keyguardLocked && Build.VERSION.SDK_INT >= 26) {
            if (keyguardManager.isKeyguardSecure) {
                Log.i(PUSH_LOG_TAG, "push: incoming-call activity showing over a secure keyguard; not requesting dismissal")
            } else {
                keyguardManager.requestDismissKeyguard(
                    this,
                    object : KeyguardManager.KeyguardDismissCallback() {
                        override fun onDismissSucceeded() {
                            Log.i(PUSH_LOG_TAG, "push: incoming-call activity keyguard dismissal succeeded")
                        }

                        override fun onDismissCancelled() {
                            Log.i(PUSH_LOG_TAG, "push: incoming-call activity keyguard dismissal cancelled; still showing over the lock screen")
                        }

                        override fun onDismissError() {
                            Log.w(PUSH_LOG_TAG, "push: incoming-call activity keyguard dismissal failed; still showing over the lock screen")
                        }
                    },
                )
            }
        }

        setContent {
            TinyWebTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) { LockScreenCall(phone) }
                }
            }
        }
        // Once the call this activity presented ends (declined, answered
        // and hung up, or missed), leave the lock screen as it was.
        lifecycleScope.launch {
            phone.shownCall.collect { call ->
                if (call.phase != CallPhase.IDLE) {
                    sawLiveCall = true
                } else if (sawLiveCall) {
                    finish()
                }
            }
        }
        handleWakeIntent(intent)
    }

    override fun onStart() { super.onStart(); phone.screenShown() }

    override fun onStop() { phone.screenHidden(); super.onStop() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
    }

    private fun handleWakeIntent(intent: Intent?) {
        val callIdHex = intent?.getStringExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID)
        intent?.removeExtra(CallWakeNotifier.EXTRA_WAKE_CALL_ID)
        val asking = phone.handleCallWake(callIdHex, intent?.getStringExtra(CallWakeNotifier.EXTRA_WAKE_FAMILY_ID))
        lifecycleScope.launch {
            asking?.join()
            if (phone.shownCall.first().phase != CallPhase.IDLE) return@launch
            // The call is over: leave the lock screen as it was. On an
            // unlocked phone the tap still opens the app.
            if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false) {
                startActivity(Intent(this@IncomingCallActivity, MainActivity::class.java))
            }
            finish()
        }
    }
}
