package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Tests of [PagePeerConnection], with the test posting as the page's script does */
@OptIn(ExperimentalCoroutinesApi::class)
class PagePeerConnectionTest {
    /** A page whose script is the test */
    private class FakePage : ScriptPage {
        /** What [load] was given; null before */
        var listener: ScriptPageListener? = null

        /** What [load] was given; empty before */
        var html = ""

        /** What [load] was given; null before */
        var setup: PageSetup? = null

        /** Each script run, in order */
        val scripts = mutableListOf<String>()

        /** The delay of each [close], in ms */
        val closed = mutableListOf<Long>()

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.html = html
            this.setup = setup
            this.listener = listener
        }

        /** Why the app can't use a device, or null if it can */
        var refusal: String? = null

        override fun refusal(device: Device): String? = refusal

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) {
            closed += afterMs
        }

        /** Posts what the script would, about [channel] if it's about one */
        fun posts(type: String, value: String = "", channel: Int = PeerPage.MAIN) = listener!!.onPosted("$type $channel\n$value")

        /** Posts what the script would when the other side opened the channel it calls [channel] */
        fun arrives(channel: Int, label: String, protocol: String = "", options: String = "true\n\n") =
            posts("channel", "$options\n${label.length}\n$label$protocol", channel)
    }

    /** The page under [peer] */
    private val page = FakePage()

    /** The connection under test */
    private val peer = PagePeerConnection(page, PeerConfig())

    /** Starts [block] at once, up to where it waits; its failure is only thrown when awaited */
    private fun <T> CoroutineScope.start(block: suspend () -> T) = async(start = CoroutineStart.UNDISPATCHED) { runCatching { block() } }

    /** Has [peer] offer, and opens it if [open] */
    private suspend fun CoroutineScope.offered(open: Boolean = true) {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        page.posts("gathered")
        assertEquals("offer", offer.await().getOrThrow())
        if (open) page.posts("open", "1000")
    }

    @Test
    fun thePageShipsWithoutComments() {
        val page = PeerPage.html(PeerConfig(audio = AudioConfig(), video = VideoConfig()), "start()")
        val scripts =
            listOf("function tell(type, value, key) {", "function playVoice(track) {", "function openCamera(constraints) {", "start()")
        assertEquals(scripts, page.lines().filter { it in scripts })
        assertEquals(emptyList(), page.lines().filter { it.trim().startsWith("//") || it.startsWith(" ") })
        assertFalse(Regex("[$][A-Z]") in page, "A constant isn't filled in")
    }

    @Test
    fun aPageOnlyHasTheScriptsItNeeds() {
        fun has(config: PeerConfig) = PeerPage.html(config, "").let { ("playVoice" in it) to ("openCamera" in it) }
        assertEquals(false to false, has(PeerConfig()))
        assertFalse("Transceiver(" in PeerPage.html(PeerConfig(), ""))
        assertEquals(true to false, has(PeerConfig(audio = AudioConfig(microphone = true))))
        assertEquals(false to true, has(PeerConfig(video = VideoConfig(camera = true))))
    }

    @Test
    fun onlyIosHasWhatItsEncoderNeeds() {
        fun has(audio: AudioConfig? = null, video: VideoConfig?): Pair<Int, Int> {
            val config = PeerConfig(audio = audio, video = video)
            assertFalse("unleveled" in PeerPage.html(config, ""))
            val page = PeerPage.html(config, "start()", more = PeerPage.forWebKit(config))
            assertContains(page, "\nstart()\n")
            // each once, as a page can't have it twice
            val levels = Regex("const h264Level = (\\d+);\nconst unleveled").findAll(page).map { it.groupValues[1].toInt() }
            return page.split("function watchPictures").size - 1 to levels.sum()
        }
        assertEquals(0 to 0, has(AudioConfig(microphone = true), null))
        assertEquals(0 to 0, has(video = VideoConfig()))
        assertEquals(1 to 40, has(video = VideoConfig(camera = true)))
        assertEquals(1 to 51, has(video = VideoConfig(pictures = true)))
        assertEquals(1 to 51, has(video = VideoConfig(camera = true, pictures = true, codecs = listOf(VideoCodec.VP9))))
        assertEquals(1 to 40, has(AudioConfig(microphone = true, codecs = listOf(AudioCodec.OPUS)), VideoConfig(camera = true)))
    }

    @Test
    fun theOfferHasTheCandidatesFoundMeanwhile() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        assertFalse(offer.isCompleted)
        page.posts("sdp", "v=0\r\na=candidate\r\n")
        page.posts("gathered")
        assertEquals("v=0\r\na=candidate\r\n", offer.await().getOrThrow())
        assertEquals(0, currentTime)
    }

    @Test
    fun theOfferDoesNotWaitForeverForCandidates() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer a=candidate:1")
        page.posts("described")
        assertEquals("offer a=candidate:1", offer.await().getOrThrow())
        assertEquals(2_000, currentTime)
    }

    @Test
    fun theOfferWaitsForAFirstCandidate() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        delay(10_000)
        assertFalse(offer.isCompleted)
        page.posts("sdp", "offer a=candidate:1")
        assertEquals("offer a=candidate:1", offer.await().getOrThrow())
    }

    @Test
    fun aWebViewThatFindsNoAddressFailsTheConnection() = runTest {
        for (offers in listOf(true, false)) {
            val page = FakePage()
            val peer = PagePeerConnection(page, PeerConfig())
            val from = currentTime
            val description = start { if (offers) peer.createOffer() else peer.acceptOffer("offer") }
            page.posts("sdp", "v=0")
            page.posts("described")
            val failure = description.await().exceptionOrNull() as PeerConnectionException
            assertEquals(62_000, currentTime - from)
            assertTrue("no address" in failure.message!!, failure.message)
            assertEquals(PeerConnectionState.CLOSED, peer.state.value)
            assertEquals(failure, peer.failure)
        }
    }

    @Test
    fun aWebViewThatNeverAnswersFailsTheConnectionAlsoWhenTrickling() = runTest {
        for (trickle in listOf(true, false)) {
            val page = FakePage()
            val peer = PagePeerConnection(page, PeerConfig(trickle = trickle))
            val failure = start { peer.createOffer() }.await().exceptionOrNull() as PeerConnectionException
            assertTrue("no offer or answer" in failure.message!!, failure.message)
            assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        }
    }

    @Test
    fun aLaterOfferWaitsForTheNetworkAsLongAsItTakes() = runTest {
        offered()
        page.posts("link", "disconnected")
        val offer = start { peer.createOffer() }
        page.posts("sdp", "v=0", channel = 1)
        page.posts("described", channel = 1)
        delay(600_000)
        assertFalse(offer.isCompleted)
        page.posts("sdp", "v=0 a=candidate:1", channel = 1)
        assertEquals("v=0 a=candidate:1", offer.await().getOrThrow())
        assertNull(peer.failure)
    }

    @Test
    fun anOfferWithNoCandidatesToFindIsStillMade() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        delay(10_000)
        page.posts("gathered")
        assertEquals("offer", offer.await().getOrThrow())
    }

    @Test
    fun closingEndsTheSearchForCandidates() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        peer.close()
        assertIs<PeerConnectionException>(offer.await().exceptionOrNull())
    }

    @Test
    fun anAnswerIsMadeForTheOffer() = runTest {
        val answer = start { peer.acceptOffer("v=0\r\n</script>") }
        // the other side's text can't end the page's script
        assertContains(page.html, """, "v=0\u000d\u000a\u003c/script>", [])""")
        assertEquals(1, Regex("</script>").findAll(page.html).count())
        page.posts("sdp", "answer")
        page.posts("described")
        page.posts("gathered")
        assertEquals("answer", answer.await().getOrThrow())
    }

    @Test
    fun thePageGetsTheConfiguration() = runTest {
        val config =
            PeerConfig(
                iceServers = listOf(IceServer("stun:a"), IceServer(listOf("turn:b", "turns:c"), "me", "\"secret\"")),
                channel = ChannelConfig(label = "chat", ordered = false, maxRetransmits = 3, protocol = "v1"),
            )
        start { PagePeerConnection(page, config).createOffer() }.also {
            assertContains(
                page.html,
                """offer({ iceServers: [{ urls: ["stun:a"] }, """ +
                    """{ urls: ["turn:b", "turns:c"], username: "me", credential: "\"secret\"" }], iceTransportPolicy: "all" }, """ +
                    """"chat", { ordered: false, maxRetransmits: 3, protocol: "v1" }, "a=tiny-webrtc-ids:-\u000d\u000a", [])""",
            )
            page.listener!!.onGone("done")
            it.await()
        }
    }

    @Test
    fun onlyTurnServersAreUsedIfTheAppSaysSo() = runTest {
        val config = PeerConfig(iceServers = listOf(IceServer("turn:a")), iceTransportPolicy = IceTransportPolicy.RELAY)
        val offer = start { PagePeerConnection(page, config).createOffer() }
        assertContains(page.html, """offer({ iceServers: [{ urls: ["turn:a"] }], iceTransportPolicy: "relay" }, "data", """)
        page.posts("sdp", "offer")
        page.posts("described")
        page.posts("sdp", "offer a=candidate:1")
        page.posts("gathered")
        assertEquals("offer a=candidate:1", offer.await().getOrThrow())
    }

    @Test
    fun withoutATurnServerThatWorksItFails() = runTest {
        for (offers in listOf(true, false)) {
            val peer = PagePeerConnection(page, PeerConfig(iceTransportPolicy = IceTransportPolicy.RELAY))
            val step = start { if (offers) peer.createOffer() else peer.acceptOffer("offer") }
            page.posts("sdp", "sdp")
            page.posts("described")
            // a server can take long to answer
            delay(10_000)
            assertFalse(step.isCompleted)
            page.posts("gathered")
            assertContains(assertIs<PeerConnectionException>(step.await().exceptionOrNull()).message!!, "TURN")
            assertEquals(PeerConnectionState.CLOSED, peer.state.value)
            assertNotNull(peer.failure)
        }
    }

    @Test
    fun anIceRestartWithoutATurnServerLeavesTheConnection() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(iceTransportPolicy = IceTransportPolicy.RELAY))
        val first = start { peer.createOffer() }
        described(0, "offer a=candidate:1")
        page.posts("open", "1000")
        first.await().getOrThrow()
        val offer = start { peer.createOffer() }
        described(1, "offer 2")
        assertEquals("offer 2", offer.await().getOrThrow())
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
    }

    @Test
    fun aChannelHasOneLimitAtMost() {
        assertFailsWith<IllegalArgumentException> { ChannelConfig(maxRetransmits = 1, maxPacketLifeTimeMs = 1) }
        assertFailsWith<IllegalArgumentException> { ChannelConfig(maxRetransmits = 65_536) }
        assertFailsWith<IllegalArgumentException> { ChannelConfig(maxPacketLifeTimeMs = -1) }
    }

    @Test
    fun aFailedStartThrowsAndClosesIt() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("failed", "no network")
        assertEquals("no network", assertIs<PeerConnectionException>(offer.await().exceptionOrNull()).message)
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertEquals("no network", peer.failure?.message)
        assertEquals(listOf(500L), page.closed)
        assertFailsWith<PeerConnectionException> { peer.acceptAnswer("answer") }
    }

    @Test
    fun aWebViewThatGoesAwayEndsIt() = runTest {
        offered()
        val answer = start { peer.acceptAnswer("answer") }
        page.listener!!.onGone("crashed")
        assertIs<PeerConnectionException>(answer.await().exceptionOrNull())
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertEquals("crashed", peer.failure?.message)
    }

    @Test
    fun closingEndsAnOfferUnderWay() = runTest {
        val offer = start { peer.createOffer() }
        peer.close()
        assertIs<PeerConnectionException>(offer.await().exceptionOrNull())
        assertNull(peer.failure)
    }

    @Test
    fun aBadAnswerCanBeFollowedByAGoodOne() = runTest {
        offered(open = false)
        val bad = start { peer.acceptAnswer("bad") }
        page.posts("rejected", "not an SDP", channel = 1)
        assertEquals("not an SDP", assertIs<PeerConnectionException>(bad.await().exceptionOrNull()).message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        val good = start { peer.acceptAnswer("good") }
        page.posts("accepted", channel = 2)
        good.await().getOrThrow()
        assertEquals(listOf("""accept(1, "bad")""", """accept(2, "good")"""), page.scripts)
    }

    @Test
    fun followsTheConnection() = runTest {
        offered(open = false)
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.posts("open", "1000")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        page.posts("link", "disconnected")
        assertEquals(PeerConnectionState.INTERRUPTED, peer.state.value)
        assertFalse(peer.send("lost"))
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        page.posts("link", "failed")
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNotNull(peer.failure)
    }

    @Test
    fun sendsTextThatCannotRunAsAScript() = runTest {
        offered(open = false)
        assertFalse(peer.send("too early"))
        page.posts("open", "1000")
        assertTrue(peer.send("\"</script>');alert(1)//\\\n\u2028é😀"))
        assertEquals(
            """send(0, "\"\u003c/script>');alert(1)//\\\u000a\u2028é\ud83d\ude00", 34)""",
            page.scripts.single(),
        )
    }

    @Test
    fun sendsBytes() = runTest {
        offered()
        assertTrue(peer.send(byteArrayOf(0, -1, 127)))
        assertEquals("""send(0, decode("AP9/"), 3)""", page.scripts.single())
    }

    @Test
    fun refusesAMessageTheOtherSideCannotTake() = runTest {
        offered()
        assertEquals(1000, peer.maxMessageSize)
        assertTrue(peer.send(ByteArray(1000)))
        assertFailsWith<IllegalArgumentException> { peer.send(ByteArray(1001)) }
        // two bytes each in UTF-8
        assertFailsWith<IllegalArgumentException> { peer.send("é".repeat(501)) }
        assertEquals(1, page.scripts.size)
    }

    @Test
    fun keepsEveryMessageUntilItIsCollected() = runTest {
        offered()
        repeat(1_000) { page.posts("text", "line 1\nline 2 of $it") }
        page.posts("bytes", Base64.encode(byteArrayOf(0, -1)))
        page.posts("text")
        page.posts("closed")
        // it ends, as the connection did
        val messages = peer.incoming.toList()
        assertEquals(List(1_000) { "line 1\nline 2 of $it" }, messages.take(1_000).map { assertIs<Message.Text>(it).text })
        assertContentEquals(byteArrayOf(0, -1), assertIs<Message.Binary>(messages[1_000]).bytes)
        assertEquals("", assertIs<Message.Text>(messages[1_001]).text)
        assertEquals(1_002, messages.size)
    }

    @Test
    fun tellsHowMuchIsWaitingToGoOut() = runTest {
        offered()
        peer.send(ByteArray(600))
        peer.send(ByteArray(400))
        assertEquals(1_000, peer.bufferedAmount.value)
        page.posts("sent", "700")
        assertEquals(300, peer.bufferedAmount.value)
        page.posts("sent", "1000")
        assertEquals(0, peer.bufferedAmount.value)
        peer.send("four")
        assertEquals(4, peer.bufferedAmount.value)
        peer.close()
        assertEquals(0, peer.bufferedAmount.value)
    }

    @Test
    fun refusesToSendMoreThanCanWait() = runTest {
        offered(open = false)
        page.posts("open", "Infinity")
        assertEquals(Long.MAX_VALUE, peer.maxMessageSize)
        repeat(16) { assertTrue(peer.send(ByteArray(1024 * 1024))) }
        assertFalse(peer.send("x"))
        assertEquals(16, page.scripts.size)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        page.posts("sent", "1")
        assertTrue(peer.send("x"))
    }

    // the next two are from web-platform-tests (loopback/licenses/web-platform-tests.md), as UpstreamTests in :loopback is

    /** RTCDataChannel-bufferedAmount.html: "bufferedAmount should increase by byte length for each message sent" */
    @Test
    fun bufferedAmountCountsTheBytesOfText() = runTest {
        offered()
        assertEquals(0, peer.bufferedAmount.value)
        peer.send("")
        assertEquals(0, peer.bufferedAmount.value)
        peer.send("hello".encodeToByteArray())
        assertEquals(5, peer.bufferedAmount.value)
        peer.send("世界你好")
        assertEquals(5 + 12, peer.bufferedAmount.value)
        peer.send("hello")
        assertEquals(5 + 12 + 5, peer.bufferedAmount.value)
    }

    /** RTCPeerConnection-createDataChannel.html: "createDataChannel with too long label should throw TypeError", and protocol */
    @Test
    fun aLabelAndAProtocolHaveAMaximum() {
        ChannelConfig(label = "l".repeat(65_535), protocol = "p".repeat(65_535))
        assertFailsWith<IllegalArgumentException> { ChannelConfig(label = "l".repeat(65_536)) }
        assertFailsWith<IllegalArgumentException> { ChannelConfig(label = "\u00b5".repeat(32_768)) }
        assertFailsWith<IllegalArgumentException> { ChannelConfig(protocol = "p".repeat(65_536)) }
        assertFailsWith<IllegalArgumentException> { ChannelConfig(protocol = "\u00b6".repeat(32_768)) }
    }

    @Test
    fun closingFreesThePageOnce() = runTest {
        offered()
        peer.close()
        peer.close()
        page.posts("closed")
        assertEquals(listOf(PeerPage.CLOSE), page.scripts)
        assertEquals(listOf(30_000L), page.closed)
        // a slow network gets all the time it needs
        page.posts("sent", "1")
        page.posts("sending")
        assertEquals(listOf(30_000L, 30_000L, 30_000L), page.closed)
        // everything that waited is out
        page.posts("shut")
        assertEquals(0, page.closed.last())
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNull(peer.failure)
        assertFalse(peer.send("too late"))
    }

    @Test
    fun aChannelOpensBeforeOrAfterConnecting() = runTest {
        val before = peer.openChannel(ChannelConfig(label = "\"</script>", ordered = false, maxPacketLifeTimeMs = 5, protocol = "v1"))
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        // the page would lose it before that
        assertEquals(emptyList(), page.scripts)
        page.posts("described")
        val after = peer.openChannel(ChannelConfig(label = "after"))
        assertEquals(
            listOf(
                """openChannel(1, "\"\u003c/script>", { ordered: false, maxPacketLifeTime: 5, protocol: "v1" })""",
                """openChannel(2, "after", { ordered: true, protocol: "" })""",
            ),
            page.scripts,
        )
        page.posts("gathered")
        offer.await().getOrThrow()
        assertFalse(before.send("too early"))
        page.posts("open", "1000", channel = 1)
        assertEquals(PeerConnectionState.OPEN, before.state.value)
        // the connection waits for its main channel
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        assertEquals(PeerConnectionState.CONNECTING, after.state.value)
        assertTrue(before.send("hi"))
        assertEquals("""send(1, "hi", 2)""", page.scripts.last())
        assertEquals("after", after.config.label)
    }

    @Test
    fun aChannelClosedBeforeThePageIsReadyStillClosesThere() = runTest {
        peer.openChannel(ChannelConfig(label = "early")).close()
        offered()
        assertEquals(listOf("""openChannel(1, "early", { ordered: true, protocol: "" })""", "closeChannel(1)"), page.scripts)
    }

    @Test
    fun channelsKeepTheirOwnMessagesAndCounts() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("open", "1000", channel = 1)
        page.posts("text", "main")
        page.posts("text", "other", channel = 1)
        assertTrue(other.send(ByteArray(600)))
        assertEquals(600, other.bufferedAmount.value)
        assertEquals(0, peer.bufferedAmount.value)
        page.posts("sent", "500", channel = 1)
        assertEquals(100, other.bufferedAmount.value)
        assertFailsWith<IllegalArgumentException> { other.send(ByteArray(1001)) }
        page.posts("closed", channel = 1)
        assertEquals(0, other.bufferedAmount.value)
        assertFalse(other.send("too late"))
        assertEquals(listOf("other"), other.incoming.toList().map { assertIs<Message.Text>(it).text })
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertEquals("main", assertIs<Message.Text>(peer.incoming.first()).text)
        assertTrue(page.closed.isEmpty())
    }

    /** The texts in [channel] until it ends */
    private suspend fun textsOf(channel: DataChannel): List<String> = channel.incoming.toList().map { assertIs<Message.Text>(it).text }

    @Test
    fun messagesThatComeAfterTheEndArrive() = runTest {
        offered()
        page.posts("text", "in time")
        page.posts("closing")
        // the app hears of it as early as ever
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertEquals(PeerConnectionState.CLOSED, peer.channel.state.value)
        assertFalse(peer.send("too late"))
        // for everything else, it's as closed as ever
        assertUnknown(peer.stats())
        assertEquals(PeerConnectionState.CLOSED, peer.openChannel(ChannelConfig(label = "new")).state.value)
        assertTrue("shut()" in page.scripts)
        page.posts("text", "late")
        page.posts("closed")
        page.posts("shut")
        assertEquals(listOf("in time", "late"), textsOf(peer.channel))
        assertNull(peer.failure)
        assertEquals(listOf(30_000L, 0L), page.closed)
    }

    @Test
    fun whoeverWaitsForTheLastMessagesIsToldIfThePageGoes() = runTest {
        offered()
        page.posts("closing")
        page.posts("text", "late")
        page.listener!!.onGone("The WebView crashed")
        assertEquals(listOf("late"), textsOf(peer.channel))
        assertEquals("The WebView crashed", peer.channel.failure?.message)
    }

    @Test
    fun closingEndsTheWaitForTheLastMessages() = runTest {
        offered()
        page.posts("closing")
        peer.close()
        page.posts("shut")
        assertEquals(emptyList(), textsOf(peer.channel))
    }

    @Test
    fun theLastMessagesOfEachChannelArrive() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("open", "1000", channel = 1)
        page.posts("closing")
        assertEquals(PeerConnectionState.CLOSED, peer.channel.state.value)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertTrue(other.send("still open"))
        page.posts("closing", channel = 1)
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        page.posts("closed")
        page.posts("text", "late", channel = 1)
        page.posts("closed", channel = 1)
        assertEquals(listOf("late"), textsOf(other))
    }

    @Test
    fun aChannelThatOpensAfterTheLastOneClosedEndsToo() = runTest {
        offered()
        page.posts("closing")
        page.arrives(-1, label = "late")
        page.posts("open", "1000", channel = -1)
        page.posts("closed")
        assertEquals(emptyList(), peer.incomingChannels.toList())
    }

    @Test
    fun theOtherSidesChannelsWaitWithTheirMessages() = runTest {
        offered()
        page.arrives(-1, label = "line 1\nline 2", protocol = "v\n1", options = "false\n3\n")
        page.arrives(-2, label = "", options = "true\n\n0")
        page.posts("open", "1000", channel = -1)
        page.posts("text", "first", channel = -1)
        page.posts("text", "second", channel = -1)
        // it closed before the page could say it's open
        page.posts("text", "bye", channel = -2)
        page.posts("closed", channel = -2)
        page.posts("closed")
        page.posts("closed", channel = -1)

        val (first, second) = peer.incomingChannels.toList()
        assertEquals("line 1\nline 2", first.config.label)
        assertEquals("v\n1", first.config.protocol)
        assertFalse(first.config.ordered)
        assertEquals(3, first.config.maxRetransmits)
        assertNull(first.config.maxPacketLifeTimeMs)
        assertEquals(listOf("first", "second"), first.incoming.toList().map { assertIs<Message.Text>(it).text })
        assertEquals("", second.config.label)
        assertTrue(second.config.ordered)
        assertEquals(0, second.config.maxPacketLifeTimeMs)
        assertEquals(listOf("bye"), second.incoming.toList().map { assertIs<Message.Text>(it).text })
    }

    @Test
    fun theOtherSidesChannelIsOpenWhenItComes() = runTest {
        offered()
        val arriving = start { peer.incomingChannels.first() }
        page.arrives(-1, label = "files")
        assertFalse(arriving.isCompleted)
        page.posts("open", "1000", channel = -1)
        val channel = arriving.await().getOrThrow()
        assertEquals(PeerConnectionState.OPEN, channel.state.value)
        assertTrue(channel.send("hi"))
        assertEquals("""send(-1, "hi", 2)""", page.scripts.last())
    }

    @Test
    fun theAnsweringSideLearnsWhatItsMainChannelIs() = runTest {
        val answer = start { peer.acceptOffer("offer") }
        page.posts("described")
        page.arrives(-1, label = "quicker")
        page.posts("open", "1000", channel = -1)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.arrives(PeerPage.MAIN, label = "main", protocol = "v1")
        page.posts("open", "1000")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertEquals("main", peer.channel.config.label)
        assertEquals("v1", peer.channel.config.protocol)
        peer.close()
        assertEquals(listOf("quicker"), peer.incomingChannels.toList().map { it.config.label })
        answer.cancel()
    }

    @Test
    fun aMainChannelClosedBeforeItArrivesIsClosedThen() = runTest {
        val other = peer.openChannel(ChannelConfig(label = "other"))
        peer.channel.close()
        val answer = start { peer.acceptOffer("offer") }
        page.posts("described")
        page.posts("open", "1000", channel = 1)
        // the main channel won't open any more, and the other one works
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertTrue(other.send("hi"))
        page.arrives(PeerPage.MAIN, label = "main")
        assertEquals("closeChannel(0)", page.scripts.last())
        page.posts("open", "1000")
        assertEquals(PeerConnectionState.CLOSED, peer.channel.state.value)
        page.posts("closed")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        answer.cancel()
    }

    @Test
    fun theConnectionClosesWithItsLastChannel() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("open", "1000", channel = 1)
        page.posts("closed")
        assertEquals(PeerConnectionState.CLOSED, peer.channel.state.value)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertFalse(peer.send("too late"))
        assertTrue(other.send("still works"))
        other.close()
        assertEquals(PeerConnectionState.CLOSED, other.state.value)
        assertEquals("closeChannel(1)", page.scripts.last())
        // what was sent still has to go out
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertTrue(page.closed.isEmpty())
        page.posts("closed", channel = 1)
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNull(peer.failure)
        assertEquals(PeerPage.closeWithin(500), page.scripts.last())
    }

    @Test
    fun closingAChannelTwiceDoesNothing() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("open", "1000", channel = 1)
        other.close()
        other.close()
        page.posts("closed", channel = 1)
        assertEquals(1, page.scripts.count { it == "closeChannel(1)" })
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
    }

    @Test
    fun aChannelThatFailsLeavesTheOthers() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("refused", "no more ids", channel = 1)
        assertEquals(PeerConnectionState.CLOSED, other.state.value)
        assertEquals("no more ids", other.failure?.message)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertNull(peer.failure)
        // as the only one, it takes the connection with it
        page.posts("refused", "can't send")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertEquals("can't send", peer.failure?.message)
    }

    @Test
    fun channelsFollowTheLink() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        val late = peer.openChannel(ChannelConfig(label = "late"))
        page.posts("open", "1000", channel = 1)
        page.posts("link", "disconnected")
        assertEquals(PeerConnectionState.INTERRUPTED, other.state.value)
        assertFalse(other.send("lost"))
        page.posts("open", "1000", channel = 2)
        assertEquals(PeerConnectionState.INTERRUPTED, late.state.value)
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.OPEN, other.state.value)
        assertEquals(PeerConnectionState.OPEN, late.state.value)
    }

    @Test
    fun theEndOfTheConnectionEndsEveryChannel() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("link", "failed")
        for (channel in listOf(peer.channel, other, peer.openChannel(ChannelConfig(label = "too late")))) {
            assertEquals(PeerConnectionState.CLOSED, channel.state.value)
            assertEquals(peer.failure, assertNotNull(channel.failure))
            assertTrue(channel.incoming.toList().isEmpty())
        }
        assertTrue(peer.incomingChannels.toList().isEmpty())
        assertEquals(listOf("""openChannel(1, "other", { ordered: true, protocol: "" })""", PeerPage.closeWithin(500)), page.scripts)
    }

    @Test
    fun aChannelThatCannotBeEndsTheConnection() = runTest {
        offered()
        page.arrives(-1, label = "\uFFFD".repeat(30_000))
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNotNull(peer.failure)
    }

    @Test
    fun aFailureLeavesNothingToWaitFor() = runTest {
        offered()
        page.posts("link", "failed")
        page.posts("sending")
        assertEquals(listOf(PeerPage.closeWithin(500)), page.scripts)
        // a busy page may take seconds until it runs that, but it isn't kept for longer than it needs
        assertEquals(listOf(30_000L), page.closed)
        page.posts("shut")
        assertEquals(listOf(30_000L, 0L), page.closed)
    }

    @Test
    fun aPageWhoseProcessIsGoneIsFreedSoon() = runTest {
        offered()
        page.listener!!.onGone("The page crashed")
        assertEquals("The page crashed", peer.failure?.message)
        assertEquals(500, page.closed.last())
    }

    /** Or the web view could lock up, and with it the pages of all other connections */
    @Test
    fun aPageThatWaitsForStatsStaysAlsoAfterAFailure() = runTest {
        offered()
        page.posts("link", "failed")
        page.posts("asking")
        assertEquals(listOf(30_000L, 30_000L), page.closed)
        page.posts("shut")
        assertEquals(0, page.closed.last())
    }

    @Test
    fun anyChannelThatStillSendsKeepsThePage() = runTest {
        offered()
        peer.openChannel(ChannelConfig(label = "slow"))
        page.posts("open", "1000", channel = 1)
        // before the end, there's no time to extend
        page.posts("sent", "1", channel = 1)
        assertTrue(page.closed.isEmpty())
        peer.close()
        page.posts("closed")
        page.posts("sent", "2", channel = 1)
        assertEquals(listOf(30_000L, 30_000L), page.closed)
    }

    @Test
    fun withoutATurnServerThatWorksATricklingSideFailsToo() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(iceTransportPolicy = IceTransportPolicy.RELAY, trickle = true))
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        assertEquals("offer", offer.await().getOrThrow())
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.posts("candidate", "0\nufrag\n0\n")
        page.posts("gathered")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertContains(assertNotNull(peer.failure).message!!, "TURN")
        // it ends, with only the news that there are no more
        assertEquals(listOf(""), peer.candidates.toList().map { it.candidate })
    }

    @Test
    fun aTricklingSideWithATurnServerGoesOn() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(iceTransportPolicy = IceTransportPolicy.RELAY, trickle = true))
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        page.posts("described")
        offer.await().getOrThrow()
        page.posts("sdp", "offer a=candidate:1")
        page.posts("candidate", "0\nufrag\n0\ncandidate:1")
        page.posts("gathered")
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        assertNull(peer.failure)
    }

    @Test
    fun channelsWithAnIdAreInTheFirstOffer() = runTest {
        val main = ChannelConfig(label = "main", id = 7)
        val peer = PagePeerConnection(page, PeerConfig(channel = main))
        val late = peer.openChannel(ChannelConfig(label = "\"</script>", id = 65_534, ordered = false))
        peer.openChannel(ChannelConfig(label = "announced"))
        peer.openChannel(ChannelConfig(label = "other", id = 0))
        val offer = start { peer.createOffer() }
        assertContains(
            page.html,
            """"main", { ordered: true, protocol: "", negotiated: true, id: 7 }, "a=tiny-webrtc-ids:7 0 65534\u000d\u000a", """ +
                """[[1, "\"\u003c/script>", { ordered: false, protocol: "", negotiated: true, id: 65534 }], """ +
                """[3, "other", { ordered: true, protocol: "", negotiated: true, id: 0 }]])""",
        )
        page.posts("sdp", "offer a=candidate:1")
        page.posts("described")
        // only the announced one is opened after that
        assertEquals(listOf("""openChannel(2, "announced", { ordered: true, protocol: "" })"""), page.scripts)
        page.posts("open", "1000", channel = 1)
        assertEquals(PeerConnectionState.OPEN, late.state.value)
        assertEquals(65_534, late.config.id)
        offer.cancel()
    }

    @Test
    fun channelsWithAnIdAreInTheFirstAnswer() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(channel = ChannelConfig(label = "main", id = 7)))
        val answer = start { peer.acceptOffer("an offer of something else") }
        assertContains(
            page.html,
            """, "an offer of something else", [[0, "main", { ordered: true, protocol: "", negotiated: true, id: 7 }]])""",
        )
        page.posts("described")
        page.arrives(-1, label = "announced")
        page.posts("open", "1000", channel = -1)
        page.posts("open", "1000")
        assertEquals("main", peer.channel.config.label)
        assertEquals("announced", peer.incomingChannels.first().config.label)
        answer.cancel()
    }

    @Test
    fun anOfferWithOtherIdsIsRefusedUntilTheyAreOpen() = runTest {
        val offer = "v=0\r\na=tiny-webrtc-main-is-first\r\na=tiny-webrtc-ids:- 2 10\r\n"
        peer.openChannel(ChannelConfig(id = 10))
        val message = assertFailsWith<PeerConnectionException> { peer.acceptOffer(offer) }.message!!
        assertContains(message, "\"- 2 10\" there and \"- 10\" here")
        assertEquals("", page.html)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        peer.openChannel(ChannelConfig(id = 2))
        val answer = start { peer.acceptOffer(offer) }
        page.posts("sdp", "answer a=candidate:1")
        page.posts("described")
        page.posts("gathered")
        assertEquals("answer a=candidate:1", answer.await().getOrThrow())
        // later offers don't count for that, as what's open can't change
        val again = start { peer.acceptOffer("v=0\r\na=tiny-webrtc-ids:9\r\n") }
        assertFalse(again.isCompleted)
        again.cancel()
    }

    @Test
    fun anOfferOfAVersionWithoutIdsHasNone() = runTest {
        val offer = "v=0\r\na=tiny-webrtc-main-is-first\r\n"
        val other = PagePeerConnection(page, PeerConfig())
        other.openChannel(ChannelConfig(id = 3))
        assertFailsWith<PeerConnectionException> { other.acceptOffer(offer) }
        assertEquals("", page.html)
        val answer = start { peer.acceptOffer(offer) }
        assertContains(page.html, "a=tiny-webrtc-main-is-first")
        answer.cancel()
    }

    @Test
    fun everythingIsClosedOnceAnOfferFails() = runTest {
        val channel = peer.openChannel(ChannelConfig(id = 65_534))
        var seen: List<Any?> = emptyList()
        // resumes at once where it's told, as another thread can
        val offer = async(Dispatchers.Unconfined) {
            runCatching { peer.createOffer() }
            seen = listOf(peer.state.value, peer.channel.state.value, channel.state.value, channel.failure?.message)
        }
        page.posts("failed", "No such id")
        offer.await()
        assertEquals(listOf(PeerConnectionState.CLOSED, PeerConnectionState.CLOSED, PeerConnectionState.CLOSED, "No such id"), seen)
    }

    @Test
    fun aChannelThatIsRefusedLeavesNothingBehind() = runTest {
        offered()
        assertFailsWith<IllegalStateException> { peer.openChannel(ChannelConfig(id = 1)) }
        // the main one is still the last
        page.posts("closed")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
    }

    @Test
    fun theMainChannelHasAnIdOnBothSidesOrNeither() = runTest {
        assertFailsWith<PeerConnectionException> { peer.acceptOffer("v=0\r\na=tiny-webrtc-ids:0\r\n") }
        val other = PagePeerConnection(page, PeerConfig(channel = ChannelConfig(id = 0)))
        assertFailsWith<PeerConnectionException> { other.acceptOffer("v=0\r\na=tiny-webrtc-ids:- 0\r\n") }
        assertEquals("", page.html)
    }

    @Test
    fun anAnnouncedChannelHasALimitForBothTexts() = runTest {
        offered()
        val longest = ChannelConfig(label = "l".repeat(65_000), protocol = "p".repeat(524))
        peer.openChannel(longest)
        PeerConfig(channel = longest)
        val before = page.scripts.size
        // the second has two bytes in each letter
        for (long in listOf(
            ChannelConfig(label = "l".repeat(65_000), protocol = "p".repeat(525)),
            ChannelConfig(label = "é".repeat(32_763)),
        )) {
            assertFailsWith<IllegalArgumentException> { peer.openChannel(long) }
            assertFailsWith<IllegalArgumentException> { PeerConfig(channel = long) }
        }
        assertEquals(before, page.scripts.size)
        // those the other side doesn't hear of can have more, and so can its own
        val agreed = ChannelConfig(label = "l".repeat(65_535), protocol = "p".repeat(65_535), id = 1)
        PagePeerConnection(
            page,
            PeerConfig(channel = agreed),
        ).openChannel(ChannelConfig(label = "l".repeat(65_535), protocol = "p", id = 2))
        page.arrives(-1, label = "l".repeat(65_535), protocol = "p".repeat(65_535))
        page.posts("open", "1000", channel = -1)
        assertEquals(65_535, peer.incomingChannels.first().config.protocol.length)
    }

    // the next two are from web-platform-tests too

    /** RTCPeerConnection-createDataChannel.html: "createDataChannel with id -1 should throw TypeError", 65535 and 65536 */
    @Test
    fun anIdHasARange() {
        for (id in listOf(-1, 65_535, 65_536)) assertFailsWith<IllegalArgumentException> { ChannelConfig(id = id) }
        for (id in listOf(0, 1, 65_534)) assertEquals(id, ChannelConfig(id = id).id)
    }

    /** RTCPeerConnection-createDataChannel.html: "Reusing a data channel id that is in use should throw OperationError" */
    @Test
    fun anIdIsUsedOnce() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(channel = ChannelConfig(id = 41)))
        peer.openChannel(ChannelConfig(label = "channel-1", id = 42))
        peer.openChannel(ChannelConfig(label = "channel-2", id = 43)).close()
        for (id in 41..43) assertFailsWith<IllegalArgumentException> { peer.openChannel(ChannelConfig(label = "channel-3", id = id)) }
        peer.openChannel(ChannelConfig(label = "channel-4", id = 44))
    }

    @Test
    fun aChannelWithAnIdCannotBeTooLate() = runTest {
        offered()
        assertFailsWith<IllegalStateException> { peer.openChannel(ChannelConfig(id = 1)) }
        assertTrue(page.scripts.isEmpty())
        // the other side or the network can close the connection at any time, so that's no mistake of the app
        page.posts("link", "failed")
        assertEquals(PeerConnectionState.CLOSED, peer.openChannel(ChannelConfig(id = 1)).state.value)
    }

    /** Fails unless nothing is known in [stats] */
    private fun assertUnknown(stats: ConnectionStats) {
        assertEquals(listOf(null, null, null, null), listOf(stats.route, stats.roundTripTime, stats.bytesSent, stats.bytesReceived))
        assertTrue(stats.channels.isEmpty())
    }

    @Test
    fun tellsHowTheConnectionIsDoing() = runTest {
        offered()
        val other = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("open", "1000", channel = 1)
        val stats = start { peer.stats() }
        assertEquals("stats(1)", page.scripts.last())
        // the last one isn't there any more
        page.posts("stats", "host\nhost\n0.025\n5000000000\n600\n0 10 20\n1 30 0\n-1 1 1", channel = 1)
        with(stats.await().getOrThrow()) {
            assertEquals(Route.DIRECT, route)
            assertEquals(25.milliseconds, roundTripTime)
            assertEquals(5_000_000_000, bytesSent)
            assertEquals(600, bytesReceived)
            assertEquals(setOf(peer.channel, other), channels.keys)
            assertEquals(10, channels[peer.channel]?.bytesSent)
            assertEquals(20, channels[peer.channel]?.bytesReceived)
            assertEquals(30, channels[other]?.bytesSent)
            assertEquals(0, channels[other]?.bytesReceived)
        }
    }

    @Test
    fun statsHaveOnlyTheChannelsThatAreOpenForTheApp() = runTest {
        offered()
        val closed = peer.openChannel(ChannelConfig(label = "closed"))
        page.posts("open", "1000", channel = 1)
        peer.openChannel(ChannelConfig(label = "not open yet"))
        val stats = start { peer.stats() }
        // the page still has it, as what was sent in it has to go out
        closed.close()
        page.posts("link", "disconnected")
        page.posts("stats", "\n\n\n\n\n0 1 1\n1 1 1\n2 1 1", channel = 1)
        assertEquals(setOf(peer.channel), stats.await().getOrThrow().channels.keys)
    }

    @Test
    fun onlyAConnectionThatWantsAudioGetsAnyOfIt() = runTest {
        offered()
        assertFalse(page.setup!!.plays)
        assertFalse("wants = {" in page.html.substringAfterLast("function "))

        val listening = FakePage()
        val listener = PagePeerConnection(listening, PeerConfig(audio = AudioConfig()))
        val offer = start { listener.createOffer() }
        assertTrue(listening.setup!!.plays)
        // it opens nothing, so it needs no address
        assertNull(listening.setup!!.address)
        assertTrue("wants = { audio: { most: 1, sends: false } }; offer(" in listening.html)
        listener.close()
        assertTrue(offer.await().isFailure)
    }

    @Test
    fun refusesAnOfferWithFarTooManyLines() = runTest {
        val many = "v=0\n" + "m=audio 9 X 0\n".repeat(101)
        // before there's a page, and as a later offer
        repeat(2) { round ->
            assertFailsWith<PeerConnectionException> { peer.acceptOffer(many) }
            assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
            if (round == 0) offered(open = false)
        }
        assertFalse(page.scripts.any { "answerAgain" in it })
    }

    /** A connection with this [config] whose page made its offer; its link isn't up yet */
    private suspend fun CoroutineScope.calling(config: PeerConfig): Pair<FakePage, PagePeerConnection> {
        val page = FakePage()
        val peer = PagePeerConnection(page, config)
        val offer = start { peer.createOffer() }
        page.posts("sdp", "v=0 a=candidate:1")
        page.posts("described")
        page.posts("gathered")
        offer.await().getOrThrow()
        return page to peer
    }

    @Test
    fun theStateFollowsTheLinkIfTheOtherSideTakesNoChannels() = runTest {
        val (page, peer) = calling(PeerConfig(audio = AudioConfig()))
        page.posts("data", "false")
        // the web view closes what the other side turned down
        page.posts("closed")
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertFalse(peer.send("hello"))
        page.posts("link", "disconnected")
        assertEquals(PeerConnectionState.INTERRUPTED, peer.state.value)
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        val refused = peer.openChannel(ChannelConfig(label = "other"))
        page.posts("refused", "None", channel = 1)
        assertEquals("None", refused.failure?.message)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        page.posts("link", "closed")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNull(peer.failure)
    }

    @Test
    fun theStateFollowsTheChannelsIfThereAreAny() = runTest {
        val (page, peer) = calling(PeerConfig(audio = AudioConfig()))
        page.posts("data", "true")
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.posts("open", "1000")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        // what was sent last may still be on its way out of the page
        page.posts("link", "closed")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        page.posts("closed")
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
    }

    @Test
    fun aConnectionWithoutAMainChannelNeverWaitsForOne() = runTest {
        val (page, peer) = calling(PeerConfig(channel = null, video = VideoConfig()))
        assertTrue("null, null, " in page.html)
        page.posts("data", "true")
        page.posts("link", "connected")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertEquals(PeerConnectionState.CONNECTING, peer.channel.state.value)
        // one the other side opens can be used, and doesn't decide
        page.arrives(0, "theirs")
        page.posts("open", "1000")
        assertEquals("theirs", peer.channel.config.label)
        assertTrue(peer.send("hello"))
        page.posts("closed")
        assertEquals(PeerConnectionState.CLOSED, peer.channel.state.value)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertFailsWith<IllegalArgumentException> { PeerConfig(channel = null) }
    }

    @Test
    fun theVolumeCanBeSetAtAnyTime() = runTest {
        for (audio in listOf(AudioConfig(), null)) {
            val page = FakePage()
            val peer = PagePeerConnection(page, PeerConfig(audio = audio))
            peer.volume = 0.5
            assertTrue(page.scripts.isEmpty())
            val offer = start { peer.createOffer() }
            page.posts("sdp", "v=0 a=candidate:1")
            page.posts("described")
            page.posts("gathered")
            offer.await().getOrThrow()
            peer.volume = 0.0
            // a page without audio has nothing to set it for
            assertEquals(if (audio == null) emptyList() else listOf("setVolume(0.5)", "setVolume(0.0)"), page.scripts)
            for (wrong in listOf(-0.1, 1.1, Double.NaN)) assertFailsWith<IllegalArgumentException> { peer.volume = wrong }
            assertEquals(0.0, peer.volume)
        }
    }

    /** Runs [block] with a connection that can send the microphone and has made its offer */
    private fun talking(block: suspend TestScope.(FakePage, PagePeerConnection) -> Unit) = runTest {
        val page = FakePage()
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig(microphone = true)))
        val offer = start { peer.createOffer() }
        page.posts("sdp", "v=0 a=candidate:1")
        page.posts("described")
        page.posts("gathered")
        offer.await().getOrThrow()
        block(page, peer)
        peer.close()
    }

    @Test
    fun theMicrophoneIsOnOnceThePageSendsIt() = talking { page, peer ->
        assertTrue(page.setup!!.microphone && !page.setup!!.camera)
        assertEquals("https://tiny-webrtc.invalid/", page.setup!!.address)
        assertTrue("wants = { audio: { most: 1, sends: true } }; offer(" in page.html)

        val started = start { peer.startMicrophone() }
        assertEquals("startMicrophone(1, true)", page.scripts.last())
        assertFalse(started.isCompleted)
        page.posts("microphone", "ON")
        page.posts("accepted", channel = 1)
        started.await().getOrThrow()
        assertEquals(MicrophoneState.ON, peer.microphone.value)
        page.posts("microphone", "SILENCED")
        assertEquals(MicrophoneState.SILENCED, peer.microphone.value)
        peer.stopMicrophone()
        assertEquals("stopMicrophone()", page.scripts.last())
    }

    @Test
    fun aMicrophoneThatCantBeUsedLeavesTheConnection() = talking { page, peer ->
        page.refusal = "No permission"
        val asked = page.scripts.size
        assertEquals("No permission", assertFailsWith<PeerConnectionException> { peer.startMicrophone() }.message)
        assertEquals(asked, page.scripts.size)

        page.refusal = null
        val refused = start { peer.startMicrophone(echoCancellation = false) }
        assertEquals("startMicrophone(1, false)", page.scripts.last())
        page.posts("rejected", "NotAllowedError", channel = 1)
        assertEquals("NotAllowedError", refused.await().exceptionOrNull()!!.message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
    }

    @Test
    fun aMicrophoneNobodyWaitsForIsStopped() = talking { page, peer ->
        val waiting = launch { peer.startMicrophone() }
        runCurrent()
        waiting.cancelAndJoin()
        assertEquals("stopMicrophone()", page.scripts.last())
    }

    @Test
    fun closingTurnsTheMicrophoneOff() = talking { page, peer ->
        page.posts("microphone", "ON")
        val started = start { peer.startMicrophone() }
        peer.close()
        assertEquals(MicrophoneState.OFF, peer.microphone.value)
        assertTrue(started.await().exceptionOrNull() is PeerConnectionException)
        page.posts("microphone", "ON")
        assertEquals(MicrophoneState.OFF, peer.microphone.value)
    }

    @Test
    fun theMicrophoneTakesAConnectionThatAskedForIt() = runTest {
        peer.stopMicrophone()
        assertTrue(page.scripts.isEmpty())
        offered()
        assertFailsWith<IllegalStateException> { peer.startMicrophone() }
        val early = PagePeerConnection(FakePage(), PeerConfig(audio = AudioConfig(microphone = true)))
        assertFailsWith<IllegalStateException> { early.startMicrophone() }
    }

    @Test
    fun whatTheWebViewLeavesOutIsUnknown() = runTest {
        offered()
        for ((number, answer) in listOf("", "\n\n\n\n", "host\n\n\n\n\n0  5").withIndex()) {
            val stats = start { peer.stats() }
            page.posts("stats", answer, channel = number + 1)
            assertUnknown(stats.await().getOrThrow())
        }
    }

    @Test
    fun tellsTheKindOfRoute() {
        val routes =
            listOf(
                Triple("host", "host", Route.DIRECT),
                Triple("host", "prflx", Route.DIRECT),
                Triple("host", "srflx", Route.THROUGH_NAT),
                Triple("srflx", "host", Route.THROUGH_NAT),
                // what iOS says about a connection within one device
                Triple("prflx", "host", Route.DIRECT),
                Triple("prflx", "prflx", Route.DIRECT),
                Triple("srflx", "prflx", Route.THROUGH_NAT),
                Triple("relay", "prflx", Route.RELAYED),
                Triple("host", "relay", Route.RELAYED),
            )
        for ((local, remote, route) in routes) {
            assertEquals(route, PeerPage.stats("$local\n$remote\n\n\n", emptyMap(), null).route, "$local to $remote")
        }
    }

    @Test
    fun eachQuestionGetsItsOwnAnswer() = runTest {
        offered()
        val first = start { peer.stats() }
        val second = start { peer.stats() }
        page.posts("stats", "\n\n\n2\n", channel = 2)
        page.posts("stats", "\n\n\n1\n", channel = 1)
        assertEquals(1, first.await().getOrThrow().bytesSent)
        assertEquals(2, second.await().getOrThrow().bytesSent)
    }

    @Test
    fun nothingIsKnownBeforeConnectingOrAfterClosing() = runTest {
        assertUnknown(peer.stats())
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer")
        assertUnknown(peer.stats())
        page.posts("described")
        page.posts("gathered")
        offer.await().getOrThrow()
        peer.close()
        assertUnknown(peer.stats())
        assertEquals(listOf(PeerPage.CLOSE), page.scripts)
        assertEquals(0, currentTime)
    }

    @Test
    fun statsNeverHang() = runTest {
        offered()
        // as when the system paused the page
        assertUnknown(peer.stats())
        assertEquals(10_000, currentTime)
        // an answer that comes too late, or to nothing, changes nothing
        page.posts("stats", "host\nhost\n\n\n", channel = 1)

        val stats = List(2) { start { peer.stats() } }
        page.listener!!.onGone("crashed")
        stats.forEach { assertUnknown(it.await().getOrThrow()) }
        assertEquals(10_000, currentTime)
    }

    @Test
    fun theOtherSideClosingFreesThePage() = runTest {
        offered()
        page.posts("closed")
        assertEquals(listOf(PeerPage.closeWithin(500)), page.scripts)
        page.posts("shut")
        assertEquals(0, page.closed.last())
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNull(peer.failure)
    }

    /** Posts what the script would when step [number] made [sdp], with every candidate in it */
    private fun described(number: Int, sdp: String) {
        page.posts("sdp", sdp, channel = number)
        page.posts("described", channel = number)
        page.posts("gathered", channel = number)
    }

    @Test
    fun anOpenConnectionMakesAndTakesNewOffers() = runTest {
        offered()
        val offer = start { peer.createOffer() }
        assertEquals("offerAgain(1)", page.scripts.last())
        // the first offer isn't this one's
        page.posts("sdp", "offer a=candidate:1")
        page.posts("gathered")
        assertFalse(offer.isCompleted)
        described(1, "offer 2")
        assertEquals("offer 2", offer.await().getOrThrow())

        val answer = start { peer.acceptOffer("</script>") }
        assertEquals("""answerAgain(2, "\u003c/script>")""", page.scripts.last())
        described(2, "answer")
        assertEquals("answer", answer.await().getOrThrow())
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertTrue(peer.send("still here"))
    }

    @Test
    fun aRefusedOfferLeavesTheConnection() = runTest {
        offered()
        val answer = start { peer.acceptOffer("bad") }
        page.posts("rejected", "not an SDP", channel = 1)
        assertEquals("not an SDP", assertIs<PeerConnectionException>(answer.await().exceptionOrNull()).message)
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertNull(peer.failure)
        // and what's next isn't held up
        val offer = start { peer.createOffer() }
        described(2, "offer 2")
        assertEquals("offer 2", offer.await().getOrThrow())
    }

    @Test
    fun anOfferThatIsTakenBackIsMadeAgainAfterTheAnswer() = runTest {
        offered()
        val offer = start { peer.createOffer() }
        page.posts("sdp", "offer 2 a=candidate:1", channel = 1)
        page.posts("described", channel = 1)
        delay(1)
        val answer = start { peer.acceptOffer("offer") }
        page.posts("undone", channel = 1)
        page.posts("sdp", "answer a=candidate:1", channel = 2)
        page.posts("described", channel = 2)
        delay(1_000)
        // the answer still looks for candidates, and mustn't be overtaken
        assertFalse(offer.isCompleted)
        assertEquals("""answerAgain(2, "offer")""", page.scripts.last())
        assertEquals("answer a=candidate:1", answer.await().getOrThrow())
        delay(1)
        assertEquals("offerAgain(3)", page.scripts.last())
        described(3, "offer 3")
        assertEquals("offer 3", offer.await().getOrThrow())
    }

    @Test
    fun anAnswerWaitsUntilThePageMadeAnOffer() = runTest {
        offered()
        val offer = start { peer.createOffer() }
        val answer = start { peer.acceptOffer("offer") }
        // the page would have two at once otherwise, and forget the first
        assertEquals("offerAgain(1)", page.scripts.last())
        page.posts("described", channel = 1)
        delay(1)
        assertEquals("""answerAgain(2, "offer")""", page.scripts.last())
        page.posts("undone", channel = 1)
        described(2, "answer")
        assertEquals("answer", answer.await().getOrThrow())
        delay(1)
        described(3, "offer 3")
        assertEquals("offer 3", offer.await().getOrThrow())
    }

    @Test
    fun offersComeWhenTheyAreNeeded() = runTest {
        offered()
        peer.restartIce()
        assertEquals(PeerPage.RESTART, page.scripts.last())
        // it's enough to know once
        repeat(3) { page.posts("needed") }
        val offer = start { peer.offers.first() }
        described(1, "offer 2")
        assertEquals("offer 2", offer.await().getOrThrow())

        val rest = start { peer.offers.toList() }
        assertEquals("offerAgain(1)", page.scripts.last())
        page.posts("needed")
        delay(1)
        assertEquals("offerAgain(2)", page.scripts.last())
        described(2, "offer 3")
        // needed again before it's sent
        page.posts("needed")
        delay(1)
        described(3, "offer 4")
        delay(1)
        page.posts("needed")
        delay(1)
        // closing ends it, also in the middle of an offer
        peer.close()
        assertEquals(listOf("offer 3", "offer 4"), rest.await().getOrThrow())
    }

    @Test
    fun anOfferThatTheOtherSidesMadeNeedlessIsNotMade() = runTest {
        offered()
        page.posts("needed")
        val answer = start { peer.acceptOffer("offer") }
        described(1, "answer")
        answer.await().getOrThrow()
        val offer = start { peer.offers.first() }
        delay(1)
        assertEquals("""answerAgain(1, "offer")""", page.scripts.last())
        // the page says so if it's still needed
        page.posts("needed")
        delay(1)
        described(2, "offer 2")
        assertEquals("offer 2", offer.await().getOrThrow())
    }

    @Test
    fun iceCannotRestartBeforeItStarted() = runTest {
        peer.restartIce()
        offered()
        assertEquals(emptyList(), page.scripts)
    }

    @Test
    fun theEndEndsEveryStep() = runTest {
        offered()
        val steps =
            listOf<suspend () -> Unit>({
                peer.createOffer()
            }, { peer.acceptOffer("offer") }, { peer.acceptAnswer("answer") }).map { start(it) }
        page.listener!!.onGone("crashed")
        steps.forEach { assertEquals("crashed", assertIs<PeerConnectionException>(it.await().exceptionOrNull()).message) }
        assertFailsWith<PeerConnectionException> { peer.createOffer() }
        assertFailsWith<PeerConnectionException> { peer.acceptOffer("offer") }
        assertEquals(emptyList(), peer.offers.toList())
    }

    @Test
    fun thePageKnowsHowLongAnIceRestartCanTake() = runTest {
        for ((timeout, script) in listOf(
            1.milliseconds to "\npatience = 1; offer(",
            90.seconds to "\npatience = 90; offer(",
            0.seconds to "\noffer(",
        )) {
            val page = FakePage()
            val peer = PagePeerConnection(page, PeerConfig(restartTimeout = timeout))
            val offer = start { peer.createOffer() }
            assertContains(page.html, script)
            peer.close()
            offer.await()
        }
    }

    /** A connection on [page] that hands over its candidates as they're found */
    private fun trickling() = PagePeerConnection(page, PeerConfig(trickle = true))

    @Test
    fun aTricklingOfferDoesNotWaitForCandidates() = runTest {
        val trickling = trickling()
        val offer = start { trickling.createOffer() }
        page.posts("sdp", "offer")
        assertFalse(offer.isCompleted)
        page.posts("described")
        assertEquals("offer", offer.await().getOrThrow())
        assertEquals(0, currentTime)
    }

    @Test
    fun aTricklingAnswerDoesNotWaitForCandidates() = runTest {
        val trickling = trickling()
        val answer = start { trickling.acceptOffer("offer") }
        page.posts("sdp", "answer")
        page.posts("described")
        assertEquals("answer", answer.await().getOrThrow())
        assertEquals(0, currentTime)
    }

    @Test
    fun candidatesWaitUntilTheyAreCollected() = runTest {
        val trickling = trickling()
        val offer = start { trickling.createOffer() }
        page.posts("candidate", "0\nabcd\ndata\ncandidate:1 1 udp 1 a.local 9 typ host")
        page.posts("sdp", "offer")
        page.posts("described")
        offer.await().getOrThrow()
        page.posts("candidate", "\n\n0\ncandidate:2")
        page.posts("candidate", "1\n\n\ncandidate:3")
        page.posts("candidate", "0\nabcd\ndata\n")
        trickling.close()
        val (first, second, third, last) = trickling.candidates.toList()
        assertEquals("candidate:1 1 udp 1 a.local 9 typ host", first.candidate)
        assertEquals(listOf<Any?>("data", 0, "abcd"), listOf(first.sdpMid, first.sdpMLineIndex, first.usernameFragment))
        assertEquals("candidate:2", second.candidate)
        assertEquals(listOf<Any?>("0", null, null), listOf(second.sdpMid, second.sdpMLineIndex, second.usernameFragment))
        assertEquals("candidate:3", third.candidate)
        assertEquals(listOf<Any?>(null, 1, null), listOf(third.sdpMid, third.sdpMLineIndex, third.usernameFragment))
        assertEquals("", last.candidate)
        assertEquals(listOf<Any?>("data", 0, "abcd"), listOf(last.sdpMid, last.sdpMLineIndex, last.usernameFragment))
    }

    @Test
    fun aSideThatDoesNotTrickleHandsOverNoCandidates() = runTest {
        val offer = start { peer.createOffer() }
        page.posts("candidate", "0\nabcd\ndata\ncandidate:1")
        page.posts("sdp", "offer")
        page.posts("described")
        page.posts("gathered")
        offer.await().getOrThrow()
        peer.close()
        assertTrue(peer.candidates.toList().isEmpty())
    }

    @Test
    fun candidatesFromBeforeTheOfferWaitForIt() = runTest {
        val early = peer.addCandidate(IceCandidate("candidate:1", sdpMid = "0"))
        val answer = start { peer.acceptOffer("offer") }
        assertEquals(emptyList(), page.scripts)
        page.posts("sdp", "answer")
        page.posts("described")
        assertEquals(listOf("""addCandidate(1, { candidate: "candidate:1", sdpMid: "0" })"""), page.scripts)
        assertFalse(early.isCompleted)
        page.posts("added", "1\n")
        early.await()
        page.posts("gathered")
        answer.await().getOrThrow()
    }

    @Test
    fun aCandidateCannotRunAsAScript() = runTest {
        offered(open = false)
        peer.addCandidate(IceCandidate("\"</script>", sdpMid = "\\\n", sdpMLineIndex = 65_535, usernameFragment = "\"+alert(1)"))
        peer.addCandidate(IceCandidate(""))
        assertEquals(
            listOf(
                """addCandidate(1, { candidate: "\"\u003c/script>", sdpMid: "\\\u000a", sdpMLineIndex: 65535, """ +
                    """usernameFragment: "\"+alert(1)" })""",
                """addCandidate(2, { candidate: "" })""",
            ),
            page.scripts,
        )
    }

    @Test
    fun aRefusedCandidateLeavesTheConnection() = runTest {
        offered(open = false)
        val bad = peer.addCandidate(IceCandidate("bad", sdpMid = "0"))
        val good = peer.addCandidate(IceCandidate("candidate:1", sdpMid = "0"))
        page.posts("added", "2\n")
        good.await()
        assertFalse(bad.isCompleted)
        page.posts("added", "1\nOperationError: no\ngood")
        assertEquals("OperationError: no\ngood", assertFailsWith<PeerConnectionException> { bad.await() }.message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        page.posts("open", "1000")
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertNull(peer.failure)
    }

    @Test
    fun aCandidateForAPartThereCannotBeIsRefused() = runTest {
        offered(open = false)
        // the page would take 65536 for 0
        for (index in listOf(-1, 65_536)) {
            assertFailsWith<PeerConnectionException> { peer.addCandidate(IceCandidate("candidate:1", sdpMLineIndex = index)).await() }
        }
        assertEquals(emptyList(), page.scripts)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
    }

    @Test
    fun theEndRefusesTheCandidatesThatWait() = runTest {
        val waiting = peer.addCandidate(IceCandidate("candidate:1", sdpMid = "0"))
        offered(open = false)
        page.posts("link", "failed")
        assertEquals(peer.failure?.message, assertFailsWith<PeerConnectionException> { waiting.await() }.message)
        // the page may still have an answer
        page.posts("added", "1\n")
        val scripts = page.scripts.toList()
        assertFailsWith<PeerConnectionException> { peer.addCandidate(IceCandidate("candidate:2", sdpMid = "0")).await() }
        assertEquals(scripts, page.scripts)
    }

    @Test
    fun onlyAnAppWithSoundHasAPageThatCanPlayIt() = runTest {
        for (audio in listOf(null, AudioConfig(), AudioConfig(microphone = true))) {
            assertFalse("playSound" in PeerPage.html(PeerConfig(audio = audio), ""))
        }
        val peer = sounding()
        assertContains(page.html, "playSound")
        assertContains(page.html, "content=\"default-src 'none'; script-src 'unsafe-inline'\">")
        assertContains(page.html, "wants = { audio: { most: 1, sends: true } }")
        // no permission of the app, and no address
        assertTrue(!page.setup!!.microphone && page.setup!!.address == null)
        for (rate in listOf(-1, 7_999, 96_001)) assertFailsWith<IllegalArgumentException> { peer.sendSound(rate) { ShortArray(1) } }
        assertFailsWith<IllegalStateException> {
            PagePeerConnection(page, PeerConfig(audio = AudioConfig(microphone = true))).sendSound { ShortArray(1) }
        }
        assertFailsWith<IllegalStateException> {
            PagePeerConnection(page, PeerConfig(audio = AudioConfig(sound = true))).sendSound { ShortArray(1) }
        }
    }

    @Test
    fun sendsSoundInPartsAndOnlyAsMuchAsThePageHasRoomFor() = runTest {
        val peer = sounding()
        val blocks = ArrayDeque(listOf(shortArrayOf(1, -2), ShortArray(0), ShortArray(10_000)))
        val sending = start { peer.sendSound(8_000) { blocks.removeFirstOrNull() ?: awaitCancellation() } }
        testScheduler.advanceUntilIdle()
        fun sizes() = page.scripts.filter {
            it.startsWith("playSound")
        }.map { Base64.decode(it.substringAfter('\'').substringBefore('\'')).size }
        // the first one tells whether it can be played, and an empty one is waited for
        assertEquals("playSound(1, 1, 8000, 'AQD+/w==')", page.scripts.last())
        posts("accepted 1\n")
        testScheduler.advanceUntilIdle()
        assertEquals("playSound(2, 1, 8000, '')", page.scripts.last())
        posts("accepted 2\n")
        testScheduler.advanceUntilIdle()
        // the long one goes in parts of 0.1 s, and no more of them than the page has room for
        assertEquals(listOf(4, 0, 1600, 1600, 1600, 1600), sizes())
        posts("accepted 3\n")
        testScheduler.advanceUntilIdle()
        assertEquals(7, sizes().size)
        peer.close()
        assertTrue(sending.await().isSuccess)
    }

    @Test
    fun soundEndsWithWhatThePageSaysAndWithTheApp() = runTest {
        val peer = sounding()
        fun last() = Regex("playSound\\((\\d+), (\\d+), .*").matchEntire(
            page.scripts.last {
                it.startsWith("playSound")
            },
        )!!.groupValues.drop(1).map { it.toInt() }
        suspend fun sending() = start { peer.sendSound { ShortArray(4_800) } }.also { testScheduler.advanceUntilIdle() }
        val replaced = sending()
        posts("undone ${last()[1]}\n")
        assertTrue(replaced.await().isSuccess)
        assertEquals("stopSound(1)", page.scripts.last())
        val refused = sending()
        posts("rejected ${last()[1]}\nNo audio")
        assertEquals("No audio", assertIs<PeerConnectionException>(refused.await().exceptionOrNull()).message)
        val series = last()[1]
        // the app's own mistake
        val thrown = start { peer.sendSound { throw IllegalStateException("mine") } }
        assertEquals("mine", thrown.await().exceptionOrNull()?.message)
        // its source is gone, which isn't a failure
        val source = Channel<ShortArray>()
        val ended = start { peer.sendSound { source.receive() } }
        testScheduler.advanceUntilIdle()
        source.cancel()
        assertTrue(ended.await().isSuccess)
        val cancelled = sending()
        val now = last()[1]
        assertTrue(now > series)
        cancelled.cancelAndJoin()
        assertEquals("stopSound($now)", page.scripts.last())
        // and what gives nothing and never waits can be ended too
        val nothing = start { peer.sendSound { ShortArray(0) } }
        testScheduler.advanceUntilIdle()
        nothing.cancelAndJoin()
        assertTrue(page.scripts.last().startsWith("stopSound("))
    }

    /** A connection that can send the app's own sound, and has made its offer */
    private suspend fun CoroutineScope.sounding(): PeerConnection {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig(sound = true)))
        val offer = start { peer.createOffer() }
        listOf("sdp 0\na=candidate:", "described 0\n", "gathered 0\n").forEach(::posts)
        offer.await().getOrThrow()
        return peer
    }

    /** Posts [text] as the page's script does */
    private fun posts(text: String) = page.listener!!.onPosted(text)

    /** A connection with [config] whose page made an offer */
    private suspend fun CoroutineScope.offering(config: PeerConfig): PagePeerConnection {
        val peer = PagePeerConnection(page, config)
        val offer = start { peer.createOffer() }
        page.posts("sdp", "v=0 a=candidate:1")
        page.posts("described")
        page.posts("gathered")
        offer.await().getOrThrow()
        return peer
    }

    @Test
    fun onlyAConnectionThatLikesSomeCodecsHasTheScriptForIt() {
        fun page(audio: AudioConfig?, video: VideoConfig?) =
            PeerPage.html(PeerConfig(audio = audio, video = video), PeerPage.offer(PeerConfig(audio = audio, video = video), emptyMap()))
        val plain = page(AudioConfig(), VideoConfig())
        assertFalse("function askFor(" in plain || "codecs: [" in plain || "limit: " in plain)
        val video = page(null, VideoConfig(codecs = listOf(VideoCodec.H264, VideoCodec.VP9, VideoCodec.H264), maxBitrate = 500_000))
        assertContains(video, "wants = { video: { most: 1, sends: false, codecs: ['H264', 'VP9'], limit: 500000 } }; ")
        assertContains(video, "function askFor(")
        assertContains(
            page(AudioConfig(codecs = listOf(AudioCodec.PCMU)), null),
            "wants = { audio: { most: 1, sends: false, codecs: ['PCMU'] } }; ",
        )
        // each after all that it changes, and only where it's needed
        val scripts =
            listOf(
                "function prefer(",
                "function tune(",
                "function keepLimit(",
                "setups.video = ",
                "function askFor(",
                "function tellSupport(",
            )
        fun places(video: VideoConfig) = page(AudioConfig(), video).let { text -> scripts.map { text.indexOf(it) } }
        val all = places(VideoConfig(codecs = listOf(VideoCodec.VP8), maxBitrate = 10_000)).dropLast(1)
        assertEquals(all.sorted(), all)
        assertTrue(all.first() > 0)
        assertEquals(listOf(true, false, false, true, false, false), places(VideoConfig()).map { it >= 0 })
        assertContains(page(AudioConfig(sound = true), null), "function keepLimit(")
    }

    @OptIn(UnreviewedEncryption::class)
    @Test
    fun codecsThatCantBeEncryptedAndLimitsThatAreTooLowAreRefused() {
        for (config in listOf<() -> Any>(
            { AudioConfig(maxBitrate = 9_999) },
            { VideoConfig(maxBitrate = 0) },
            { PeerConfig(video = VideoConfig(codecs = listOf(VideoCodec.VP8, VideoCodec.AV1)), encryption = EncryptionConfig()) },
            { PeerConfig(audio = AudioConfig(codecs = listOf(AudioCodec.OPUS, AudioCodec.PCMU)), encryption = EncryptionConfig()) },
            { PeerConfig(video = VideoConfig(layers = listOf(VideoLayer("f"))), encryption = EncryptionConfig()) },
        )) {
            assertFailsWith<IllegalArgumentException> { config() }
        }
        val codecs = VideoConfig(codecs = VideoCodec.entries - VideoCodec.AV1, maxBitrate = 10_000)
        PeerConfig(audio = AudioConfig(codecs = listOf(AudioCodec.OPUS)), video = codecs, encryption = EncryptionConfig())
        PeerConfig(audio = AudioConfig(codecs = AudioCodec.entries), video = VideoConfig(codecs = VideoCodec.entries))
    }

    @Test
    fun aLimitCountsOnceThePageSaysSo() = runTest {
        val peer = offering(PeerConfig(audio = AudioConfig(), video = VideoConfig()))
        val video = start { peer.limitVideo(150_000) }
        assertEquals("limit(1, 'video', 150000)", page.scripts.last().lines().last())
        assertFalse(video.isCompleted)
        page.posts("accepted", channel = 1)
        video.await().getOrThrow()
        val audio = start { peer.limitAudio(null) }
        assertEquals("limit(2, 'audio', null)", page.scripts.last().lines().last())
        // a page without a limit doesn't have it yet
        assertFalse("function keepLimit(" in page.html)
        assertContains(page.scripts.last(), "function keepLimit(")
        page.posts("rejected", "InvalidStateError", channel = 2)
        assertEquals("InvalidStateError", assertIs<PeerConnectionException>(audio.await().exceptionOrNull()).message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        val scripts = page.scripts.size
        assertFailsWith<IllegalArgumentException> { peer.limitVideo(9_999) }
        assertEquals(scripts, page.scripts.size)
        val waiting = start { peer.limitVideo(null) }
        peer.close()
        assertIs<PeerConnectionException>(waiting.await().exceptionOrNull())
        assertFailsWith<PeerConnectionException> { peer.limitVideo(null) }
    }

    @Test
    fun aLimitFromBeforeTheOfferCountsWithIt() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(video = VideoConfig()))
        peer.limitVideo(150_000)
        assertFailsWith<IllegalStateException> { peer.limitAudio(150_000) }
        assertTrue(page.scripts.isEmpty())
        val offer = start { peer.createOffer() }
        page.posts("sdp", "v=0 a=candidate:1")
        page.posts("described")
        assertEquals(listOf("limit(0, 'video', 150000)"), page.scripts.map { it.lines().last() })
        page.posts("gathered")
        offer.await().getOrThrow()
    }

    @Test
    fun statsSayWhatThisSideSendsWith() = runTest {
        val peer = offering(PeerConfig(audio = AudioConfig(), video = VideoConfig()))
        for ((lines, expected) in listOf(
            "\ncodec VIDEO H264\ncodec AUDIO OPUS" to (VideoCodec.H264 to AudioCodec.OPUS),
            "\n0 10 20\naudio 1 0.5 true\ncodec VIDEO VP8" to (VideoCodec.VP8 to null),
            // one this library has no name for, and none yet
            "\ncodec VIDEO H265\ncodec AUDIO ISAC" to (null to null),
            "" to (null to null),
        )) {
            val asked = start { peer.stats() }
            page.posts("stats", "host\nhost\n\n\n$lines", channel = page.scripts.last().substringAfter('(').substringBefore(')').toInt())
            val stats = asked.await().getOrThrow()
            assertEquals(expected, stats.videoCodec to stats.audioCodec, lines)
        }
    }

    @Test
    fun whatThePageWarnsOfLeavesTheConnection() = runTest {
        val peer = offering(PeerConfig(video = VideoConfig()))
        repeat(2) { page.posts("warn", "H264\nNo picture comes out,\n100% of %@ and %s and %n") }
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
    }

    @Test
    fun tellsWhatTheWebViewCanDo() = runTest {
        val webRtc = PageWebRtc(isSupported = true) { page }
        val asked = start { webRtc.mediaSupport() }
        assertTrue(page.html.endsWith("tellSupport()\n</script>"))
        // an app that has the other scripts would have them twice
        assertFalse("RTCPeerConnection" in page.html)
        assertEquals(null, page.setup!!.address)
        page.posts("support", "VP8 RTX VP9 H264\nVP8 H265 AV1\nOPUS ISAC PCMU\ntrue")
        val support = asked.await().getOrThrow()
        assertEquals(setOf(VideoCodec.VP8, VideoCodec.VP9, VideoCodec.H264), support.sentVideo)
        assertEquals(setOf(VideoCodec.VP8, VideoCodec.AV1), support.receivedVideo)
        assertEquals(setOf(AudioCodec.OPUS, AudioCodec.PCMU), support.audio)
        assertTrue(support.layers)
        assertEquals(listOf(0L), page.closed)
    }

    @Test
    fun aWebViewThatCantSayWhatItCanDoIsAFailure() = runTest {
        val webRtc = PageWebRtc(isSupported = true) { page }
        val gone = start { webRtc.mediaSupport() }
        page.listener!!.onGone("There is no web view")
        assertEquals("There is no web view", assertIs<PeerConnectionException>(gone.await().exceptionOrNull()).message)
        val silent = start { webRtc.mediaSupport() }
        assertIs<PeerConnectionException>(silent.await().exceptionOrNull())
        assertEquals(10_000, currentTime)
        assertEquals(listOf(0L, 0L), page.closed)
    }

    @Test
    fun dialTonesReturnOnceTheyAreOverAndWaitForEachOther() = runTest {
        val peer = offering(PeerConfig(audio = AudioConfig(tones = true)))
        assertContains(page.html, "function sendTones(")
        val first = start { peer.sendTones("12,#") }
        assertEquals("sendTones(1, \"12,#\", 100, 70)", page.scripts.last())
        val second = start { peer.sendTones("a", duration = 40.milliseconds, gap = 30.milliseconds) }
        val scripts = page.scripts.size
        page.posts("accepted", channel = 1)
        first.await().getOrThrow()
        runCurrent()
        assertEquals(listOf("sendTones(2, \"a\", 40, 30)"), page.scripts.drop(scripts))
        page.posts("rejected", "The other side takes no dial tones", channel = 2)
        assertEquals("The other side takes no dial tones", assertIs<PeerConnectionException>(second.await().exceptionOrNull()).message)
        // giving up on one ends it, and makes room for the next
        val cancelled = launch { peer.sendTones("1") }
        runCurrent()
        val next = start { peer.sendTones("2") }
        cancelled.cancelAndJoin()
        runCurrent()
        assertEquals(listOf("sendTones(3, \"1\", 100, 70)", "endTones(3)", "sendTones(4, \"2\", 100, 70)"), page.scripts.takeLast(3))
        peer.close()
        assertIs<PeerConnectionException>(next.await().exceptionOrNull())
        assertFailsWith<PeerConnectionException> { peer.sendTones("2") }
    }

    @OptIn(UnreviewedEncryption::class)
    @Test
    fun dialTonesThatCantBeSentAreRefused() = runTest {
        val peer = offering(PeerConfig(audio = AudioConfig(tones = true)))
        val scripts = page.scripts.size
        for (tones in listOf("1 2", "E", "\"", "\u0661")) assertFailsWith<IllegalArgumentException> { peer.sendTones(tones) }
        for (duration in listOf(39.milliseconds, 6_001.milliseconds)) {
            assertFailsWith<IllegalArgumentException> {
                peer.sendTones("1", duration)
            }
        }
        for (gap in listOf(29.milliseconds, 6_001.milliseconds)) {
            assertFailsWith<IllegalArgumentException> {
                peer.sendTones("1", gap = gap)
            }
        }
        peer.sendTones("")
        assertEquals(scripts, page.scripts.size)
        assertFailsWith<IllegalStateException> {
            PagePeerConnection(FakePage(), PeerConfig(audio = AudioConfig(tones = true))).sendTones("1")
        }
        assertFailsWith<IllegalStateException> { offering(PeerConfig(audio = AudioConfig(sound = true))).sendTones("1") }
        // they'd go out readable
        assertFailsWith<IllegalArgumentException> { PeerConfig(audio = AudioConfig(tones = true), encryption = EncryptionConfig()) }
    }

    @Test
    fun otherServersCountOnceThePageHasThem() = runTest {
        val peer = offering(PeerConfig(iceServers = listOf(IceServer("stun:old.example"))))
        val changed = start { peer.setIceServers(listOf(IceServer("turn:new.example", "me", "a\"</script>")), IceTransportPolicy.RELAY) }
        val server = """{ urls: ["turn:new.example"], username: "me", credential: "a\"\u003c/script>" }"""
        val settings = """{ iceServers: [$server], iceTransportPolicy: "relay" }"""
        assertTrue(page.scripts.last().endsWith("\nsetServers(1, $settings)"), page.scripts.last())
        page.posts("accepted", channel = 1)
        changed.await().getOrThrow()
        // one that's refused leaves the ways as they are
        val refused = start { peer.setIceServers(listOf(IceServer("nonsense")), IceTransportPolicy.ALL) }
        page.posts("rejected", "SyntaxError", channel = 2)
        assertEquals("SyntaxError", assertIs<PeerConnectionException>(refused.await().exceptionOrNull()).message)
        val next = start { peer.setIceServers(emptyList()) }
        assertContains(page.scripts.last(), "setServers(3, { iceServers: [], iceTransportPolicy: \"relay\" })")
        peer.close()
        assertIs<PeerConnectionException>(next.await().exceptionOrNull())
        assertFailsWith<PeerConnectionException> { peer.setIceServers(emptyList()) }
    }

    @Test
    fun serversFromBeforeTheOfferAreInIt() = runTest {
        peer.setIceServers(listOf(IceServer("turn:new.example")), IceTransportPolicy.RELAY)
        assertTrue(page.scripts.isEmpty())
        val offer = start { peer.createOffer() }
        assertContains(page.html, "offer({ iceServers: [{ urls: [\"turn:new.example\"] }], iceTransportPolicy: \"relay\" }, ")
        // and so is the way, which leads nowhere here
        page.posts("sdp", "v=0")
        page.posts("gathered")
        assertContains(assertIs<PeerConnectionException>(offer.await().exceptionOrNull()).message!!, "No TURN server")
    }

    @Test
    fun thePageGetsTheSizesOfTheVideo() {
        val layers = listOf(VideoLayer("f", maxBitrate = 900_000), VideoLayer("h", scaleDownBy = 2.0), VideoLayer("q2", scaleDownBy = 4.5))
        val config = PeerConfig(video = VideoConfig(camera = true, maxBitrate = 1_000_000, layers = layers))
        val page = PeerPage.html(config, PeerPage.offer(config, emptyMap()))
        assertContains(
            page,
            "wants = { video: { most: 1, sends: true, limit: 1000000, layers: [{ rid: 'f', scale: 1.0, limit: 900000 }, " +
                "{ rid: 'h', scale: 2.0 }, { rid: 'q2', scale: 4.5 }] } }; ",
        )
        assertTrue("function keepLimit(" in page && page.indexOf("function keepLimit(") < page.indexOf("const hasLayers = "))
        assertFalse("hasLayers" in PeerPage.html(PeerConfig(video = VideoConfig(camera = true)), ""))
    }

    @Test
    fun sizesOfTheVideoThatCantBeAreRefused() {
        for (layer in listOf<() -> Any>(
            { VideoLayer("") },
            { VideoLayer("a'b") },
            { VideoLayer("\u00e4") },
            { VideoLayer("a".repeat(17)) },
            { VideoLayer("f", scaleDownBy = 0.5) },
            { VideoLayer("f", scaleDownBy = Double.NaN) },
            { VideoLayer("f", maxBitrate = 9_999) },
            { VideoConfig(layers = listOf(VideoLayer("f"), VideoLayer("f", 2.0))) },
            { VideoConfig(layers = listOf(VideoLayer("q", 2.0), VideoLayer("f"))) },
            { VideoConfig(layers = List(4) { VideoLayer("$it", it + 1.0) }) },
        )) {
            assertFailsWith<IllegalArgumentException> { layer() }
        }
    }
}
