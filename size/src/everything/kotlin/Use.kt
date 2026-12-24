package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraFacing
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoView

/** What the app with data channels only does, and audio and video, also of several people, the microphone, the camera and stats */
suspend fun use(activity: Activity): String {
    val config =
        PeerConfig(
            iceServers = listOf(IceServer("stun:stun.example.com:3478")),
            audio = AudioConfig(microphone = true, maxIncoming = 16),
            video = VideoConfig(camera = true, maxIncoming = 9),
        )
    val peer = TinyWebRtc(activity).connect(config)
    peer.acceptAnswer(peer.createOffer())
    peer.volume = 0.5
    peer.startMicrophone()
    peer.startCamera(CameraConfig(facing = CameraFacing.BACK))
    val video = peer.remoteVideo.first { it != null }
    val others = peer.remoteVideos.value.map { it.mid + it.streamId }
    peer.remoteAudios.value.forEach { it.volume = 0.5 }
    activity.setContentView(
        VideoView(activity).apply {
            track = video
            scale = VideoScale.FILL
        },
    )
    peer.stopCamera()
    peer.stopMicrophone()
    peer.state.first { it == PeerConnectionState.OPEN }
    peer.send("hello")
    peer.send(ByteArray(3))
    val stats = peer.stats()
    val level = stats.audio?.level.toString() + stats.audioTracks.size + others
    return when (val message = peer.incoming.first()) {
        is Message.Text -> message.text
        is Message.Binary -> "${message.bytes.size}"
    } + level
}
