package win.tinyweb.tinyweb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * K27 wiring that JVM unit tests cannot execute (Android service/activity/
 * notification glue), pinned by reading the shipped sources — the same
 * convention as InviteFlowTest. Behavioural rules stay in PushWakeTest /
 * CallAudioPolicyTest; these only prove the locked-wake and answer-audio
 * mechanisms are actually wired in.
 */
class LockedWakeAudioWiringTest {

    private fun source(rel: String): String {
        val candidates = listOf(File("src/main/$rel"), File("app/src/main/$rel"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$rel not found from ${File("").absolutePath}")
        return file.readText()
    }

    /** Source slice from [startMarker] up to the next member/function at the same level. */
    private fun section(source: String, startMarker: String): String {
        val start = source.indexOf(startMarker)
        assertTrue("missing $startMarker", start >= 0)
        val rest = source.substring(start)
        val next = Regex("\n    (private )?fun ").find(rest, 1)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    // ---- locked wake path ----

    @Test fun messagingServiceHoldsWakeLockUntilWakeHandled() {
        // FirebaseMessagingService (firebase-messaging 24) has no goAsync();
        // the wake must be handled synchronously under a wake lock so the
        // process/CPU survive the fetch instead of dozing mid-ask.
        val src = source("java/win/tinyweb/tinyweb/TinyWebMessagingService.kt")
        assertTrue("FCM wake must hold a partial wake lock while fetching", src.contains("PARTIAL_WAKE_LOCK"))
        assertTrue("the wake lock must be released", src.contains(".release()"))
        assertTrue("Manifest must declare WAKE_LOCK", source("AndroidManifest.xml").contains("android.permission.WAKE_LOCK"))
    }

    @Test fun mainActivityShowsOverLockScreenAndTurnsScreenOn() {
        val kt = source("java/win/tinyweb/tinyweb/MainActivity.kt")
        assertTrue(kt.contains("setShowWhenLocked"))
        assertTrue(kt.contains("setTurnScreenOn"))
        val manifest = source("AndroidManifest.xml")
        assertTrue(manifest.contains("android:showWhenLocked=\"true\""))
        assertTrue(manifest.contains("android:turnScreenOn=\"true\""))
    }

    @Test fun notifierLogsThatTheNotificationWasPosted() {
        val src = source("java/win/tinyweb/tinyweb/CallWakeNotifier.kt")
        assertTrue("a posted wake must say so under TinyWebPush", src.contains("notification posted"))
    }

    // ---- K28: lock-screen takeover by a dedicated incoming-call activity ----

    @Test fun fullScreenIntentLaunchesDedicatedIncomingCallActivity() {
        val src = source("java/win/tinyweb/tinyweb/CallWakeNotifier.kt")
        assertTrue("full-screen intent must target the dedicated incoming-call activity", src.contains("IncomingCallActivity::class.java"))
        assertTrue("notification must use a full-screen intent", src.contains("setFullScreenIntent"))
    }

    @Test fun manifestDeclaresIncomingCallActivityOverLockScreen() {
        val manifest = source("AndroidManifest.xml")
        assertTrue("manifest must declare IncomingCallActivity", manifest.contains(".IncomingCallActivity"))
        // The activity element itself must carry the lock-screen flags.
        val start = manifest.indexOf(".IncomingCallActivity")
        val element = manifest.substring(start, manifest.indexOf(">", start))
        assertTrue("IncomingCallActivity must show when locked", element.contains("android:showWhenLocked=\"true\""))
        assertTrue("IncomingCallActivity must turn the screen on", element.contains("android:turnScreenOn=\"true\""))
    }

    @Test fun incomingCallActivityShowsOverLockScreenAndLogsKeyguardState() {
        val kt = source("java/win/tinyweb/tinyweb/IncomingCallActivity.kt")
        assertTrue(kt.contains("setShowWhenLocked"))
        assertTrue(kt.contains("setTurnScreenOn"))
        assertTrue("activity must request keyguard dismissal where the platform needs it", kt.contains("requestDismissKeyguard"))
        assertTrue("activity must read keyguard state at creation", kt.contains("isKeyguardLocked"))
        assertTrue("activity must log its creation under TinyWebPush", kt.contains("PUSH_LOG_TAG"))
        assertTrue("log must state the incoming-call activity was created", kt.contains("incoming-call activity created"))
        assertTrue("log must record keyguard state at creation", kt.contains("keyguardLocked"))
        assertTrue("activity must hand the wake call to the call engine", kt.contains("handleCallWake"))
    }

    // ---- answer-path audio ----

    @Test fun answerPathReassertsAudioAndForcesSendRecvTransceivers() {
        val engine = source("java/win/tinyweb/tinyweb/CallEngine.kt")
        val answer = section(engine, "fun setRemoteOfferAndAnswer")
        assertTrue("answering must re-assert in-call audio after the offer is set", answer.contains("beginCallAudio"))
        assertTrue("answering must force transceivers to SEND_RECV", answer.contains("SEND_RECV"))
    }

    @Test fun viewModelMarksAnsweredCallsAsAnswering() {
        val vm = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
        val accept = section(vm, "fun acceptCall()")
        assertTrue("acceptCall must start the engine as the answering side", accept.contains("answering = true"))
        val outgoing = section(vm, "fun startCall(")
        assertTrue("startCall must start the engine as the offering side", outgoing.contains("answering = false"))
    }
}
