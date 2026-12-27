@file:JvmName("VideoPictures")

package org.morethansolitaire.tinywebrtc

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.coroutines.suspendCoroutine

/**
 * Draws the video on [surface], such as that of a `MediaCodec` or a `SurfaceTexture`, until this is cancelled, or the video ends and it returns. A video of another shape than [width] by
 * [height] pixels, which is the size of the surface, is fitted into it, with a black rest. The app needn't be on screen. Once it returned, nothing is drawn on [surface] any more, but only some 20 ms later can something
 * else than this draw there. It costs as much as another [VideoView].
 * @throws IllegalArgumentException if [width] or [height] isn't above 0
 */
public suspend fun VideoTrack.drawOn(surface: Surface, width: Int, height: Int) {
    require(width > 0 && height > 0) { "There are no pictures of $width by $height" }
    warn("drawOn")
    if (hasEnded.value) return
    val display = onMain { display(surface, width, height) }
    try {
        hasEnded.first { it }
    } finally {
        onMain { display.close() }
    }
}

/**
 * The video's pictures while they're collected, until it ends, each as large as the video is then. A picture is only there until the collector returns, and what comes meanwhile is left out but for the
 * newest. They have the format `RGBA_8888`: one plane, whose rows can be longer than the picture is wide (`rowStride`), or from Android 9 on a `hardwareBuffer`. The app needn't be on
 * screen. It costs as much as another [VideoView].
 */
public val VideoTrack.frames: Flow<Image>
    get() = flow {
        warn("frames")
        coroutineScope {
            // something may have changed, or there's a picture
            val news = Channel<Unit>(Channel.CONFLATED)
            // not combine(), which adds 7 KB to an app
            val following = launch {
                launch { size.collect { news.trySend(Unit) } }
                hasEnded.collect { news.trySend(Unit) }
            }
            var now: Pictures? = null
            var next: Pictures? = null
            try {
                for (some in news) {
                    if (hasEnded.value) break
                    val size = size.value
                    if (size != null && size != (next ?: now)?.size) {
                        next?.close()
                        next = Pictures(size) { news.trySend(Unit) }.also { it.open(this@frames) }
                    }
                    // the ones of the size before go on until there's one of the new
                    val first = next?.take()
                    if (first != null) {
                        now?.close()
                        now = next
                        next = null
                    }
                    (first ?: now?.take())?.use { emit(it) }
                }
            } finally {
                following.cancel()
                next?.close()
                now?.close()
            }
        }
    }

/** The pictures of a video while it has this [size]; [onPicture] is told of each */
private class Pictures(val size: VideoSize, private val onPicture: () -> Unit) {
    /** Whether they're the video's yet */
    @Volatile private var isVideo = false

    /** What they're drawn into: one that the app has, the newest, and the next */
    private val reader = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 3)

    /** What draws them, once it's open */
    private var display: VideoDisplay? = null

    /** Has [track] drawn */
    suspend fun open(track: VideoTrack) {
        display = onMain {
            track.display(reader.surface, size.width, size.height, reader) {
                isVideo = true
                onPicture()
            }
        }
    }

    /** The newest that wasn't taken yet, or null if there's none */
    fun take(): Image? = if (isVideo) reader.acquireLatestImage() else null

    /** Ends them */
    suspend fun close() {
        onMain { display?.close() }
        reader.close()
    }
}

/** Has the page draw this video on [surface] until that's closed; [reader] and [onPicture] are for [VideoDisplay]. Only for the main thread. */
private fun VideoTrack.display(surface: Surface, width: Int, height: Int, reader: ImageReader? = null, onPicture: () -> Unit = {}) =
    VideoDisplay(
        page as VideoWindow.Opener,
        VideoScript.show(name, VideoScale.FIT, rest = "black"),
        surface,
        width,
        height,
        reader,
        onPicture,
    )

/** Says that [feature] is slow */
private fun VideoTrack.warn(feature: String) = (page as VideoWindow.Opener).warnings.once(
    feature,
    "VideoTrack.$feature: Each picture is drawn once more for the app, which takes about half a processor core on a phone, " +
        "as much as another VideoView. If it's only to be shown, use a VideoView.",
)

/** What [block] returns on the main thread; it isn't cancelled, so that nothing stays open */
internal suspend fun <T> onMain(block: () -> T): T {
    if (Looper.myLooper() == Looper.getMainLooper()) return block()
    return suspendCoroutine { waits -> Handler(Looper.getMainLooper()).post { waits.resumeWith(runCatching(block)) } }
}
