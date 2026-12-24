package org.morethansolitaire.tinywebrtc.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView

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
