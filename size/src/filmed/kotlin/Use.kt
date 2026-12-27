package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer

/** Films and sends that with the API of Google's library, and shows it */
suspend fun use(activity: Activity): String {
    val seen = MutableStateFlow("")
    PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(activity).createInitializationOptions())
    val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    val server = PeerConnection.IceServer.builder("stun:stun.example.com:3478").createIceServer()
    val peer = factory.createPeerConnection(PeerConnection.RTCConfiguration(listOf(server)), Observer())!!
    val cameras = Camera2Enumerator(activity)
    val capturer = cameras.createCapturer(cameras.deviceNames.first(), null)
    val source = factory.createVideoSource(false)
    capturer.initialize(SurfaceTextureHelper.create("camera", null), activity, source.capturerObserver)
    capturer.startCapture(1280, 720, 30)
    val track = factory.createVideoTrack("camera", source)
    val view = SurfaceViewRenderer(activity)
    view.init(null, null)
    track.addSink(view)
    track.addSink { seen.value = "${it.rotatedWidth}" }
    activity.setContentView(view)
    peer.addTrack(track)
    peer.createOffer(Descriptions(peer), MediaConstraints())
    return seen.first { it.isNotEmpty() }
}

/** Sets what's made on both sides, as if the other one had sent it back */
private class Descriptions(private val peer: PeerConnection) : SdpObserver {
    override fun onCreateSuccess(sdp: SessionDescription) {
        peer.setLocalDescription(this, sdp)
        peer.setRemoteDescription(this, sdp)
    }

    override fun onSetSuccess() = Unit

    override fun onCreateFailure(error: String) = Unit

    override fun onSetFailure(error: String) = Unit
}

/** Takes what a connection tells */
private class Observer : PeerConnection.Observer {
    override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

    override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) = Unit

    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

    override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

    override fun onIceCandidate(candidate: IceCandidate) = Unit

    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit

    override fun onDataChannel(dataChannel: DataChannel) = Unit

    override fun onRenegotiationNeeded() = Unit
}
