package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A moving picture of a [PeerConnection], for a `VideoView`; several can show it at once, and it goes on if none does */
public class VideoTrack internal constructor(
    /** The page it's in */
    internal val page: ScriptPage,
    /** What the page calls it */
    internal val name: String,
) {
    /** Backs [size] */
    private val _size = MutableStateFlow<VideoSize?>(null)

    /** How large its pictures are, or null while none come: before the first, and once there was none for some 3 seconds */
    public val size: StateFlow<VideoSize?> = _size.asStateFlow()

    /** Changes [size] */
    internal fun resized(size: VideoSize?) {
        _size.value = size
    }
}

/** The size of a picture the right way up */
public data class VideoSize(
    /** In pixels */
    public val width: Int,
    /** In pixels */
    public val height: Int,
)

/** How a picture that has another shape than its view is shown in it; it's never distorted */
public enum class VideoScale {
    /** All of it, with room left over on two sides */
    FIT,

    /** Large enough to leave no room, so two of its sides are cut off */
    FILL,
}
