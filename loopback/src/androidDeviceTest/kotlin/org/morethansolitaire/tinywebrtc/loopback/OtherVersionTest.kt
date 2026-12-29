package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
        assumeTrue("The tests with this web view on both sides cover a recent one", webViewVersion() < 100)
        for (isFirstHere in listOf(true, false)) {
            val number = AtomicInteger()
            val pages: () -> ScriptPage = { if ((number.getAndIncrement() % 2 == 0) == isFirstHere) here.newPage() else ComputerPage() }
            try {
                test(PageWebRtc(isSupported = true, newPage = pages))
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
    fun deliversEveryChannelOnClose() {
        // the app is told that something may be lost, but this test wants all of it
        assumeNotChrome91("can stall for good when several channels are busy, and then closing loses what waits")
        bothWays { Loopback(it, canGetStuck = webViewVersion() < 80).deliversEveryChannelOnClose() }
    }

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

    /**
     * What a page sends right before it closes its channel arrives, all of it. This library waits a little before it closes, and others don't: then web views
     * from Chrome 115 to 143 say that it closed a few ms before they hand over the last messages. Web views before Chrome 144 may never say that it closed.
     */
    @Test
    fun getsWhatComesWithTheClose() = runBlocking {
        // without what the library does about it, one round in four lost something in Chrome 124
        val rounds = closedByThePage(times = 15, answers = false)
        check(rounds.none { it.isLost }) { "${rounds.count { it.isLost }} of 15 rounds lost something: ${rounds.filter { it.isLost }}" }
        if (webViewVersion() >= 144) check(rounds.all { it.isOver }) { "${rounds.count { !it.isOver }} of 15 never closed" }
        println("The channel never closed in ${rounds.count { !it.isOver }} of 15 rounds")
    }

    /**
     * A page that closes its channel once this side has answered closes it for this side too, in every web view, as the README says. A second after everything is
     * out isn't always enough: in Chrome 124, 1 of 907 never closed.
     */
    @Test
    fun hearsOfACloseAfterItsAnswer() = runBlocking {
        val rounds = closedByThePage(times = 8, answers = true)
        check(rounds.none { it.isLost } && rounds.all { it.isOver }) { "Not all is well: $rounds" }
    }

    /** A line of the other side ends, also the first one, which old web views only take if all lines have one way from the start, and the call goes on */
    @Test
    fun linesOfTheOtherSideCanEnd() = runBlocking {
        assumeWebView(74, "doesn't tell when the others go on another way")
        // Chrome 74 only notices after some 15 s that a page of today's Chrome closed, also without a line that ended
        val upstream = UpstreamMediaTests(here, isOld = webViewVersion() < 80, leavesQuietly = webViewVersion() < 80)
        for (test in listOf(upstream::theFirstLineCanEnd, upstream::mediaEndsAndComesBack, upstream::theChannelsLineCanEnd)) {
            println("Next is ${test.name}")
            inComputerPage { test(it) }
        }
    }

    /** What came of a connection whose page closed the channel: how many messages, whether this side heard of the close, and what the page sees */
    private class Round(private val got: Int, val isOver: Boolean, private val there: String) {
        /** Whether messages are missing */
        val isLost = got != BLOCKS + 1

        override fun toString() = "$got of ${BLOCKS + 1}, ${if (isOver) "closed" else "open"}, there $there"
    }

    /** Has a page send a lot and close its channel at once, or if this side [answers] once that's there; [times] times, each on a connection of its own */
    private suspend fun closedByThePage(times: Int, answers: Boolean): List<Round> = inComputerPage { page ->
        page.run(CLOSING_PAGE)
        List(times) {
            val peer = here.connect()
            try {
                page.run("answer(${inPage(within("the offer") { peer.createOffer() })}, $answers); ''")
                peer.acceptAnswer(page.next("sdp"))
                val got = MutableStateFlow(0)
                coroutineScope {
                    val collecting = launch { peer.incoming.collect { if (++got.value == BLOCKS + 1 && answers) peer.send("got it") } }
                    withTimeoutOrNull(15.seconds) { while (got.value < BLOCKS + 1 && collecting.isActive) delay(20.milliseconds) }
                    // it says so soon or never
                    val isOver = withTimeoutOrNull(3.seconds) { collecting.join() } != null
                    collecting.cancel()
                    Round(got.value, isOver, page.run("[pc.connectionState, theirs && theirs.readyState, sent].join(' ')"))
                }
            } finally {
                peer.close()
            }
        }
    }

    /** A picture of this size, as an app would send it */
    private fun picture(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }.compress(Bitmap.CompressFormat.JPEG, 80, it)
    }.toByteArray()

    private companion object {
        /** How many messages the page sends before its last one */
        const val BLOCKS = 50

        /** A page that answers an offer, and once its channel is open sends some and closes it, at once or, if it waits, when an answer comes */
        val CLOSING_PAGE =
            """
            var pc, theirs, sent = 0, sdp = '', errors = [];
            function answer(offer, waits, tries = 3) {
              if (pc) pc.close();
              sdp = '';
              theirs = null;
              sent = 0;
              const it = pc = new RTCPeerConnection();
              it.ondatachannel = (e) => {
                const c = theirs = e.channel;
                if (waits) c.onmessage = () => c.close();
                const send = () => { for (let i = 0; i < $BLOCKS; i++) c.send(new ArrayBuffer(16000)); c.send('the end'); sent = ${BLOCKS + 1}; if (!waits) c.close(); };
                if (c.readyState === 'open') send(); else c.onopen = send;
              };
              const ready = () => { if (it.iceGatheringState === 'complete') sdp = it.localDescription.sdp; };
              it.onicegatheringstatechange = ready;
              it.setRemoteDescription({ type: 'offer', sdp: offer }).then(() => it.createAnswer()).then((own) => it.setLocalDescription(own)).then(ready)
                // Chrome 159 refuses its own answer once in some thousand times ("Fingerprint provided but no identity available"); another connection does it
                .catch((e) => { if (tries > 1) answer(offer, waits, tries - 1); else errors.push(String(e)); });
            }
            ''
            """.trimIndent()

        /** How many samples of sound there are in a second */
        const val SAMPLE_RATE = 48_000

        /** A tenth of a second of sound at 1000 Hz */
        val TONE = ShortArray(SAMPLE_RATE / 10) { (sin(2 * PI * 1_000 * it / SAMPLE_RATE) * 12_000).toInt().toShort() }
    }
}
