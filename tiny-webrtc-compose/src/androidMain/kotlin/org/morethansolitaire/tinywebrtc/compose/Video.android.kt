package org.morethansolitaire.tinywebrtc.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoView

@Composable
public actual fun Video(track: VideoTrack?, modifier: Modifier, scale: VideoScale) {
    AndroidView(
        factory = ::VideoView,
        modifier = modifier,
        // so that a list uses it again for another video
        onReset = { it.track = null },
        update = {
            it.scale = scale
            it.track = track
        },
    )
}

@EngineApi
@Composable
public actual fun RtcVideo(track: RtcTrack?, modifier: Modifier, scale: VideoScale, onSize: (VideoSize?) -> Unit) {
    var view by remember { mutableStateOf<RtcVideoView?>(null) }
    val tell by rememberUpdatedState(onSize)
    LaunchedEffect(view) { view?.size?.collect { tell(it) } }
    AndroidView(
        factory = { RtcVideoView(it).also { made -> view = made } },
        modifier = modifier,
        onReset = { it.track = null },
        update = {
            it.scale = scale
            it.track = track
        },
    )
}
