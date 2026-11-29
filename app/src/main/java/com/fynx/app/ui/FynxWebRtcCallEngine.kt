package com.fynx.app.ui

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

class FynxWebRtcCallEngine(
    context: Context,
    private var iceServers: List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer()
    ),
    private val callbacks: CallCallbacks = CallCallbacks(),
    private val injectedFactory: PeerConnectionFactory? = null
) : FynxCallMediaEngine {
    data class CallCallbacks(
        val onOffer: (String) -> Unit = {},
        val onAnswer: (String) -> Unit = {},
        val onIceCandidate: (IceCandidate) -> Unit = {},
        val onLocalVideoTrack: (VideoTrack) -> Unit = {},
        val onRemoteAudioTrack: (AudioTrack) -> Unit = {},
        val onRemoteVideoTrack: (VideoTrack?) -> Unit = {},
        val onConnectionState: (PeerConnection.IceConnectionState) -> Unit = {},
        val onError: (String) -> Unit = {}
    )
    private val appContext = context.applicationContext
    private val audioRouter = FynxCallAudioRouter(appContext)
    private val recoveryScope = CoroutineScope(Dispatchers.Main.immediate)
    private var recoveryJob: Job? = null
    private var iceRestartInFlight = false
    private var iceRecoveryAttempts = 0
    private val ownsFactory = injectedFactory == null
    private val factory: PeerConnectionFactory = injectedFactory ?: run {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        )
        PeerConnectionFactory.builder().createPeerConnectionFactory()
    }
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var eglBase: org.webrtc.EglBase? = null
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false
    private var iceRestartPending = false
    override fun connect(session: FynxCallSession) {
        disconnect(); remoteDescriptionSet = false; pendingRemoteCandidates.clear(); iceRestartInFlight = false; iceRestartPending = false; iceRecoveryAttempts = 0; audioRouter.start(session.type == FynxCallType.VIDEO)
        peerConnection = factory.createPeerConnection(PeerConnection.RTCConfiguration(iceServers), object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                callbacks.onConnectionState(state)
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
                        iceRestartInFlight = false
                        iceRecoveryAttempts = 0
                        recoveryJob?.cancel()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED, PeerConnection.IceConnectionState.FAILED -> scheduleIceRecovery()
                    else -> Unit
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {
                if (!receiving && peerConnection?.iceConnectionState() == PeerConnection.IceConnectionState.DISCONNECTED) scheduleIceRecovery()
            }
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidate(candidate: IceCandidate) { callbacks.onIceCandidate(candidate) }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) { stream.audioTracks.firstOrNull()?.let(callbacks.onRemoteAudioTrack); stream.videoTracks.firstOrNull()?.let(callbacks.onRemoteVideoTrack) }
            override fun onRemoveStream(stream: MediaStream) { if (stream.videoTracks.isNotEmpty()) callbacks.onRemoteVideoTrack(null) }
            override fun onDataChannel(channel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: org.webrtc.RtpReceiver, mediaStreams: Array<out MediaStream>) {
                dispatchRemoteTrack(receiver.track())
            }
            // Modern Unified Plan WebRTC delivers remote tracks through onTrack.
            // Keep onAddTrack as a compatibility path for legacy Plan B callbacks.
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
                dispatchRemoteTrack(transceiver.receiver.track())
            }
        })
        if (peerConnection == null) {
            callbacks.onError("Could not establish the call connection. Please try again.")
            disconnect()
            return
        }
        createLocalAudio()
        if (audioTrack == null) {
            callbacks.onError("Could not initialize call audio. Check microphone permission and try again.")
            disconnect()
            return
        }
        if (session.type == FynxCallType.VIDEO) createLocalVideo()
    }
    private fun scheduleIceRecovery() {
        if (iceRestartInFlight || recoveryJob?.isActive == true || iceRecoveryAttempts >= 3) return
        recoveryJob = recoveryScope.launch {
            delay(if (iceRecoveryAttempts == 0) 1500L else 5000L)
            val pc = peerConnection ?: return@launch
            if (pc.iceConnectionState() == PeerConnection.IceConnectionState.CONNECTED || pc.iceConnectionState() == PeerConnection.IceConnectionState.COMPLETED) return@launch
            iceRecoveryAttempts += 1
            iceRestartInFlight = true
            createOfferInternal(pc, iceRestart = true)
            delay(8000L)
            if (peerConnection === pc && pc.iceConnectionState() != PeerConnection.IceConnectionState.CONNECTED && pc.iceConnectionState() != PeerConnection.IceConnectionState.COMPLETED) {
                iceRestartInFlight = false
                // Clear the current job before scheduling the next attempt. Otherwise
                // the active-job guard rejects the retry from this coroutine.
                recoveryJob = null
                scheduleIceRecovery()
            } else if (recoveryJob?.isActive == true) {
                recoveryJob = null
            }
        }
    }
    /**
     * Apply backend-issued short-lived TURN servers to this call. The designated
     * offer owner triggers the ICE restart; the other side only updates its ICE config.
     */
    fun updateIceServers(servers: List<PeerConnection.IceServer>, restartOfferOwner: Boolean) {
        if (servers.none { server -> server.urls.any { it.startsWith("turn:", true) || it.startsWith("turns:", true) } }) {
            callbacks.onError("The call relay configuration did not contain a TURN server.")
            return
        }
        iceServers = servers.toList()
        val pc = peerConnection ?: return
        if (!pc.setConfiguration(PeerConnection.RTCConfiguration(iceServers))) {
            callbacks.onError("The relay configuration could not be applied to this call.")
            return
        }
        // Before the first remote description, new ICE servers will be used
        // by the initial offer/answer; an ICE-restart offer is only needed on refresh.
        if (restartOfferOwner && remoteDescriptionSet) {
            iceRestartPending = true
            restartWithUpdatedIceIfReady()
        }
    }

    private fun restartWithUpdatedIceIfReady() {
        val pc = peerConnection ?: return
        if (!iceRestartPending || !remoteDescriptionSet || iceRestartInFlight) return
        if (pc.signalingState() != PeerConnection.SignalingState.STABLE) return
        iceRestartPending = false
        iceRestartInFlight = true
        createOfferInternal(pc, iceRestart = true)
    }

    fun createOffer() { val pc = peerConnection ?: return callbacks.onError("call media is not connected"); createOfferInternal(pc, iceRestart = false) }
    private fun createOfferInternal(pc: PeerConnection, iceRestart: Boolean) {
        val constraints = if (iceRestart) MediaConstraints().apply { mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true")) } else MediaConstraints()
        pc.createOffer(object : SdpObserverAdapter() { override fun onCreateSuccess(description: SessionDescription) { pc.setLocalDescription(object : SdpObserverAdapter() { override fun onSetSuccess() { callbacks.onOffer(description.description) }; override fun onSetFailure(error: String) { iceRestartInFlight = false; callbacks.onError(error) } }, description) }; override fun onCreateFailure(error: String) { iceRestartInFlight = false; callbacks.onError(error) } }, constraints)
    }
    fun acceptOfferAndCreateAnswer(sdp: String) { val pc = peerConnection ?: return callbacks.onError("call media is not connected"); pc.setRemoteDescription(object : SdpObserverAdapter() { override fun onSetSuccess() { remoteDescriptionSet = true; iceRestartInFlight = false; flushRemoteCandidates(pc); pc.createAnswer(object : SdpObserverAdapter() { override fun onCreateSuccess(description: SessionDescription) { pc.setLocalDescription(object : SdpObserverAdapter() { override fun onSetSuccess() { callbacks.onAnswer(description.description); restartWithUpdatedIceIfReady() }; override fun onSetFailure(error: String) { callbacks.onError(error) } }, description) }; override fun onCreateFailure(error: String) { callbacks.onError(error) } }, MediaConstraints()) }; override fun onSetFailure(error: String) { callbacks.onError(error) } }, SessionDescription(SessionDescription.Type.OFFER, sdp)) }
    fun applyAnswer(sdp: String) { val pc = peerConnection ?: return callbacks.onError("call media is not connected"); pc.setRemoteDescription(object : SdpObserverAdapter() { override fun onSetSuccess() { remoteDescriptionSet = true; iceRestartInFlight = false; flushRemoteCandidates(pc); restartWithUpdatedIceIfReady() }; override fun onSetFailure(error: String) { callbacks.onError(error) } }, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
    fun addRemoteIceCandidate(candidate: IceCandidate) { val pc = peerConnection ?: return callbacks.onError("call media is not connected"); if (!remoteDescriptionSet) { pendingRemoteCandidates += candidate; return }; if (!pc.addIceCandidate(candidate)) callbacks.onError("failed to add remote ICE candidate") }
    private fun flushRemoteCandidates(pc: PeerConnection) { val pending = pendingRemoteCandidates.toList(); pendingRemoteCandidates.clear(); pending.forEach { if (!pc.addIceCandidate(it)) callbacks.onError("failed to add remote ICE candidate") } }
    private fun dispatchRemoteTrack(track: org.webrtc.MediaStreamTrack?) {
        when (track) {
            is AudioTrack -> callbacks.onRemoteAudioTrack(track)
            is VideoTrack -> callbacks.onRemoteVideoTrack(track)
        }
    }

    private fun createLocalAudio() {
        try {
            audioSource = factory.createAudioSource(MediaConstraints())
            audioTrack = factory.createAudioTrack("fynx-audio", audioSource)
            val track = audioTrack
            val pc = peerConnection
            if (track == null || pc == null || pc.addTrack(track) == null) {
                audioTrack?.dispose()
                audioTrack = null
                callbacks.onError("Could not attach call audio.")
                return
            }
            track.setEnabled(true)
        } catch (error: Exception) {
            runCatching { audioTrack?.dispose() }
            audioTrack = null
            runCatching { audioSource?.dispose() }
            audioSource = null
            callbacks.onError(
                "Could not initialize call audio: " +
                    (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
            )
        }
    }
    private fun createLocalVideo() {
        try {
            val enumerator = Camera2Enumerator(appContext)
            val deviceName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull()
            if (deviceName == null) {
                callbacks.onError("No camera is available. Check your camera or continue with voice if available.")
                return
            }

            cameraCapturer = enumerator.createCapturer(deviceName, FynxCallCameraEvents(callbacks.onError))
            if (cameraCapturer == null) {
                callbacks.onError("Could not open the selected camera. Check camera permission and try again.")
                return
            }

            eglBase = org.webrtc.EglBase.create()
            surfaceTextureHelper = SurfaceTextureHelper.create("FYNX-Camera", eglBase!!.eglBaseContext)
            videoSource = factory.createVideoSource(false)
            cameraCapturer?.initialize(surfaceTextureHelper, appContext, videoSource?.capturerObserver)
            cameraCapturer?.startCapture(1280, 720, 30)

            videoTrack = factory.createVideoTrack("fynx-video", videoSource)
            val track = videoTrack
            val pc = peerConnection
            if (track == null || pc == null || pc.addTrack(track) == null) {
                callbacks.onError("Could not attach camera video to this call. You can continue with voice if available.")
                releaseLocalVideoResources()
                return
            }
            track.setEnabled(true)
            callbacks.onLocalVideoTrack(track)
        } catch (error: Exception) {
            releaseLocalVideoResources()
            callbacks.onError(
                "Could not start camera video: " +
                    (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
            )
        }
    }

    private fun releaseLocalVideoResources() {
        runCatching { videoTrack?.setEnabled(false) }
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        cameraCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { eglBase?.release() }
        eglBase = null
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
    }
    internal fun sfuPeerConnectionFactory(): PeerConnectionFactory = factory
    internal fun sfuLocalAudioTrack(): AudioTrack? = audioTrack
    internal fun sfuLocalVideoTrack(): VideoTrack? = videoTrack

    override fun setMicrophoneEnabled(enabled: Boolean) { audioTrack?.setEnabled(enabled) }
    override fun setCameraEnabled(enabled: Boolean) { videoTrack?.setEnabled(enabled) }
    override fun switchCamera() { cameraCapturer?.switchCamera(null) }
    override fun setSpeakerEnabled(enabled: Boolean) { audioRouter.setSpeakerEnabled(enabled) }
    override fun disconnect() {
        recoveryJob?.cancel()
        recoveryJob = null
        iceRestartInFlight = false
        iceRecoveryAttempts = 0
        releaseLocalVideoResources()
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        pendingRemoteCandidates.clear()
        remoteDescriptionSet = false
        iceRestartPending = false
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { audioRouter.stop() }
        // The SFU transport is disconnected by the owner before this engine.
        // Release only factories created here; injected factories belong to the caller.
        if (ownsFactory) runCatching { factory.dispose() }
    }
    private open class SdpObserverAdapter : SdpObserver { override fun onCreateSuccess(description: SessionDescription) = Unit; override fun onSetSuccess() = Unit; override fun onCreateFailure(error: String) = Unit; override fun onSetFailure(error: String) = Unit }
}
