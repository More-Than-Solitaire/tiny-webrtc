package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.TrackDrawing
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/** The engine draws the other side's track, whose pictures the page makes, on surfaces of the app's */
@OptIn(EngineApi::class)
class TrackDrawingTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** Whether it's an emulator, whose web view paints pictures that a phone's does not */
    private val isEmulator = Build.HARDWARE in setOf("ranchu", "goldfish")

    /** The engine of the test */
    private lateinit var engine: RtcEngine

    /** The engine's thread, which isn't the main one, as in tiny-webrtc-compat */
    private val engineThread = OwnThread()

    /** The tests with whose pictures this works */
    private val tests =
        EngineTests { events ->
            RtcEngine(InstrumentationRegistry.getInstrumentation().targetContext, events, engineThread).also { engine = it }
        }

    /** Where pictures arrive */
    private val thread = HandlerThread("pictures").apply { start() }

    @After
    fun end() {
        thread.quit()
    }

    /** A thread of its own for an engine */
    private class OwnThread : EngineThread {
        /** The thread */
        private val thread = HandlerThread("engine").apply { start() }

        /** Puts something on it */
        private val handler = Handler(thread.looper)

        override fun post(block: Runnable): Boolean = handler.post(block)

        override fun call(block: Runnable) {
            if (Looper.myLooper() == thread.looper) return block.run()
            val done = CountDownLatch(1)
            if (post { block.run().also { done.countDown() } }) done.await()
        }

        override fun postDelayed(block: Runnable, delayMs: Long) {
            handler.postDelayed(block, delayMs)
        }

        override fun cancel(block: Runnable) = handler.removeCallbacks(block)

        override fun end() {
            thread.quitSafely()
        }
    }

    /** What's drawn, as `160x120 rgbw` with the colors at the corners, or `-` for black */
    private inner class Pictures : TrackDrawing.Target {
        /** The pictures, with when they were drawn, in ns */
        val all = Channel<Pair<Long, String>>(Channel.UNLIMITED)

        /** The one that's drawn on, and those before */
        private val readers = ArrayList<ImageReader>()

        override fun surface(width: Int, height: Int): Surface {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            readers += reader
            reader.setOnImageAvailableListener({ from ->
                from.acquireLatestImage()?.use { image ->
                    val plane = image.planes[0]
                    val corners = listOf(.1 to .1, .9 to .1, .1 to .9, .9 to .9).joinToString("") { (x, y) ->
                        val at = (height * y).toInt() * plane.rowStride + (width * x).toInt() * plane.pixelStride
                        val (r, g, b) = List(3) { plane.buffer.get(at + it).toInt() and 255 > 150 }
                        when {
                            r && g && b -> "w"
                            r && !g && !b -> "r"
                            !r && g && !b -> "g"
                            !r && !g && b -> "b"
                            r || g || b -> "?"
                            else -> "-"
                        }
                    }
                    all.trySend(image.timestamp to "${width}x$height $corners")
                }
            }, Handler(thread.looper))
            return reader.surface
        }

        override fun onRefused(reason: String) = error(reason)

        /** The next [count] pictures */
        suspend fun next(count: Int): List<Pair<Long, String>> = within("$count pictures", 30.seconds) { List(count) { all.receive() } }

        /** What there is until [wanted] comes, and that it stays */
        suspend fun until(wanted: String): List<String> {
            val before = ArrayList<Pair<Long, String>>()
            within("$wanted, not ${before.lastOrNull()}", 30.seconds) {
                while (before.lastOrNull()?.second !=
                    wanted
                ) {
                    before += all.receive()
                }
            }
            assertEquals(setOf(wanted), next(20).map { it.second }.toSet())
            return before.map { it.second }
        }
    }

    /** What [block] returns on the main thread */
    private suspend fun <T> onMain(block: () -> T): T {
        val done = CompletableDeferred<T>()
        Handler(Looper.getMainLooper()).post { done.complete(block()) }
        return done.await()
    }

    /** Does [block] with what draws a track, the pictures, and what changes them */
    private fun drawing(block: suspend (TrackDrawing, RtcTrack, Pictures, (Int, Int, Int) -> Unit) -> Unit) = runBlocking {
        tests.withPictures { track, draw ->
            val pictures = Pictures()
            val drawing = onMain { TrackDrawing(engine, pictures) }
            track.addViewer(drawing)
            block(drawing, track, pictures, draw)
            track.removeViewer(drawing)
            onMain { drawing.close() }
        }
    }

    @Test
    fun givesEveryPictureAsLargeAsItIs() = drawing { _, _, pictures, draw ->
        // from the very first on
        val first = pictures.next(20)
        assertEquals(setOf("160x120 rgbw"), first.map { it.second }.toSet())
        assertTrue("Their times don't rise", first.zipWithNext().all { (a, b) -> b.first > a.first })
        for ((n, size) in listOf(120 to 160, 320 to 240, 160 to 120).withIndex()) {
            val (width, height) = size
            draw(width, height, n + 1)
            val before = pictures.until("${width}x$height ${listOf("gbwr", "bwrg", "wrgb")[n]}")
            // the ones of before, and a few that are cut off, but none with something beside it
            println("TrackDrawingTest: before $size came ${before.groupingBy { it }.eachCount()}")
            // An emulator's web view paints up to four of one color when a video changes its size. A phone's didn't in 60 cases.
            assertTrue("It gave $before", before.none { ("-" in it || "?" in it) && !(isEmulator && it.takeLast(4).toSet().size == 1) })
        }
    }

    @Test
    fun isBlackWhileTheTrackIsOff() = drawing { drawing, track, pictures, _ ->
        pictures.until("160x120 rgbw")
        track.enable(false)
        pictures.until("160x120 ----")
        track.enable(true)
        pictures.until("160x120 rgbw")
        // and from the start, without a wait
        track.removeViewer(drawing)
        onMain { }
        track.enable(false)
        val black = Pictures()
        val other = onMain { TrackDrawing(engine, black) }
        val from = System.nanoTime()
        track.addViewer(other)
        assertEquals(setOf("160x120 ----"), black.next(5).map { it.second }.toSet())
        println("TrackDrawingTest: black began after ${(System.nanoTime() - from) / 1_000_000} ms")
        track.removeViewer(other)
        onMain { other.close() }
    }

    /** As when an app asks for the pixels of a frame on that thread, and waits for them there */
    @Test
    fun beginsWhileTheEnginesThreadWaits() = drawing { _, track, _, _ ->
        // the second time with a size that the pictures haven't got
        for ((width, height) in listOf(160 to 120, 320 to 240)) {
            val pictures = Pictures()
            val drawing = onMain { TrackDrawing(engine, pictures, width, height) }
            val isThere = CountDownLatch(1)
            val hasWaited = CompletableDeferred<Boolean>()
            engineThread.post {
                track.addViewer(drawing)
                hasWaited.complete(isThere.await(10, TimeUnit.SECONDS))
            }
            assertEquals("${width}x$height rgbw", pictures.next(1).single().second)
            isThere.countDown()
            assertTrue(hasWaited.await())
            // and the page has the last word
            pictures.until("160x120 rgbw")
            track.removeViewer(drawing)
            onMain { drawing.close() }
        }
    }

    @Test
    fun drawsNothingOnceItIsClosed() = drawing { _, track, _, _ ->
        repeat(10) {
            val pictures = Pictures()
            val drawing = onMain { TrackDrawing(engine, pictures) }
            track.addViewer(drawing)
            // the first one is never an empty one, but an emulator's web view can paint one of one color, as below
            val first = pictures.next(3).map { it.second }
            assertEquals(setOf("160x120 rgbw"), first.filterNot { isEmulator && it.takeLast(4).toSet().size == 1 }.toSet())
            track.removeViewer(drawing)
            onMain { drawing.close() }
            val closed = System.nanoTime()
            delay(300)
            val late = generateSequence { pictures.all.tryReceive().getOrNull() }.count { it.first > closed }
            assertEquals("Drawn after it was closed", 0, late)
        }
    }

    @Test
    fun endsWithoutABlackPicture() = runBlocking {
        val pictures = Pictures()
        tests.withPictures { track, _ ->
            track.addViewer(onMain { TrackDrawing(engine, pictures) })
            pictures.until("160x120 rgbw")
        }
        // the page is gone now, and what it showed with it
        delay(2_000)
        assertEquals(emptySet<String>(), generateSequence { pictures.all.tryReceive().getOrNull()?.second }.toSet() - "160x120 rgbw")
    }
}
