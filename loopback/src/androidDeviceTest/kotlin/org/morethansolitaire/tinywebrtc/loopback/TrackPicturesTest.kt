package org.morethansolitaire.tinywebrtc.loopback

import android.hardware.display.DisplayManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.drawOn
import org.morethansolitaire.tinywebrtc.engine.frames
import kotlin.time.Duration.Companion.seconds

/** An app gets the pictures of the other side's track of an engine, which the page makes */
@OptIn(EngineApi::class)
class TrackPicturesTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The app */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The engine of the test */
    private lateinit var engine: RtcEngine

    /** Does [block] with a track, and what gives it pictures of another size, turned so many times; nothing is left of what drew them */
    private fun withPictures(block: suspend CoroutineScope.(RtcTrack, (Int, Int, Int) -> Unit) -> Unit) = runBlocking {
        EngineTests { events -> RtcEngine(context, events).also { engine = it } }.withPictures { track, draw ->
            coroutineScope { block(track, draw) }
            val displays = context.getSystemService(DisplayManager::class.java)
            // Android takes a moment
            within("the displays to end", 5.seconds) { while (displays.displays.any { it.name == "tiny-webrtc" }) delay(20) }
        }
    }

    /** Whether it's of one color, as an emulator's web view paints up to four when a video changes its size, which a phone's doesn't */
    private fun isPainted(picture: String) = Build.HARDWARE in setOf("ranchu", "goldfish") && picture.takeLast(4).toSet().size == 1

    @Test
    fun givesEveryPictureAsLargeAsItIs() = withPictures { track, draw ->
        val news = Channel<Picture>(Channel.UNLIMITED)
        val collecting = launch { track.frames.collect { news.send(Picture(it)) } }

        suspend fun until(wanted: String): List<String> = within("$wanted pictures") {
            val before = ArrayList<String>()
            while (before.lastOrNull() != wanted) before += news.receive().toString()
            val after = List(20) { news.receive() }
            assertEquals(setOf(wanted), after.map { it.toString() }.toSet())
            assertTrue("Not one after the other", after.zipWithNext().all { (a, b) -> b.time > a.time })
            before
        }
        assertEquals(emptyList<String>(), until("160x120 rgbw").dropLast(1).filterNot(::isPainted))
        for ((n, size) in listOf(120 to 160, 320 to 240, 160 to 120).withIndex()) {
            val (width, height) = size
            draw(width, height, n + 1)
            val before = until("${width}x$height ${listOf("gbwr", "bwrg", "wrgb")[n]}")
            assertTrue("It gave $before", before.none { ("-" in it || "?" in it) && !isPainted(it) })
        }
        track.enable(false)
        until("160x120 ----")
        collecting.cancelAndJoin()
    }

    @Test
    fun leavesOutWhatTheAppIsTooSlowFor() = withPictures { track, _ ->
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
    fun drawsOnASurfaceOfAnyShape() = withPictures { track, draw ->
        Surfaces(160, 120).use { mine ->
            repeat(3) {
                val drawing = launch { track.drawOn(mine.reader.surface, 160, 120) }
                val pictures = within("pictures") { List(5) { mine.next() } }
                assertEquals(setOf("160x120 rgbw"), pictures.filterNot(::isPainted).toSet())
                drawing.cancelAndJoin()
                // what Android still had
                delay(300)
                mine.empty()
            }
        }
        // twice as wide as the video, which leaves a quarter free on either side; the same after another size
        Surfaces(320, 120).use { wide ->
            val drawing = launch { track.drawOn(wide.reader.surface, 320, 120) }
            within("a picture in the middle") { while (!wide.isInTheMiddle()) delay(5) }
            draw(320, 240, 0)
            delay(1_000)
            wide.empty()
            within("a larger one there") { while (!wide.isInTheMiddle()) delay(5) }
            drawing.cancelAndJoin()
        }
    }

    @Test
    fun endsWithTheTrack() = withPictures { track, _ ->
        Surfaces(160, 120).use { mine ->
            val begun = CompletableDeferred<Unit>()
            val all = async { track.frames.map { begun.complete(Unit) }.count() }
            val drawing = launch { track.drawOn(mine.reader.surface, 160, 120) }
            within("pictures") {
                begun.await()
                mine.next()
            }
            // as when its connection closes
            track.end()
            within("the end", 10.seconds) {
                assertTrue(all.await() > 0)
                drawing.join()
                assertTrue("It failed", !drawing.isCancelled)
                // nothing more comes, and nobody waits for it
                assertEquals(0, track.frames.count())
                track.drawOn(mine.reader.surface, 160, 120)
            }
        }
    }

    @Test
    fun givesThemToSeveralAtOnce() = withPictures { track, _ ->
        val all = List(3) { async { track.frames.map { Picture(it).toString() }.take(20).toList() } }
        within("pictures of all", 90.seconds) {
            all.awaitAll()
        }.forEach { assertEquals(setOf("160x120 rgbw"), it.filterNot(::isPainted).toSet()) }
    }

    @Test
    fun refusesWhatHasNoPictures() = withPictures { track, _ ->
        Surfaces(160, 120).use { mine ->
            val sound = engine.microphone("a voice")
            for (
            refused in listOf(
                runCatching { sound.drawOn(mine.reader.surface, 160, 120) },
                runCatching { sound.frames.count() },
                runCatching { track.drawOn(mine.reader.surface, 0, 120) },
            )
            ) {
                assertTrue("It ended with $refused", refused.exceptionOrNull() is IllegalArgumentException)
            }
        }
    }
}
