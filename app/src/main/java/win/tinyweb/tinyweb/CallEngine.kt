package win.tinyweb.tinyweb

import android.content.Context
import android.media.AudioManager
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
import win.tinyweb.wire.CallIce

/**
 * WebRTC media for one call, on Stream's Android WebRTC (the
 * maintained org.webrtc fork; see app/build.gradle.kts). Media is
 * direct phone-to-phone over DTLS-SRTP; this class never talks to
 * the family box — SDP/ICE leave and arrive through the signed
 * signaling in the view model. A public STUN server is listed only
 * so the two phones can find a path to each other across home
 * routers; it carries no media and no family data. There is no
 * TURN relay and nothing is recorded.
 *
 * Not proven on this dev host (no phones/GPU audio path): the
 * ICE/DTLS handshake, audio/video rendering and speaker routing
 * need two physical phones.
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
        fun onMediaFailure(message: String)
    }

    private val eglBase: EglBase = EglBase.create()
    val eglContext: EglBase.Context get() = eglBase.eglBaseContext

    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: VideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var closed = false

    var isVideo: Boolean = false
        private set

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
        localRenderer?.let { try { videoTrack?.removeSink(it) } catch (e: Exception) { } }
        localRenderer = local
        local?.let { r -> videoTrack?.addSink(r) }
    }

    fun setRemoteRenderer(remote: SurfaceViewRenderer?) {
        remoteRenderer?.let { try { remoteVideoTrack?.removeSink(it) } catch (e: Exception) { } }
        remoteRenderer = remote
        remote?.let { r -> remoteVideoTrack?.addSink(r) }
    }

    /** Open local media and the peer connection. Video capture only starts for a video call. */
    fun start(video: Boolean) {
        check(!closed) { "engine already closed" }
        isVideo = video
        ensureFactoryInitialized(context)
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
            .createPeerConnectionFactory()
        factory = f

        val audioSrc = f.createAudioSource(MediaConstraints())
        audioSource = audioSrc
        val aTrack = f.createAudioTrack("tinyweb-audio", audioSrc)
        aTrack.setEnabled(true)
        audioTrack = aTrack

        if (video) startVideoCapture(f)

        val config = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        ).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = f.createPeerConnection(config, peerObserver())
            ?: throw IllegalStateException("This phone could not start a call.")
        peer = pc
        pc.addTrack(aTrack, listOf(STREAM_ID))
        videoTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) }
        routeAudio(speaker = video)
    }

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

    fun createOffer() {
        val pc = peer ?: return
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() { if (!closed) listener.onLocalDescription(desc.description, true) }
                    override fun onSetFailure(error: String?) { if (!closed) listener.onMediaFailure("Could not set up the call: ${error ?: "unknown error"}") }
                }, desc)
            }
            override fun onCreateFailure(error: String?) { if (!closed) listener.onMediaFailure("Could not start the call: ${error ?: "unknown error"}") }
        }, MediaConstraints())
    }

    /** Set the remote offer, then produce an answer through [Listener.onLocalDescription]. */
    fun setRemoteOfferAndAnswer(remoteSdp: String) {
        val pc = peer ?: return
        val offer = SessionDescription(SessionDescription.Type.OFFER, remoteSdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() { if (!closed) listener.onLocalDescription(desc.description, false) }
                            override fun onSetFailure(error: String?) { if (!closed) listener.onMediaFailure("Could not set up the answer: ${error ?: "unknown error"}") }
                        }, desc)
                    }
                    override fun onCreateFailure(error: String?) { if (!closed) listener.onMediaFailure("Could not answer the call: ${error ?: "unknown error"}") }
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String?) { if (!closed) listener.onMediaFailure("Could not accept the other phone's call setup: ${error ?: "unknown error"}") }
        }, offer)
    }

    fun setRemoteAnswer(remoteSdp: String) {
        val pc = peer ?: return
        pc.setRemoteDescription(SimpleSdpObserver(), SessionDescription(SessionDescription.Type.ANSWER, remoteSdp))
    }

    fun addRemoteCandidate(payloadJson: String) {
        val parsed = CallIce.parse(payloadJson) ?: return
        try { peer?.addIceCandidate(IceCandidate(parsed.sdpMid, parsed.sdpMLineIndex, parsed.candidate)) } catch (e: Exception) { }
    }

    fun setMuted(muted: Boolean) { try { audioTrack?.setEnabled(!muted) } catch (e: Exception) { } }

    fun setCameraOn(on: Boolean) {
        try {
            videoTrack?.setEnabled(on)
            val cap = capturer ?: return
            if (on) cap.startCapture(1280, 720, 30) else cap.stopCapture()
        } catch (e: Exception) { }
    }

    fun setSpeakerOn(on: Boolean) = routeAudio(on)

    private fun routeAudio(speaker: Boolean) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION")
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker
        } catch (e: Exception) { }
    }

    fun close() {
        if (closed) return
        closed = true
        try { localRenderer?.let { videoTrack?.removeSink(it) } } catch (e: Exception) { }
        try { remoteRenderer?.let { remoteVideoTrack?.removeSink(it) } } catch (e: Exception) { }
        localRenderer = null; remoteRenderer = null
        try { capturer?.stopCapture() } catch (e: Exception) { }
        try { capturer?.dispose() } catch (e: Exception) { }
        try { surfaceHelper?.dispose() } catch (e: Exception) { }
        try { peer?.close() } catch (e: Exception) { }
        try { peer?.dispose() } catch (e: Exception) { }
        try { videoTrack?.dispose() } catch (e: Exception) { }
        try { audioTrack?.dispose() } catch (e: Exception) { }
        try { videoSource?.dispose() } catch (e: Exception) { }
        try { audioSource?.dispose() } catch (e: Exception) { }
        try { factory?.dispose() } catch (e: Exception) { }
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION") am.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION") am.isSpeakerphoneOn = false
        } catch (e: Exception) { }
        try { eglBase.release() } catch (e: Exception) { }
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
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> listener.onMediaDisconnected()
                else -> {}
            }
        }
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
        override fun onStandardizedIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            val track = receiver?.track() as? VideoTrack ?: return
            remoteVideoTrack = track
            remoteRenderer?.let { track.addSink(it) }
        }
        override fun onTrack(transceiver: org.webrtc.RtpTransceiver?) {}
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

}
