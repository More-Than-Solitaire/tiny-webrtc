package org.morethansolitaire.tinywebrtc.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcTrack

/**
 * Shows [track], or nothing if it's null; [scale] is how, if its picture has another shape. It has no size of its own, so give it one with
 * [modifier], such as an `aspectRatio` from [VideoTrack.size]. What the picture leaves free shows what's behind.
 */
@Composable
public expect fun Video(track: VideoTrack?, modifier: Modifier = Modifier, scale: VideoScale = VideoScale.FIT)

/**
 * The same for a [track] of an engine. [onSize] hears how large its picture is, for the shape that you give this, or null while there's none; if it's sound, this throws an
 * [IllegalArgumentException].
 */
@EngineApi
@Composable
public expect fun RtcVideo(
    track: RtcTrack?,
    modifier: Modifier = Modifier,
    scale: VideoScale = VideoScale.FIT,
    onSize: (VideoSize?) -> Unit = {},
)
