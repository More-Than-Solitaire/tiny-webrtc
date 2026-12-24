package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraFacing
import org.morethansolitaire.tinywebrtc.CameraState
import org.morethansolitaire.tinywebrtc.Media
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoTrack

/** Checks of the camera with [webRtc], in an app that may use it. All but [opensTheCamera] are only for devices whose camera is made up. */
class SendVideoTests(private val webRtc: TinyWebRtc) {
    /** Opens the camera and lets go of it at once, before there's anyone who could see it, and without showing it */
    @Throws(Exception::class)
    suspend fun opensTheCamera() {
        val peer = webRtc.connect(PeerConfig(video = Media.SEND_AND_RECEIVE))
        try {
            within("the offer") { peer.createOffer() }
            within("the camera") { peer.startCamera() }
            peer.stopCamera()
            within("the camera to stop") { peer.camera.first { it == CameraState.OFF } }
            check(peer.localVideo.value == null) { "The app can still show it" }
        } finally {
            peer.close()
        }
    }

    /** Sends the camera, stops and starts it again without a new offer, takes the other camera, and then sends both ways at once */
    @Throws(Exception::class)
    suspend fun sendsTheCamera() = filming { sender, viewer ->
        // it's there, as the other side can send at any time
        val video = within("the video") { viewer.remoteVideo.first { it != null }!! }
        check(video.size.value == null) { "There are pictures before the camera started" }
        within("the camera") { sender.startCamera(CameraConfig(width = 640, height = 480)) }
        check(sender.camera.value == CameraState.ON) { "It's ${sender.camera.value}" }
        within("the own video") { sender.localVideo.first { it != null }!! }.hasPictures()
        video.hasPictures()
        check(sender.send("hello") && viewer.nextText() == "hello") { "The channel doesn't work" }

        sender.stopCamera()
        within("the pictures to stop") { video.size.first { it == null } }
        check(sender.localVideo.value == null) { "The app can still show it" }
        within("the camera again") { sender.startCamera(CameraConfig(CameraFacing.BACK, 640, 480)) }
        video.hasPictures()

        within("the other side's camera") { viewer.startCamera(CameraConfig(width = 640, height = 480)) }
        within("its video") { sender.remoteVideo.first { it != null }!! }.hasPictures()
    }

    /** Has the app [leave] the screen while it sends its camera, and [comeBack] */
    @Throws(Exception::class)
    suspend fun pausesTheCamera(leave: suspend () -> Unit, comeBack: suspend () -> Unit) = filming { sender, viewer ->
        within("the camera") { sender.startCamera(CameraConfig(width = 640, height = 480)) }
        val video = within("the video") { viewer.remoteVideo.first { it != null }!! }
        video.hasPictures()
        leave()
        within("the pause") { sender.camera.first { it == CameraState.PAUSED } }
        within("the pictures to stop") { video.size.first { it == null } }
        comeBack()
        within("the camera to go on") { sender.camera.first { it == CameraState.ON } }
        video.hasPictures()
        check(sender.state.value == PeerConnectionState.OPEN) { "The connection is ${sender.state.value}" }
    }

    /** Returns once pictures come */
    private suspend fun VideoTrack.hasPictures() {
        within("pictures") { size.first { it != null } }
    }

    /** Runs [block] with two connected sides that can both send their camera, and closes both */
    private suspend fun filming(block: suspend (sender: PeerConnection, viewer: PeerConnection) -> Unit) {
        val config = PeerConfig(video = Media.SEND_AND_RECEIVE)
        val sender = webRtc.connect(config)
        val viewer = webRtc.connect(config)
        try {
            val answer = within("the answer") { viewer.acceptOffer(sender.createOffer()) }
            sender.acceptAnswer(answer)
            listOf(sender, viewer).forEach { side -> within("the connection") { side.state.first { it == PeerConnectionState.OPEN } } }
            block(sender, viewer)
        } finally {
            sender.close()
            viewer.close()
        }
    }
}
