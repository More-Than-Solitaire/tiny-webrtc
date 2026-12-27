package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import android.graphics.SurfaceTexture
import android.view.Surface
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioCodec
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraFacing
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoCodec
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoLayer
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoView
import org.morethansolitaire.tinywebrtc.drawOn
import org.morethansolitaire.tinywebrtc.frames

/**
 * What the app with audio and video does, and what few calls need: codecs, limits, several sizes of a video, dial tones, other servers, the app's own
 * sound and pictures, and what arrives as samples and pictures
 */
suspend fun use(activity: Activity): String {
    val config =
        PeerConfig(
            iceServers = listOf(IceServer("stun:stun.example.com:3478")),
            audio = AudioConfig(
                microphone = true,
                maxIncoming = 16,
                sound = true,
                tones = true,
                codecs = listOf(AudioCodec.OPUS),
                samples = true,
            ),
            video = VideoConfig(
                camera = true,
                maxIncoming = 9,
                pictures = true,
                codecs = listOf(VideoCodec.VP9),
                layers = listOf(VideoLayer("f")),
            ),
        )
    val support = TinyWebRtc(activity).mediaSupport().sentVideo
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
    peer.limitVideo(300_000)
    peer.limitAudio(null)
    peer.sendTones("1")
    peer.setIceServers(emptyList())
    peer.sendPictures { ByteArray(3) }
    peer.sendSound { ShortArray(3) }
    val blocks = peer.remoteAudios.value.map { it.samples.first().number } + peer.microphoneSamples.first().samples.size
    val width = video?.frames?.first()?.width
    video?.drawOn(Surface(SurfaceTexture(0)), 640, 480)
    peer.stopCamera()
    peer.stopMicrophone()
    peer.state.first { it == PeerConnectionState.OPEN }
    peer.send("hello")
    peer.send(ByteArray(3))
    val stats = peer.stats()
    val level =
        stats.audio?.level.toString() + stats.audioTracks.size + others + blocks + width + support + stats.videoCodec + stats.audioCodec
    return when (val message = peer.incoming.first()) {
        is Message.Text -> message.text
        is Message.Binary -> "${message.bytes.size}"
    } + level
}
