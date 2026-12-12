package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallQuality
import win.tinyweb.wire.SdpAudioProtection
import win.tinyweb.wire.TurnCredentialsCache
import win.tinyweb.wire.TurnIceServer
import win.tinyweb.wire.TurnCredentials
import java.io.File

/** K29 app-side wiring that JVM tests cannot execute, pinned from the shipped sources. */
class CallReliabilityTest {

    private fun source(rel: String): String {
        val candidates = listOf(File("src/main/$rel"), File("app/src/main/$rel"))
        val file = candidates.firstOrNull { it.isFile } ?: error("$rel not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test fun qualityThresholdsMatchSpec() {
        assertEquals(CallQuality.Label.GOOD, CallQuality.label(50.0, 10.0, 150.0))
        assertEquals(CallQuality.Label.WEAK, CallQuality.label(51.0, 0.0, 0.0))
        assertEquals(CallQuality.Label.POOR, CallQuality.label(0.0, 0.0, 301.0))
        assertEquals("relayed", CallQuality.pathFor("relay"))
        assertEquals("direct", CallQuality.pathFor("host"))
    }

    @Test fun turnCacheLastsOneHour() {
        val cache = TurnCredentialsCache()
        cache.put(TurnCredentials(listOf(TurnIceServer(listOf("turn:a:3478"))), 0), 0)
        assertTrue(cache.get(3599) != null)
        assertTrue(cache.get(3600) == null)
    }

    @Test fun opusProtectionKeepsFingerprint() {
        val sdp = "v=0\r\na=fingerprint:sha-256 AA:BB\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10\r\n"
        val out = SdpAudioProtection.apply(sdp)
        assertTrue(out.contains("useinbandfec=1"))
        assertTrue(out.contains("usedtx=1"))
        assertTrue(out.contains("a=fingerprint:sha-256 AA:BB"))
    }

    @Test fun engineWiresRelayRestartProtectionAndStats() {
        val engine = source("java/win/tinyweb/tinyweb/CallEngine.kt")
        assertTrue(engine.contains("iceServers"))
        assertTrue(engine.contains("relay: peer connection ICE servers"))
        assertTrue(engine.contains("SdpAudioProtection.apply"))
        assertTrue(engine.contains("createRestartOffer"))
        assertTrue(engine.contains("IceRestart"))
        assertTrue(engine.contains("getStats"))
        assertTrue(engine.contains("onMediaFailed"))
        assertTrue(engine.contains("host candidates only"))
        // No credential values are ever logged: only the relay count line exists.
        assertTrue(engine.contains("relay=\${iceServerList.size}"))
    }

    @Test fun viewModelWiresFallbackReconnectingAndStatsPost() {
        val vm = source("java/win/tinyweb/tinyweb/AppViewModel.kt")
        assertTrue(vm.contains("turnCredentials"))
        assertTrue(vm.contains("fetchRelayServers"))
        assertTrue(vm.contains("sendRestartOffer"))
        assertTrue(vm.contains("sendRestartAnswer"))
        assertTrue(vm.contains("onMediaDisconnected"))
        assertTrue(vm.contains("postCallStats"))
        assertTrue(vm.contains("call stats"))
        assertTrue(vm.contains("requestStats"))
        // Call stats carry this device's pubkey (audit P1 #20), like iOS.
        assertTrue(vm.contains("id?.deviceHex()"))
        assertTrue(vm.contains("tracker.summary(reason"))
    }

    @Test fun pushRegistrarSendsBuildEnvironment() {
        val registrar = source("java/win/tinyweb/tinyweb/PushRegistrar.kt")
        assertTrue(registrar.contains("PushRegistrationLogic.pushEnvironment(BuildConfig.DEBUG)"))
        assertTrue(registrar.contains("pushRegister(family.identity, tok,"))
        assertTrue(registrar.contains("pushUnregister(family.identity)"))
    }

    @Test fun callUiShowsReconnectingAndQuality() {
        val ui = source("java/win/tinyweb/tinyweb/MainActivity.kt")
        assertTrue(ui.contains("Reconnecting…"))
        assertTrue(ui.contains("callQualityLabel"))
    }
}
