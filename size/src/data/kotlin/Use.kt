package org.morethansolitaire.tinywebrtc.size

import android.app.Activity
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** Opens a data channel, sends in it and takes a message */
suspend fun use(activity: Activity): String {
    val peer = TinyWebRtc(activity).connect(PeerConfig(listOf(IceServer("stun:stun.example.com:3478"))))
    peer.acceptAnswer(peer.createOffer())
    peer.state.first { it == PeerConnectionState.OPEN }
    peer.send("hello")
    peer.send(ByteArray(3))
    return when (val message = peer.incoming.first()) {
        is Message.Text -> message.text
        is Message.Binary -> "${message.bytes.size}"
    }
}
