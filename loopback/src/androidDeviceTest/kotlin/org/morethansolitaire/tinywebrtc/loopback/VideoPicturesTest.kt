package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.drawOn
import org.morethansolitaire.tinywebrtc.frames
import kotlin.time.Duration.Companion.seconds

/** The pictures of the other side's video, which a web page draws and sends, without any activity */
class VideoPicturesTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The app */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The page on the other side */
    private val page = VideoWeb(context)

    /** The connection to close after the test */
    private var peer: PeerConnection? = null

    @After
    fun closeAll() {
        peer?.close()
        page.close()
    }

    @Test
    fun givesEveryPictureAsItIs() = runBlocking {
        val track = receiving()
        // from the very first on, which mustn't be an empty one
        val pictures = within("pictures") { track.frames.map { Picture(it) }.take(40).toList() }
        assertEquals(setOf("160x120 rgbw"), pictures.map { it.toString() }.toSet())
        assertTrue("Not one after the other", pictures.zipWithNext().all { (a, b) -> b.time > a.time })
        assertNoDisplays()
    }

    @Test
    fun followsTheSize() = runBlocking {
        val track = receiving()
        coroutineScope {
            val news = Channel<Picture>(Channel.UNLIMITED)
            val collecting = launch { track.frames.collect { news.send(Picture(it)) } }
            suspend fun until(wanted: String) = within("$wanted pictures") {
                var last = news.receive()
                var gap = 0L
                while (last.toString() != wanted) last = news.receive().also { gap = maxOf(gap, it.time - last.time) }
                println("VideoPicturesTest: $wanted after a gap of ${gap / 1_000_000} ms at most")
                // and it stays
                delay(2_000)
                val after = generateSequence { news.tryReceive().getOrNull() }.toList()
                assertTrue("Only ${after.size} more", after.size > 10)
                assertEquals(setOf(wanted), after.map { it.toString() }.toSet())
            }
            until("160x120 rgbw")
            for ((index, size) in listOf(120 to 160, 320 to 240, 160 to 120).withIndex()) {
                val (width, height) = size
                page.ask("picture('q$index', ${index + 1}, $width, $height, 15)")
                page.ask("start('q$index')")
                until("${width}x$height ${CORNERS[index]}")
            }
            collecting.cancelAndJoin()
        }
        assertNoDisplays()
    }

    @Test
    fun leavesOutWhatTheAppIsTooSlowFor() = runBlocking {
        val track = receiving()
        val pictures = within("pictures") {
            track.frames.map {
                val picture = Picture(it)
                Thread.sleep(400)
                // it's still the same one
                assertEquals(picture.toString(), Picture(it).toString())
                picture
            }.take(8).toList()
        }
        // nothing waits, or they would be some 70 ms apart
        val gaps = pictures.zipWithNext { a, b -> (b.time - a.time) / 1_000_000 }.drop(1)
        assertTrue("They're $gaps ms apart", gaps.all { it > 250 })
    }

    @Test
    fun drawsOnASurfaceAgainAndAgain() = runBlocking {
        val track = receiving()
        Surfaces(160, 120).use { mine ->
            repeat(4) {
                val drawing = launch { track.drawOn(mine.reader.surface, 160, 120) }
                val pictures = within("pictures") { List(5) { mine.next() } }
                assertEquals(setOf("160x120 rgbw"), pictures.toSet())
                drawing.cancelAndJoin()
                // what Android still had
                delay(300)
                mine.empty()
            }
        }
        // twice as wide as the video, which leaves a quarter free on either side
        Surfaces(320, 120).use { wide ->
            val drawing = launch { track.drawOn(wide.reader.surface, 320, 120) }
            within("a picture in the middle") { while (!wide.isInTheMiddle()) delay(5) }
            drawing.cancelAndJoin()
        }
        assertNoDisplays()
    }

    @Test
    fun endsWithTheVideo() = runBlocking {
        val track = receiving()
        Surfaces(160, 120).use { mine ->
            val begun = CompletableDeferred<Unit>()
            val all = async { track.frames.map { begun.complete(Unit) }.count() }
            val drawing: Job = launch { track.drawOn(mine.reader.surface, 160, 120) }
            within("pictures") {
                begun.await()
                mine.next()
            }
            peer!!.close()
            within("the end", 10.seconds) {
                assertTrue(all.await() > 0)
                drawing.join()
                assertTrue("It failed", !drawing.isCancelled)
                // nothing more comes, and nobody waits for it
                assertEquals(0, track.frames.count())
                track.drawOn(mine.reader.surface, 160, 120)
            }
        }
        assertNoDisplays()
    }

    @Test
    fun givesThemToSeveralAtOnce() = runBlocking {
        val track = receiving()
        val all = List(3) { async { track.frames.map { Picture(it).toString() }.take(20).toList() } }
        within("pictures of all", 90.seconds) { all.awaitAll() }.forEach { assertEquals(setOf("160x120 rgbw"), it.toSet()) }
        assertNoDisplays()
    }

    /** Android can stop telling of pictures for good if one is missed at the start, which happened in one of 5 to 40 cases */
    @Test
    fun beginsEveryTime() = runBlocking {
        val track = receiving()
        repeat(40) { within("pictures for the ${it + 1}. time", 10.seconds) { track.frames.take(3).count() } }
    }

    @Test
    fun letsTheScreenGoOff() = runBlocking {
        val track = receiving()
        val drawing = launch { track.frames.collect {} }
        // Android hears of it with the first pictures
        delay(4_000)
        val holders = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window").let { output ->
            ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().useLines { lines ->
                lines.filter { "mHoldScreenWindow" in it }.toList()
            }
        }
        assertTrue("It's kept on: $holders", holders.none { "tinywebrtc" in it })
        drawing.cancelAndJoin()
    }

    /** What the page sends once it's connected, pictures of 160 by 120 */
    private suspend fun receiving(): VideoTrack {
        page.ask("picture('p', 0, 160, 120, 15)")
        val peer = TinyWebRtc(context).connect(PeerConfig(video = VideoConfig())).also { peer = it }
        val answer = peer.acceptOffer(page.askText("offer(['p'])"))
        page.ask("accept(${JSONObject.quote(answer)})")
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        return within("the video") { peer.remoteVideo.first { it != null }!! }
    }

    /** Fails if there's still a display of this app's */
    private suspend fun assertNoDisplays() {
        val displays = context.getSystemService(DisplayManager::class.java)
        // Android takes a moment
        within("the displays to end", 5.seconds) { while (displays.displays.any { it.name == "tiny-webrtc" }) delay(20) }
    }

    /** What's in [image]: its size, and the colors at its corners as in [VideoPage.CORNERS], or `-` for black */
    private class Picture(image: Image) {
        /** When it was drawn, in ns */
        val time = image.timestamp

        /** What it says, as an [Image] is over soon */
        private val text =
            "${image.width}x${image.height} " + listOf(.2 to .25, .8 to .25, .2 to .75, .8 to .75).joinToString("") { (x, y) ->
                val plane = image.planes[0]
                val at = (image.height * y).toInt() * plane.rowStride + (image.width * x).toInt() * plane.pixelStride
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

        override fun toString() = text
    }

    /** A surface of the app's own, and what's drawn on it */
    private class Surfaces(width: Int, height: Int) : AutoCloseable {
        /** What has it */
        val reader: ImageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)

        /** The next picture that's drawn */
        suspend fun next(): String {
            while (true) reader.acquireNextImage()?.use { return Picture(it).toString() } ?: delay(5)
        }

        /** Whether the next picture has the video in the middle half, and black at the sides; false if there's none yet */
        fun isInTheMiddle(): Boolean = reader.acquireNextImage()?.use {
            val plane = it.planes[0]
            val row =
                List(8) { i ->
                    plane.buffer.getInt(it.height / 4 * plane.rowStride + it.width * (2 * i + 1) / 16 * plane.pixelStride) and
                        0xffffff !=
                        0
                }
            row == listOf(false, false, true, true, true, true, false, false)
        } == true

        /** Throws away what's there */
        fun empty() {
            while (true) reader.acquireNextImage()?.close() ?: return
        }

        override fun close() = reader.close()
    }

    private companion object {
        /** The corners of the pictures that are turned once, twice and three times */
        val CORNERS = listOf("gbwr", "bwrg", "wrgb")
    }
}
