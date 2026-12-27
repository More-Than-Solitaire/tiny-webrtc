package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcDescription
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcServer
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver
import org.morethansolitaire.tinywebrtc.engine.RtcVideoView
import org.morethansolitaire.tinywebrtc.engine.createAnswer
import org.morethansolitaire.tinywebrtc.engine.setLocalDescription
import org.morethansolitaire.tinywebrtc.engine.setRemoteDescription

/** Answers with the engine: sends the microphone, and shows the video that the other side sends */
@OptIn(EngineApi::class)
suspend fun use(activity: Activity): String {
    val video = MutableStateFlow<RtcTrack?>(null)
    val engine = RtcEngine(activity, object : RtcEngine.Events {})
    val connection = engine.connect()
    connection.start(
        RtcConfig(listOf(RtcServer(listOf("stun:stun.example.com:3478")))),
        rollsBack = false,
        object : RtcConnection.Events {
            override fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) {
                added.firstOrNull { !it.isAudio }?.let { video.value = it.remoteTrack }
            }
        },
    )
    // any text will do, as this only has to compile
    connection.setRemoteDescription(RtcDescription("offer", activity.packageName))
    connection.addTrack(engine.microphone("voice"), listOf("me"))
    val answer = connection.createAnswer()
    connection.setLocalDescription(answer)
    val track = video.first { it != null }
    activity.setContentView(
        RtcVideoView(activity).apply {
            this.track = track
            scale = VideoScale.FILL
        },
    )
    connection.release()
    engine.close()
    return answer.sdp
}
