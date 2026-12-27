package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraFacing
import org.morethansolitaire.tinywebrtc.CameraState
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoTrack
import kotlin.time.Duration.Companion.seconds

/** Checks of the camera with [webRtc], in an app that may use it. All but [opensTheCamera] and
 * [refusesACameraNobodyTakes] are only for devices whose camera is made up. */
class SendVideoTests(private val webRtc: TinyWebRtc) {
    /** Opens the camera and lets go of it at once, before there's anyone who could see it, and without showing it */
    @Throws(Exception::class)
    suspend fun opensTheCamera() {
        val peer = webRtc.connect(PeerConfig(video = VideoConfig(camera = true)))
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

    /** Is seen by a page that receives in another line than the one it sends its own pictures in, which come */
    @Throws(Exception::class)
    suspend fun isSeenInALineOfItsOwn(page: WebPage) {
        val peer = webRtc.connect(PeerConfig(video = VideoConfig(camera = true)))
        try {
            page.runSoon(TALKING_PAGE)
            page.runSoon("makeApart(picture()); ''")
            page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            within("the camera") { peer.startCamera(CameraConfig(width = 640, height = 480)) }
            page.gets("video")
            within("the page's video") { peer.remoteVideo.first { it != null }!! }.hasPictures()
            check(peer.camera.value == CameraState.ON) { "It's ${peer.camera.value}" }
        } finally {
            peer.close()
        }
    }

    /** Doesn't even open the camera for another side that takes no video, and goes on with the channel */
    @Throws(Exception::class)
    suspend fun refusesACameraNobodyTakes() = filming(null) { sender, viewer ->
        val refusal = runCatching { within("the refusal") { sender.startCamera() } }.exceptionOrNull()
        check(refusal is PeerConnectionException && "takes no video" in refusal.message.orEmpty()) { "It ended with $refusal" }
        check(sender.camera.value == CameraState.OFF && sender.localVideo.value == null) { "The camera is ${sender.camera.value}" }
        check(sender.send("hello") && viewer.nextText() == "hello") { "The channel doesn't work" }
    }

    /** Stops a camera that started before the other side answered that it takes no video */
    @Throws(Exception::class)
    suspend fun stopsACameraNobodyTakes() {
        val sender = webRtc.connect(PeerConfig(video = VideoConfig(camera = true)))
        val viewer = webRtc.connect()
        try {
            val offer = within("the offer") { sender.createOffer() }
            within("the camera") { sender.startCamera(CameraConfig(width = 640, height = 480)) }
            sender.acceptAnswer(within("the answer") { viewer.acceptOffer(offer) })
            within("the camera to stop") { sender.camera.first { it == CameraState.OFF } }
            within("the connection") { sender.state.first { it == PeerConnectionState.OPEN } }
        } finally {
            sender.close()
            viewer.close()
        }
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

    /** Has the camera go on without a pause while [something] happens to the app, and for 3 seconds after that */
    @Throws(Exception::class)
    suspend fun goesOnWhile(something: suspend () -> Unit) = filming { sender, _ ->
        within("the camera") { sender.startCamera(CameraConfig(width = 640, height = 480)) }
        coroutineScope {
            val states = mutableListOf<CameraState>()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { sender.camera.collect { states += it } }
            something()
            delay(3.seconds)
            watching.cancel()
            check(states == listOf(CameraState.ON)) { "The camera was $states" }
        }
    }

    /** Returns once pictures come */
    private suspend fun VideoTrack.hasPictures() {
        within("pictures") { size.first { it != null } }
    }

    /** Runs [block] with two connected sides, the first of which can send its camera while the other does this with [video], and closes both */
    private suspend fun filming(
        video: VideoConfig? = VideoConfig(camera = true),
        block: suspend (sender: PeerConnection, viewer: PeerConnection) -> Unit,
    ) {
        val sender = webRtc.connect(PeerConfig(video = VideoConfig(camera = true)))
        val viewer = webRtc.connect(PeerConfig(video = video))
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
