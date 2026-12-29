package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.EngineWorker
import org.morethansolitaire.tinywebrtc.engine.OwnPicture
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource
import org.morethansolitaire.tinywebrtc.engine.frames
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGSizeMake
import platform.CoreImage.CIColor
import platform.CoreImage.CIContext
import platform.CoreImage.CIImage
import platform.CoreImage.kCIFormatRGBA8
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Pictures of the app's own that the engine sends from one connection to another on iOS, in steps Swift can call */
@OptIn(EngineApi::class)
class EnginePictures {
    /** What the engine told of */
    private val problems = Channel<String>(Channel.UNLIMITED)

    /** What draws, which is of the other side here, too */
    private val context = CIContext()

    /** Pictures arrive with their colors where they were, turned as the app said and as large as they are, and one that stands still is there for whoever looks later */
    @Throws(Exception::class)
    suspend fun arriveAsTheyAre() = drawing { source, _, theirs, draw ->
        check(!source.isDrawing) { "It draws nothing yet" }
        draw(160, 120, 0)
        theirs.shows("160x120 rgbw")
        check(source.isDrawing && !source.isFilming)
        draw(320, 240, 90)
        theirs.shows("240x320 brwg")
        draw(320, 240, 180)
        theirs.shows("320x240 wbgr")
        delay(3.seconds)
        theirs.shows("320x240 wbgr")
    }

    /** They arrive though the other side likes H.265 best, with which iOS's web view never sends a whole one */
    @Throws(Exception::class)
    suspend fun arriveWithoutH265() = drawing(likesH265 = true) { _, _, theirs, draw ->
        draw(160, 120, 0)
        theirs.shows("160x120 rgbw")
    }

    /** One that's turned off is black at the other side, and its pictures come back */
    @Throws(Exception::class)
    suspend fun areBlackWhileTheirTrackIsOff() = drawing { source, ours, theirs, draw ->
        draw(160, 120, 0)
        theirs.shows("160x120 rgbw")
        ours.enable(false)
        theirs.shows("160x120 ----")
        // what's drawn meanwhile isn't seen either
        draw(160, 120, 180)
        val seen = theirs.next(6)
        check(seen.all { it == "160x120 ----" }) { "It's off, and the other side sees $seen" }
        ours.enable(true)
        theirs.shows("160x120 wbgr")
        check(source.isDrawing)
    }

    /** Nothing is drawn once the app stopped it, until it goes on */
    @Throws(Exception::class)
    suspend fun stopAndGoOn() = drawing { source, _, theirs, draw ->
        draw(160, 120, 0)
        theirs.shows("160x120 rgbw")
        source.draws(false)
        check(!source.isDrawing)
        check(!source.draw(OwnPicture(corners(160, 120)), painter)) { "It took a picture though it's stopped" }
        source.draws(true)
        draw(160, 120, 180)
        theirs.shows("160x120 wbgr")
    }

    /** Those of a screen keep their size, also after some seconds in which the web view learns what the network takes */
    @Throws(Exception::class)
    suspend fun keepTheirSizeIfTheyAreAScreens() = drawing { source, _, theirs, draw ->
        source.hint(isScreen = true)
        val until = 12.seconds
        withTimeoutOrNull(until) {
            var turn = 0
            while (true) {
                draw(1080, 2400, turn++ % 2 * 180)
                delay(66.milliseconds)
            }
        }
        draw(1080, 2400, 0)
        theirs.shows("1080x2400 rgbw")
        val sizes = theirs.next(5).map { it.substringBefore(' ') }.toSet()
        check(sizes == setOf("1080x2400")) { "They arrive as $sizes" }
    }

    /** One that's too large is told, the one before stays, and the next one is drawn, also if it was the first; an image without an end is refused at once */
    @Throws(Exception::class)
    suspend fun refuseWhatIsTooLarge() = drawing { _, _, theirs, draw ->
        suspend fun refuses() {
            draw(4104, 4096, 0)
            val problem = within("a problem") { problems.receive() }
            check("16 megapixels at most, and it has 4104 by 4096" in problem) { problem }
        }
        refuses()
        draw(160, 120, 0)
        theirs.shows("160x120 rgbw")
        refuses()
        val seen = theirs.next(4)
        check(seen.all { it == "160x120 rgbw" }) { "The one before should stay, and the other side sees $seen" }
        draw(160, 120, 180)
        theirs.shows("160x120 wbgr")
        val endless = runCatching { OwnPicture(CIImage.imageWithColor(CIColor.redColor)) }.exceptionOrNull()
        check(endless is IllegalArgumentException) { "It took an image without an end: $endless" }
    }

    /** There are no cameras yet, and it says what has them */
    @Throws(Exception::class)
    fun refuseTheCamera() {
        val engine = RtcEngine(object : RtcEngine.Events {})
        try {
            val source = engine.source()
            val refusal = runCatching { source.start("1", isFront = true, 640, 480, 30, Nobody) }.exceptionOrNull()
            check(refusal is UnsupportedOperationException && "TinyWebRtc" in refusal.message.orEmpty()) {
                "It doesn't say what to use instead: $refusal"
            }
            check(!source.isFilming)
        } finally {
            engine.close()
        }
    }

    /** Makes the pictures ready */
    private val painter = EngineWorker()

    /** Does [block] with a source, its track, the other side's, which may like H.265 best, and what draws a picture of a size, turned to the right by so many degrees */
    private suspend fun drawing(
        likesH265: Boolean = false,
        block: suspend (RtcVideoSource, ours: RtcTrack, theirs: RtcTrack, draw: (Int, Int, Int) -> Unit) -> Unit,
    ) {
        val events =
            object : RtcEngine.Events {
                override fun onProblem(text: String, isError: Boolean) {
                    problems.trySend(text)
                }
            }
        try {
            EngineTests { RtcEngine(it) }.withSource(events, likesH265) { source, ours, theirs ->
                block(source, ours, theirs) { width, height, rotation ->
                    check(source.draw(OwnPicture(corners(width, height), rotation), painter)) { "It took no picture" }
                }
            }
        } finally {
            painter.end()
        }
    }

    /** The next [count] pictures of a track, as [look] says them, without how they came */
    private suspend fun RtcTrack.next(count: Int): List<String> =
        within("$count pictures") { frames.map { look(it, context).substringBeforeLast(' ') }.take(count).toList() }

    /** Returns once a track shows [picture] */
    private suspend fun RtcTrack.shows(picture: String) {
        var last = "nothing"
        withTimeoutOrNull(60.seconds) {
            frames.map { look(it, context).substringBeforeLast(' ') }.first {
                last = it
                it == picture
            }
        } ?: error("It should show $picture, and shows $last; the engine told ${problems.tryReceive().getOrNull()}")
    }

    /** An image with red, green, blue and white at its corners */
    @OptIn(ExperimentalForeignApi::class)
    private fun corners(width: Int, height: Int): CIImage {
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val at = (y * width + x) * 4
                val color = (if (x < width / 2) 0 else 1) + if (y < height / 2) 0 else 2
                // white has all three
                for (one in 0..2) pixels[at + one] = if (color == one || color == 3) -1 else 0
                pixels[at + 3] = -1
            }
        }
        val data = pixels.usePinned { NSData.dataWithBytes(it.addressOf(0), pixels.size.convert()) }
        return CIImage.imageWithBitmapData(
            data,
            (width * 4).convert(),
            CGSizeMake(width.toDouble(), height.toDouble()),
            kCIFormatRGBA8,
            CGColorSpaceCreateDeviceRGB(),
        )
    }

    /** Hears nothing, as there's no camera */
    private object Nobody : RtcVideoSource.CameraListener {
        override fun onOpen(start: Int) = Unit

        override fun onFrames(start: Int) = Unit

        override fun onRefused(start: Int, reason: String) = Unit

        override fun onLost(start: Int, reason: String) = Unit

        override fun onClosed() = Unit
    }
}
