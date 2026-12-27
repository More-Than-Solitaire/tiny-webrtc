@file:JvmName("TrackPictures")

package org.morethansolitaire.tinywebrtc.engine

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
        val target = Readers(engine)
        try {
            draw(target) {
                var seen = 0
                while (!target.isOver) {
                    seen = target.news.first { it != seen }
                    target.take()?.use { emit(it) }
                }
            }
        } finally {
            target.close()
        }
    }

/** Has a track drawn into memory, for [engine]; only for whoever collects its pictures, but for what [TrackDrawing] calls */
@EngineApi
private class Readers(engine: RtcEngine) : Target(engine) {
    /** Changes with each picture and with the end. Not a channel, which would add some 25 KB to an app that has none. */
    val news = MutableStateFlow(0)

    /** Whether the track is over */
    @Volatile var isOver = false
        private set

    /** What's drawn into, one for each size, the newest last; those before go with [take], as the app can have a picture of one still */
    private val all = ArrayList<ImageReader>()

    override fun surface(width: Int, height: Int): Surface {
        // one that the app has, the newest, and the next
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ news.value++ }, Handler(Looper.getMainLooper()))
        synchronized(all) { all += reader }
        return reader.surface
    }

    override fun onEnd() {
        isOver = true
        news.value++
    }

    /** The newest picture that wasn't taken yet, or null if there's none */
    fun take(): Image? = synchronized(all) {
        while (all.size > 1) all.removeAt(0).close()
        all.firstOrNull()?.acquireLatestImage()
    }

    /** Lets go of everything, once nothing is drawn any more */
    fun close() = synchronized(all) { all.forEach { it.close() } }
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
