@file:JvmName("TrackPictures")

package org.morethansolitaire.tinywebrtc.engine

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.morethansolitaire.tinywebrtc.onMain

/**
 * Draws the track's pictures on [surface], such as that of a `MediaCodec` or a `SurfaceTexture`, until this is cancelled, or the track is over and it returns. Pictures of another shape than [width]
 * by [height] pixels, which is the size of the surface, are fitted into it, with a black rest, and a track that's turned off is black. The app needn't be on screen. Once it returned, nothing is
 * drawn on [surface] any more, but only some 20 ms later can something else than this draw there. It costs as much as another [RtcVideoView].
 * @throws IllegalArgumentException if [width] or [height] isn't above 0, or the track is sound
 * @throws IllegalStateException if the engine is closed
 */
@EngineApi
public suspend fun RtcTrack.drawOn(surface: Surface, width: Int, height: Int) {
    require(width > 0 && height > 0) { "There are no pictures of $width by $height" }
    val isOver = CompletableDeferred<Unit>()
    val target =
        object : Target(engine) {
            override fun surface(width: Int, height: Int) = surface

            override fun onEnd() {
                isOver.complete(Unit)
            }
        }
    draw(target, width, height, isWhole = true) { isOver.await() }
}

/**
 * The track's pictures while they're collected, until it's over, the right way up and each as large as the video is then. A picture is only there until the collector returns, and what comes meanwhile
 * is left out but for the newest. They have the format `RGBA_8888`: one plane, whose rows can be longer than the picture is wide (`rowStride`), or from Android 9 on a `hardwareBuffer`. When the video
 * changes its size, there's none for some 0.2 seconds. A track that's turned off gives black ones. The app needn't be on screen. It costs as much as another [RtcVideoView].
 * Collecting it throws an [IllegalArgumentException] if the track is sound, and an [IllegalStateException] if the engine is closed.
 */
@EngineApi
public val RtcTrack.frames: Flow<Image>
    get() = flow {
        // there's a picture
        val news = Channel<Unit>(Channel.CONFLATED)
        // one for each size, which the collector closes, as it can have a picture of the one before still
        val readers = Channel<ImageReader>(Channel.UNLIMITED)
        val target =
            object : Target(engine) {
                override fun surface(width: Int, height: Int): Surface {
                    // one that the app has, the newest, and the next
                    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
                    reader.setOnImageAvailableListener({ news.trySend(Unit) }, Handler(Looper.getMainLooper()))
                    readers.trySend(reader)
                    return reader.surface
                }

                override fun onEnd() {
                    news.close()
                }
            }
        var now: ImageReader? = null
        try {
            draw(target) {
                for (some in news) {
                    while (true) {
                        val next = readers.tryReceive().getOrNull() ?: break
                        now?.close()
                        now = next
                    }
                    now?.acquireLatestImage()?.use { emit(it) }
                }
            }
        } finally {
            now?.close()
            while (true) readers.tryReceive().getOrNull()?.close() ?: break
        }
    }

/** What a track is drawn on, which has [engine] tell the app if Android refuses that */
@EngineApi
private abstract class Target(private val engine: RtcEngine) : TrackDrawing.Target {
    override fun onRefused(reason: String) = engine.tellProblem(reason, isError = true)
}

/** Has this track drawn on [target] while [block] runs, as [TrackDrawing] says */
@EngineApi
private suspend fun RtcTrack.draw(target: Target, width: Int = 0, height: Int = 0, isWhole: Boolean = false, block: suspend () -> Unit) {
    require(kind == RtcTrack.VIDEO) { "Sound has no pictures" }
    val drawing = TrackDrawing(engine, target, width, height, isWhole)
    try {
        addViewer(drawing)
        block()
    } finally {
        removeViewer(drawing)
        onMain { drawing.close() }
    }
}
