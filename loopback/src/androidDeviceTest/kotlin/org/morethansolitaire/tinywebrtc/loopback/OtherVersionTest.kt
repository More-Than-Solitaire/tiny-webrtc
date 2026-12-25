package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Tests with one side in this device's WebView, and the other in the Chrome of the computer the emulator is on, which has today's WebRTC. All others have
 * the same web view on both sides, so they can't notice what two versions make of each other. Skipped unless it's run with `computerPages`.
 */
class OtherVersionTest {
    /** The library in this device */
    private val here = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext) as PageWebRtc

    @Before
    fun needsTheComputer() = assumeTrue(
        "There is no computer with pages",
        InstrumentationRegistry.getArguments().getString("computerPages") == "true",
    )

    /** Runs [test] with the offering side here and the answering one on the computer, and then the other way round; the tests connect the offering one first */
    private fun bothWays(test: suspend (TinyWebRtc) -> Unit) = runBlocking {
        for (isFirstHere in listOf(true, false)) {
            val number = AtomicInteger()
            val pages: () -> ScriptPage = { if ((number.getAndIncrement() % 2 == 0) == isFirstHere) here.newPage() else ComputerPage() }
            try {
                test(PageWebRtc(true, pages))
            } catch (ex: Exception) {
                throw IllegalStateException(
                    "With the offer from ${if (isFirstHere) "Chrome ${webViewVersion()}" else "the computer"}: ${ex.message}",
                    ex,
                )
            }
        }
    }

    @Test
    fun carriesMessages() = bothWays { Loopback(it).carriesMessages() }

    @Test
    fun deliversALastMessage() = bothWays { Loopback(it).deliversALastMessage() }

    @Test
    fun sendsALot() = bothWays { Loopback(it).sendsALot() }

    @Test
    fun deliversEveryChannelOnClose() = bothWays { Loopback(it, canGetStuck = webViewVersion() < 80).deliversEveryChannelOnClose() }

    @Test
    fun channelsGoOnThroughNewOffers() = bothWays { RenegotiationTests(it, ::UdpNetwork).channelsGoOnThroughNewOffers() }

    @Test
    fun bothSidesOfferAtOnce() = bothWays { RenegotiationTests(it, ::UdpNetwork).bothSidesOfferAtOnce() }

    @Test
    fun channelsOfBothSidesStayApart() = bothWays { UpstreamChannelTests(it).channelsOfBothSidesStayApart() }

    @Test
    fun theOtherSideGetsTheConfiguration() = bothWays { UpstreamChannelTests(it).theOtherSideGetsTheConfiguration() }

    @Test
    fun announcedChannelsGetOtherIds() = bothWays { UpstreamNegotiatedTests(it).announcedChannelsGetOtherIds() }

    /**
     * A call with sound, pictures and a channel, each both ways: it goes on through a new offer of either side and an ICE restart, and the side that answered
     * closes it, right after a last message
     */
    @Test
    fun carriesACall() = bothWays { webRtc ->
        val config = PeerConfig(audio = AudioConfig(sound = true), video = VideoConfig(pictures = true))
        webRtc.connected(offeringConfig = config, answeringConfig = config) { offering, answering ->
            coroutineScope {
                val sending =
                    listOf(offering to picture(320, 240), answering to picture(240, 320)).flatMap { (side, picture) ->
                        listOf(
                            launch { side.sendPictures { picture.also { delay(100.milliseconds) } } },
                            launch { side.sendSound(SAMPLE_RATE) { TONE } },
                        )
                    }
                suspend fun checkAll(after: String) {
                    for ((side, width) in listOf(offering to 240, answering to 320)) {
                        val name = if (side === offering) "The offering side" else "The answering side"
                        within("$name's video $after", 30.seconds) {
                            side.remoteVideo.first { it != null }!!.size.first { it?.width == width }
                        }
                        val before = side.stats().bytesReceived ?: 0
                        within("$name's sound $after", 30.seconds) {
                            while ((side.stats().audio?.level ?: 0.0) <
                                0.05
                            ) {
                                delay(100.milliseconds)
                            }
                        }
                        // sound alone has some 4 KB a second, and pictures without anything new in them hardly any
                        within("$name's packets $after", 30.seconds) {
                            while ((side.stats().bytesReceived ?: 0) <
                                before + 10_000
                            ) {
                                delay(100.milliseconds)
                            }
                        }
                    }
                    answering.checkConnected(offering)
                }
                checkAll("at first")
                answering.restartIce()
                answering.acceptAnswer(offering.acceptOffer(within("an offer") { answering.createOffer() }))
                checkAll("after an ICE restart")
                offering.acceptAnswer(answering.acceptOffer(within("an offer") { offering.createOffer() }))
                checkAll("after another offer")
                sending.forEach { it.cancelAndJoin() }
            }
            check(answering.send("bye")) { "Not sent" }
            answering.close()
            check(offering.channel.rest() == listOf("bye")) { "The last message is lost" }
            check(offering.failure == null) { "Closing is not a failure: ${offering.failure}" }
        }
    }

    /** A picture of this size, as an app would send it */
    private fun picture(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }.compress(Bitmap.CompressFormat.JPEG, 80, it)
    }.toByteArray()

    private companion object {
        /** How many samples of sound there are in a second */
        const val SAMPLE_RATE = 48_000

        /** A tenth of a second of sound at 1000 Hz */
        val TONE = ShortArray(SAMPLE_RATE / 10) { (sin(2 * PI * 1_000 * it / SAMPLE_RATE) * 12_000).toInt().toShort() }
    }
}
