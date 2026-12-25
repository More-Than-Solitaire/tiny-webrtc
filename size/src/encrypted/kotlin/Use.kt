package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraFacing
import org.morethansolitaire.tinywebrtc.EncryptionConfig
import org.morethansolitaire.tinywebrtc.EncryptionKey
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.UnreviewedEncryption
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoView

/** What the app that uses everything does, with its audio and video encrypted, another key, and what the tracks say about that */
@OptIn(UnreviewedEncryption::class)
suspend fun use(activity: Activity): String {
    val config =
        PeerConfig(
            iceServers = listOf(IceServer("stun:stun.example.com:3478")),
            audio = AudioConfig(microphone = true, maxIncoming = 16),
            video = VideoConfig(camera = true, maxIncoming = 9),
            encryption = EncryptionConfig(EncryptionKey(ByteArray(32))),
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
    peer.setEncryptionKey(EncryptionKey(ByteArray(32), index = 1))
    peer.removeEncryptionKey(0)
    val decrypted = video?.isDecrypted?.value == true && peer.remoteAudios.value.all { it.isDecrypted?.value == true }
    peer.stopCamera()
    peer.stopMicrophone()
    peer.state.first { it == PeerConnectionState.OPEN }
    peer.send("hello")
    peer.send(ByteArray(3))
    val stats = peer.stats()
    val level = stats.audio?.level.toString() + stats.audioTracks.size + others + decrypted
    return when (val message = peer.incoming.first()) {
        is Message.Text -> message.text
        is Message.Binary -> "${message.bytes.size}"
    } + level
}
