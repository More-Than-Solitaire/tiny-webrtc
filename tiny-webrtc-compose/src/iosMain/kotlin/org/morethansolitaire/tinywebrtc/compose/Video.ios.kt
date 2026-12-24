package org.morethansolitaire.tinywebrtc.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView

@Composable
public actual fun Video(track: VideoTrack?, modifier: Modifier, scale: VideoScale) {
    UIKitView(
        factory = ::VideoView,
        modifier = modifier,
        update = {
            it.scale = scale
            it.track = track
        },
        onReset = { it.track = null },
        // touches are for what's around it, as on Android
        properties = UIKitInteropProperties(interactionMode = null),
    )
}
