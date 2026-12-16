package win.tinyweb.tinyweb

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import win.tinyweb.wire.CALL_LOG_TAG
import win.tinyweb.wire.CallFingerprint
import win.tinyweb.wire.CallIce
import win.tinyweb.wire.CallQualitySample
import win.tinyweb.wire.SdpAudioProtection
import win.tinyweb.wire.TurnIceServer

/**
 * WebRTC media for one call, on Stream's Android WebRTC (the
 * maintained org.webrtc fork; see app/build.gradle.kts). Media is
 * direct phone-to-phone over DTLS-SRTP; this class never talks to
 * the family box — SDP/ICE leave and arrive through the signed
 * signaling in the view model. Relay servers fetched from the family
 * box at call setup are the only ICE servers (they also handle address
 * discovery). When none are available the ICE server list is empty and
 * WebRTC gathers local-network (host) candidates only (K29). Nothing is
 * recorded.
 *
 * Device audio path (K26): before the peer connection is built the
 * phone is put into MODE_IN_COMMUNICATION with audio focus held
 * ([beginCallAudio]); the local audio track is created enabled and
 * the remote audio track is enabled at full volume when it arrives;
 * video calls start on the speaker (Android 12+ via
 * setCommunicationDevice, older phones via isSpeakerphoneOn). When
 * the call ends, focus is abandoned and the previous audio mode is
 * restored. Every step logs under [CALL_LOG_TAG] and every failure
 * is logged — nothing on this path fails silently.
 */
class WebRtcCallEngine(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        /** Local SDP is ready (offer when [isOffer], else answer); the fingerprint is read from it by the caller. */
        fun onLocalDescription(sdp: String, isOffer: Boolean)
        fun onLocalCandidate(payloadJson: String)
        fun onMediaConnected()
        fun onMediaDisconnected()
        fun onMediaFailed()
        fun onMediaFailure(message: String)
    }

    private val eglBase: EglBase = EglBase.create()
    val eglContext: EglBase.Context get() = eglBase.eglBaseContext

    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var peer: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: VideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var remoteAudioTrack: AudioTrack? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var closed = false

    // Device audio session state, saved so close() can put it back.
    private var previousAudioMode: Int? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var audioFocusHeld = false
    private var speakerOn = false
    private var lobbyAudioRoute: CallAudioPolicy.LobbyAudioRoute? = null

    var isVideo: Boolean = false
        private set

    /** True when this engine answers an incoming call (vs offering one); logged so the two directions are distinguishable. */
    private var answeringCall: Boolean = false
    private fun directionLabel(): String = if (answeringCall) "incoming(answer)" else "outgoing(offer)"

    companion object {
        private const val STREAM_ID = "tinyweb-call"
        @Volatile private var factoryInitialized = false
        fun ensureFactoryInitialized(context: Context) {
            if (!factoryInitialized) {
                synchronized(this) {
                    if (!factoryInitialized) {
                        PeerConnectionFactory.initialize(
                            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions()
                        )
                        factoryInitialized = true
                    }
                }
            }
        }
    }

    /** Renderers are owned by the Compose UI; sinks are (re)attached whenever either side appears. */
    fun setLocalRenderer(local: SurfaceViewRenderer?) {
        localRenderer?.let { try { videoTrack?.removeSink(it) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: removing local renderer failed: ${e.message}", e) } }
        localRenderer = local
        local?.let { r -> videoTrack?.addSink(r) }
    }

    fun setRemoteRenderer(remote: SurfaceViewRenderer?) {
        remoteRenderer?.let { try { remoteVideoTrack?.removeSink(it) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: removing remote renderer failed: ${e.message}", e) } }
        remoteRenderer = remote
        remote?.let { r -> remoteVideoTrack?.addSink(r) }
    }

    /** Open local media and the peer connection. Video capture only starts for a video call. */
    fun start(video: Boolean, answering: Boolean = false, iceServers: List<TurnIceServer> = emptyList(), lobbyRoute: CallAudioPolicy.LobbyAudioRoute? = null) {
        check(!closed) { "engine already closed" }
        isVideo = video
        answeringCall = answering
        lobbyAudioRoute = lobbyRoute
        Log.i(CALL_LOG_TAG, "audio: call audio setup starting direction=${directionLabel()} video=$video lobbyRoute=$lobbyRoute")
        ensureFactoryInitialized(context)
        // Audio session first: mode + focus must be in place before the
        // audio device module starts recording/playout, or WebRTC audio
        // is silent or routed nowhere on many phones.
        beginCallAudio(speaker = CallAudioPolicy.speakerOnByDefault(video))
        val adm = JavaAudioDeviceModule.builder(context.applicationContext).createAudioDeviceModule()
        audioDeviceModule = adm
        Log.i(CALL_LOG_TAG, "audio: audio device module created (hardware AEC=${JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()}, hardware NS=${JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()})")
        val f = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
            .createPeerConnectionFactory()
        factory = f

        val audioSrc = f.createAudioSource(MediaConstraints())
        audioSource = audioSrc
        val aTrack = f.createAudioTrack("tinyweb-audio", audioSrc)
        aTrack.setEnabled(CallAudioPolicy.localAudioEnabled(CallAudioPolicy.DEFAULT_MUTED))
        audioTrack = aTrack
        Log.i(CALL_LOG_TAG, "audio: local audio track created id=${aTrack.id()} kind=${aTrack.kind()} enabled=${aTrack.enabled()} state=${aTrack.state()} (muted=${CallAudioPolicy.DEFAULT_MUTED})")

        if (video) startVideoCapture(f)

        val iceServerList = mutableListOf<PeerConnection.IceServer>()
        for (relay in iceServers) {
            if (relay.urls.isEmpty()) continue
            try {
                val builder = PeerConnection.IceServer.builder(relay.urls)
                if (relay.username.isNotEmpty()) builder.setUsername(relay.username)
                if (relay.credential.isNotEmpty()) builder.setPassword(relay.credential)
                iceServerList.add(builder.createIceServer())
            } catch (e: Exception) {
                Log.e(CALL_LOG_TAG, "relay: building a relay ICE server failed: ${e.message}", e)
            }
        }
        Log.i(
            CALL_LOG_TAG,
            if (iceServerList.isEmpty()) {
                "relay: peer connection ICE servers count=0 (host candidates only)"
            } else {
                "relay: peer connection ICE servers relay=${iceServerList.size} total=${iceServerList.size}"
            },
        )
        val config = PeerConnection.RTCConfiguration(iceServerList).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = f.createPeerConnection(config, peerObserver())
            ?: throw IllegalStateException("This phone could not start a call.")
        peer = pc
        pc.addTrack(aTrack, listOf(STREAM_ID))
        videoTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) }
        Log.i(CALL_LOG_TAG, "audio: peer connection built direction=${directionLabel()}, local audio track added enabled=${aTrack.enabled()} (video=$video, speakerOn=$speakerOn)")
    }

    /**
     * Put the phone into its in-call audio state: remember the current
     * mode, switch to MODE_IN_COMMUNICATION, take audio focus, then
     * route to speaker or earpiece. Failures are logged, never silent;
     * a refused focus request is a warning, not a silent call-killer.
     */
    private fun beginCallAudio(speaker: Boolean) {
        try {
            val am = audioManager()
            if (previousAudioMode == null) previousAudioMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            Log.i(CALL_LOG_TAG, "audio: mode set MODE_IN_COMMUNICATION (was ${previousAudioMode}), now mode=${am.mode}")
            requestAudioFocus(am)
            val route = lobbyAudioRoute
            if (route != null) routeLobbyAudio(am, route) else routeSpeaker(am, speaker)
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: could not set up in-call audio mode/speaker: ${e.message}", e)
        }
    }

    /** Route lobby audio to the chosen device; the lobby defaults to the speaker. */
    private fun routeLobbyAudio(am: AudioManager, route: CallAudioPolicy.LobbyAudioRoute) {
        speakerOn = CallAudioPolicy.lobbyRouteUsesSpeakerphone(route)
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val type = CallAudioPolicy.lobbyCommunicationDeviceType(route)
                val device = am.availableCommunicationDevices.firstOrNull { it.type == type }
                if (device == null) {
                    if (route == CallAudioPolicy.LobbyAudioRoute.SPEAKER) {
                        @Suppress("DEPRECATION") am.isSpeakerphoneOn = true
                    } else {
                        am.clearCommunicationDevice()
                    }
                    Log.w(CALL_LOG_TAG, "audio: lobby route $route has no matching communication device; used fallback")
                } else {
                    val ok = am.setCommunicationDevice(device)
                    Log.i(CALL_LOG_TAG, "audio: lobby route $route setCommunicationDevice type=${device.type} ok=$ok")
                }
            } else {
                @Suppress("DEPRECATION") am.isSpeakerphoneOn = speakerOn
                @Suppress("DEPRECATION") Log.i(CALL_LOG_TAG, "audio: lobby route $route via legacy flag isSpeakerphoneOn=${am.isSpeakerphoneOn}")
            }
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: routing lobby audio $route failed: ${e.message}", e)
        }
    }

    /** Change the lobby audio route while in the lobby; 1:1 calls do not use this. */
    fun setLobbyAudioRoute(route: CallAudioPolicy.LobbyAudioRoute) {
        lobbyAudioRoute = route
        try {
            val am = audioManager()
            if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            routeLobbyAudio(am, route)
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: setting lobby route $route failed: ${e.message}", e)
        }
    }

    private fun requestAudioFocus(am: AudioManager) {
        if (audioFocusHeld && audioFocusRequest != null) {
            Log.i(CALL_LOG_TAG, "audio: focus already held direction=${directionLabel()}, keeping existing request")
            return
        }
        try {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    Log.i(CALL_LOG_TAG, "audio: focus change=$change")
                }
                .build()
            audioFocusRequest = request
            val result = am.requestAudioFocus(request)
            audioFocusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            Log.i(CALL_LOG_TAG, "audio: focus requested result=$result granted=$audioFocusHeld")
            if (!audioFocusHeld) Log.w(CALL_LOG_TAG, "audio: audio focus was NOT granted; call audio may be ducked or silent")
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: requesting audio focus failed: ${e.message}", e)
        }
    }

    /** Route call audio to the speaker or the earpiece for [speaker]. */
    private fun routeSpeaker(am: AudioManager, speaker: Boolean) {
        speakerOn = speaker
        try {
            when (CallAudioPolicy.route(Build.VERSION.SDK_INT, speaker)) {
                CallAudioPolicy.Route.COMMUNICATION_SPEAKER -> {
                    val device = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (device == null) {
                        Log.w(CALL_LOG_TAG, "audio: no built-in speaker communication device listed; falling back to speakerphone flag")
                        @Suppress("DEPRECATION") am.isSpeakerphoneOn = true
                    } else {
                        val ok = am.setCommunicationDevice(device)
                        Log.i(CALL_LOG_TAG, "audio: speaker route setCommunicationDevice(speaker) ok=$ok device=${device.type}")
                        if (!ok) Log.w(CALL_LOG_TAG, "audio: setCommunicationDevice(speaker) returned false; audio may stay on the earpiece")
                    }
                }
                CallAudioPolicy.Route.COMMUNICATION_EARPIECE -> {
                    val device = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    if (device == null) {
                        am.clearCommunicationDevice()
                        Log.i(CALL_LOG_TAG, "audio: earpiece route via clearCommunicationDevice() (no earpiece device listed)")
                    } else {
                        val ok = am.setCommunicationDevice(device)
                        Log.i(CALL_LOG_TAG, "audio: earpiece route setCommunicationDevice(earpiece) ok=$ok device=${device.type}")
                        if (!ok) Log.w(CALL_LOG_TAG, "audio: setCommunicationDevice(earpiece) returned false")
                    }
                }
                CallAudioPolicy.Route.LEGACY_SPEAKERPHONE_FLAG -> {
                    @Suppress("DEPRECATION") am.isSpeakerphoneOn = speaker
                    @Suppress("DEPRECATION") Log.i(CALL_LOG_TAG, "audio: speaker route via legacy flag isSpeakerphoneOn=${am.isSpeakerphoneOn}")
                }
            }
            val current = if (Build.VERSION.SDK_INT >= 31) am.communicationDevice?.type else null
            Log.i(CALL_LOG_TAG, "audio: speakerOn=$speakerOn mode=${am.mode} communicationDeviceType=$current")
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: routing speaker=$speaker failed: ${e.message}", e)
        }
    }

    private fun audioManager(): AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun startVideoCapture(f: PeerConnectionFactory) {
        val enumerator = Camera2Enumerator(context)
        val device = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull() ?: return
        val cap = enumerator.createCapturer(device, null) ?: return
        capturer = cap
        val helper = SurfaceTextureHelper.create("TinyWebCapture", eglContext)
        surfaceHelper = helper
        val source = f.createVideoSource(cap.isScreencast)
        videoSource = source
        cap.initialize(helper, context, source.capturerObserver)
        cap.startCapture(1280, 720, 30)
        val track = f.createVideoTrack("tinyweb-video", source)
        track.setEnabled(true)
        videoTrack = track
        localRenderer?.let { track.addSink(it) }
    }

    private fun protected(desc: SessionDescription): SessionDescription =
        SessionDescription(desc.type, SdpAudioProtection.apply(desc.description))

    fun createOffer() = createOffer(iceRestart = false)

    fun createRestartOffer() = createOffer(iceRestart = true)

    fun createOffer(iceRestart: Boolean) {
        val pc = peer ?: return
        val constraints = MediaConstraints()
        if (iceRestart) constraints.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                val local = protected(desc)
                Log.i(CALL_LOG_TAG, "audio: local offer created direction=${directionLabel()} iceRestart=$iceRestart hasAudio=${CallFingerprint.sdpHasAudio(local.description)} audioDirection=${CallFingerprint.sdpAudioDirection(local.description).ifEmpty { "unspecified" }} hasVideo=${CallFingerprint.sdpHasVideo(local.description)} opusFecDtx=${local.description.contains("useinbandfec=1") && local.description.contains("usedtx=1")}")
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() { if (!closed) listener.onLocalDescription(local.description, true) }
                    override fun onSetFailure(error: String?) { if (!closed) Log.e(CALL_LOG_TAG, "call setup failed: $error"); listener.onMediaFailure("Could not set up the call. Try again.") }
                }, local)
            }
            override fun onCreateFailure(error: String?) { if (!closed) Log.e(CALL_LOG_TAG, "call start failed: $error"); listener.onMediaFailure("Could not start the call. Try again.") }
        }, constraints)
    }

    /** Sample PeerConnection.getStats once and deliver a pure quality sample. */
    fun requestStats(onSample: (CallQualitySample) -> Unit) {
        val pc = peer ?: return
        try {
            pc.getStats { report ->
                if (closed) return@getStats
                try {
                    val sample = parseStats(report)
                    if (sample != null) onSample(sample)
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "stats: parsing getStats report failed: ${e.message}", e)
                }
            }
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "stats: getStats failed: ${e.message}", e)
        }
    }

    private fun parseStats(report: org.webrtc.RTCStatsReport): CallQualitySample? {
        val byId = report.statsMap
        var jitterMs: Double? = null
        var lossPct: Double? = null
        var rttMs: Double? = null
        var candidateType: String? = null
        var winningLocalId: String? = null
        var winningRemoteId: String? = null
        for (stats in byId.values) {
            val m = stats.members
            fun num(key: String): Double? = (m[key] as? Number)?.toDouble()
            fun str(key: String): String? = m[key]?.toString()
            fun bool(key: String): Boolean? = m[key] as? Boolean
            when (stats.type) {
                "candidate-pair" -> {
                    val state = str("state")
                    if (state == "succeeded" && (bool("nominated") == true || bool("selected") == true || bool("nominated") != false)) {
                        winningLocalId = str("localCandidateId") ?: winningLocalId
                        winningRemoteId = str("remoteCandidateId") ?: winningRemoteId
                        num("currentRoundTripTime")?.let { rttMs = it * 1000.0 }
                    }
                }
                "inbound-rtp" -> {
                    val kind = str("kind") ?: str("mediaType")
                    if (kind == null || kind == "audio") {
                        num("jitter")?.let { jitterMs = it * 1000.0 }
                        val lost = num("packetsLost")
                        val received = num("packetsReceived")
                        if (lost != null && received != null && lost + received > 0) {
                            lossPct = lost / (lost + received) * 100.0
                        }
                    }
                }
                "remote-inbound-rtp" -> {
                    num("roundTripTime")?.let { rttMs = it * 1000.0 }
                    num("fractionLost")?.let { if (lossPct == null) lossPct = it * 100.0 }
                }
            }
        }
        for (id in listOfNotNull(winningLocalId, winningRemoteId)) {
            val cand = byId[id] ?: continue
            val type = cand.members["candidateType"]?.toString()
            if (!type.isNullOrEmpty()) { candidateType = type; break }
        }
        if (jitterMs == null && lossPct == null && rttMs == null && candidateType == null) return null
        return CallQualitySample(jitterMs, lossPct, rttMs, candidateType)
    }

    /** Set the remote offer, then produce an answer through [Listener.onLocalDescription]. */
    fun setRemoteOfferAndAnswer(remoteSdp: String) {
        val pc = peer ?: return
        Log.i(CALL_LOG_TAG, "audio: answering direction=${directionLabel()} remote offer hasAudio=${CallFingerprint.sdpHasAudio(remoteSdp)} audioDirection=${CallFingerprint.sdpAudioDirection(remoteSdp).ifEmpty { "unspecified" }} hasVideo=${CallFingerprint.sdpHasVideo(remoteSdp)} localAudioEnabled=${audioTrack?.enabled()}")
        val offer = SessionDescription(SessionDescription.Type.OFFER, remoteSdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                // Answer path (K27): the in-call audio session was set up
                // in start() BEFORE this offer was applied; re-assert it
                // now (mode, focus, speaker for a video call) and force
                // every transceiver to send+receive, so an answered call
                // can never negotiate a recv-only/silent audio section
                // while the offering side (which creates its own offer
                // from these transceivers) rings through with sound.
                beginCallAudio(speaker = CallAudioPolicy.speakerOnByDefault(isVideo))
                try {
                    pc.transceivers.forEach { transceiver ->
                        try {
                            transceiver.direction = org.webrtc.RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                            Log.i(CALL_LOG_TAG, "audio: answer transceiver media=${transceiver.mediaType} direction set SEND_RECV (now ${transceiver.direction}) senderTrack=${transceiver.sender.track()?.id()} senderTrackEnabled=${transceiver.sender.track()?.enabled()}")
                        } catch (e: Exception) {
                            Log.e(CALL_LOG_TAG, "audio: answer setting transceiver direction SEND_RECV failed: ${e.message}", e)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "audio: answer listing transceivers failed: ${e.message}", e)
                }
                Log.i(CALL_LOG_TAG, "audio: answer local audio track enabled=${audioTrack?.enabled()} mode/focus/speaker re-asserted speakerOn=$speakerOn focusHeld=$audioFocusHeld")
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        val local = protected(desc)
                        Log.i(CALL_LOG_TAG, "audio: local answer created direction=${directionLabel()} hasAudio=${CallFingerprint.sdpHasAudio(local.description)} audioDirection=${CallFingerprint.sdpAudioDirection(local.description).ifEmpty { "unspecified" }} hasVideo=${CallFingerprint.sdpHasVideo(local.description)} opusFecDtx=${local.description.contains("useinbandfec=1") && local.description.contains("usedtx=1")}")
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() { if (!closed) listener.onLocalDescription(local.description, false) }
                            override fun onSetFailure(error: String?) { if (!closed) Log.e(CALL_LOG_TAG, "answer setup failed: $error"); listener.onMediaFailure("Could not set up the answer. Try again.") }
                        }, local)
                    }
                    override fun onCreateFailure(error: String?) { if (!closed) Log.e(CALL_LOG_TAG, "call answer failed: $error"); listener.onMediaFailure("Could not answer the call. Try again.") }
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String?) { if (!closed) Log.e(CALL_LOG_TAG, "remote setup failed: $error"); listener.onMediaFailure("Could not accept the other phone's call setup. Try again.") }
        }, offer)
    }

    fun setRemoteAnswer(remoteSdp: String) {
        val pc = peer ?: return
        Log.i(CALL_LOG_TAG, "audio: remote answer received direction=${directionLabel()} hasAudio=${CallFingerprint.sdpHasAudio(remoteSdp)} audioDirection=${CallFingerprint.sdpAudioDirection(remoteSdp).ifEmpty { "unspecified" }} hasVideo=${CallFingerprint.sdpHasVideo(remoteSdp)}")
        // Terminal SDP failure: owned here once, surfaced through the same
        // Listener.onMediaFailure channel as every other SDP operation in
        // this engine. The session owner ends the call and shows the error;
        // swallowing onSetFailure would spin forever (CONNECTING has no
        // timeout in CallStateMachine.tick).
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetFailure(error: String?) {
                if (!closed) {
                    Log.e(CALL_LOG_TAG, "remote answer setup failed: $error")
                    listener.onMediaFailure("Could not apply the other phone's call setup. Try again.")
                }
            }
        }, SessionDescription(SessionDescription.Type.ANSWER, remoteSdp))
    }

    fun addRemoteCandidate(payloadJson: String) {
        // Non-terminal by design: one malformed, stale, or rejected ICE
        // candidate never ends the call (other candidates may still
        // connect). Terminal ICE failure arrives separately as
        // PeerConnectionState.FAILED -> Listener.onMediaFailed. Both
        // failure shapes are logged here, at the owner of the peer
        // connection; callers must not invent a second failure surface
        // for a single candidate.
        val parsed = CallIce.parse(payloadJson) ?: run {
            Log.w(CALL_LOG_TAG, "audio/video: ignoring malformed remote ICE candidate payload (length=${payloadJson.length})")
            return
        }
        try { peer?.addIceCandidate(IceCandidate(parsed.sdpMid, parsed.sdpMLineIndex, parsed.candidate)) } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: adding remote ICE candidate failed: ${e.message}", e) }
    }

    /** Mute flips the local track only; the remote track keeps playing. */
    fun setMuted(muted: Boolean) {
        try {
            val track = audioTrack
            if (track == null) { Log.w(CALL_LOG_TAG, "audio: mute=$muted ignored, no local audio track yet"); return }
            track.setEnabled(CallAudioPolicy.localAudioEnabled(muted))
            Log.i(CALL_LOG_TAG, "audio: local audio track enabled=${track.enabled()} after mute=$muted (remote track untouched, enabled=${remoteAudioTrack?.enabled()})")
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: setting mute=$muted failed: ${e.message}", e)
        }
    }

    fun setCameraOn(on: Boolean) {
        try {
            videoTrack?.setEnabled(on)
            val cap = capturer ?: return
            if (on) cap.startCapture(1280, 720, 30) else cap.stopCapture()
        } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: setting camera on=$on failed: ${e.message}", e) }
    }

    fun setSpeakerOn(on: Boolean) {
        try {
            val am = audioManager()
            if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                Log.i(CALL_LOG_TAG, "audio: mode re-set MODE_IN_COMMUNICATION for speaker change, now mode=${am.mode}")
            }
            routeSpeaker(am, on)
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: setting speaker on=$on failed: ${e.message}", e)
        }
    }

    /** Attach a remote track: audio is enabled at full volume, video goes to its renderer. */
    private fun onRemoteTrack(track: org.webrtc.MediaStreamTrack?) {
        when (track) {
            is AudioTrack -> {
                if (remoteAudioTrack === track) return
                remoteAudioTrack = track
                try {
                    track.setEnabled(CallAudioPolicy.REMOTE_AUDIO_ENABLED)
                    track.setVolume(CallAudioPolicy.REMOTE_AUDIO_VOLUME)
                    Log.i(CALL_LOG_TAG, "audio: remote audio track attached direction=${directionLabel()} id=${track.id()} kind=${track.kind()} enabled=${track.enabled()} state=${track.state()} volume=${CallAudioPolicy.REMOTE_AUDIO_VOLUME} speakerOn=$speakerOn modeFocusHeld=$audioFocusHeld")
                } catch (e: Exception) {
                    Log.e(CALL_LOG_TAG, "audio: enabling remote audio track failed: ${e.message}", e)
                }
            }
            is VideoTrack -> {
                remoteVideoTrack = track
                remoteRenderer?.let { track.addSink(it) }
                Log.i(CALL_LOG_TAG, "audio/video: remote video track attached id=${track.id()} enabled=${track.enabled()}")
            }
            null -> Log.w(CALL_LOG_TAG, "audio/video: remote track callback with no track")
            else -> Log.i(CALL_LOG_TAG, "audio/video: remote track attached kind=${track.kind()} id=${track.id()}")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try { localRenderer?.let { videoTrack?.removeSink(it) } } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: removing local renderer on close failed: ${e.message}", e) }
        try { remoteRenderer?.let { remoteVideoTrack?.removeSink(it) } } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: removing remote renderer on close failed: ${e.message}", e) }
        localRenderer = null; remoteRenderer = null
        try { capturer?.stopCapture() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: stopping capture on close failed: ${e.message}", e) }
        try { capturer?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing capturer on close failed: ${e.message}", e) }
        try { surfaceHelper?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing surface helper on close failed: ${e.message}", e) }
        try { peer?.close() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: closing peer on close failed: ${e.message}", e) }
        try { peer?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing peer on close failed: ${e.message}", e) }
        try { videoTrack?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing video track on close failed: ${e.message}", e) }
        try { audioTrack?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio: disposing local audio track on close failed: ${e.message}", e) }
        try { videoSource?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing video source on close failed: ${e.message}", e) }
        try { audioSource?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio: disposing audio source on close failed: ${e.message}", e) }
        // Remote tracks are owned by the peer connection; do not dispose them.
        remoteAudioTrack = null; remoteVideoTrack = null
        try { factory?.dispose() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: disposing factory on close failed: ${e.message}", e) }
        try { audioDeviceModule?.release() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio: releasing audio device module on close failed: ${e.message}", e) }
        endCallAudio()
        try { eglBase.release() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio/video: releasing EGL on close failed: ${e.message}", e) }
    }

    /** Undo [beginCallAudio]: drop the speaker route, abandon focus, restore the previous mode. */
    private fun endCallAudio() {
        try {
            val am = audioManager()
            if (Build.VERSION.SDK_INT >= 31) {
                try { am.clearCommunicationDevice() } catch (e: Exception) { Log.e(CALL_LOG_TAG, "audio: clearing communication device on close failed: ${e.message}", e) }
            }
            @Suppress("DEPRECATION") am.isSpeakerphoneOn = false
            val request = audioFocusRequest
            if (request != null) {
                val result = am.abandonAudioFocusRequest(request)
                Log.i(CALL_LOG_TAG, "audio: focus abandoned result=$result held=$audioFocusHeld")
            }
            audioFocusRequest = null; audioFocusHeld = false
            val restored = CallAudioPolicy.modeAfterCallEnds(previousAudioMode ?: AudioManager.MODE_NORMAL)
            am.mode = restored
            Log.i(CALL_LOG_TAG, "audio: mode restored to $restored (previousAudioMode=$previousAudioMode), now mode=${am.mode}, speakerOn=$speakerOn")
            previousAudioMode = null; speakerOn = false
        } catch (e: Exception) {
            Log.e(CALL_LOG_TAG, "audio: restoring audio mode/focus on close failed: ${e.message}", e)
        }
    }

    private fun peerObserver() = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            if (closed) return
            listener.onLocalCandidate(CallIce.toJson(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp))
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            if (closed) return
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> listener.onMediaConnected()
                PeerConnection.PeerConnectionState.DISCONNECTED -> listener.onMediaDisconnected()
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> listener.onMediaFailed()
                else -> {}
            }
        }
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
        override fun onStandardizedIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}
        override fun onAddStream(stream: MediaStream?) {
            // Plan-B style delivery; Unified Plan normally uses onAddTrack/onTrack.
            stream?.audioTracks?.forEach { onRemoteTrack(it) }
            stream?.videoTracks?.forEach { onRemoteTrack(it) }
        }
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            onRemoteTrack(receiver?.track())
        }
        override fun onTrack(transceiver: org.webrtc.RtpTransceiver?) {
            onRemoteTrack(transceiver?.receiver?.track())
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

}
