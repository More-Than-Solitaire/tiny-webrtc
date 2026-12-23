package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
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

/** Tests of [PagePeerConnection], with the test posting as the page's script does */
@OptIn(ExperimentalCoroutinesApi::class)
class PagePeerConnectionTest {
    /** A page whose script is the test */
    private class FakePage : ScriptPage {
        /** What [load] was given; null before */
        var listener: ScriptPageListener? = null

        /** What [load] was given; empty before */
        var html = ""

        /** Each script run, in order */
        val scripts = mutableListOf<String>()

        /** The delay of each [close], in ms */
        val closed = mutableListOf<Long>()

        override fun load(html: String, listener: ScriptPageListener) {
            this.html = html
            this.listener = listener
        }

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) {
            closed += afterMs
        }

        /** Posts what the script would */
        fun posts(type: String, value: String = "") = listener!!.onPosted("$type\n$value")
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
        assertContains(page.html, """, "v=0\u000d\u000a\u003c/script>")""")
        assertEquals(1, Regex("</script>").findAll(page.html).count())
        page.posts("sdp", "answer")
        page.posts("described")
        page.posts("gathered")
        assertEquals("answer", answer.await().getOrThrow())
    }

    @Test
    fun aConnectionStartsOnce() = runTest {
        offered()
        assertFailsWith<IllegalStateException> { peer.createOffer() }
        assertFailsWith<IllegalStateException> { peer.acceptOffer("offer") }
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
                    """{ urls: ["turn:b", "turns:c"], username: "me", credential: "\"secret\"" }] }, """ +
                    """"chat", { ordered: false, maxRetransmits: 3, protocol: "v1" })""",
            )
            page.listener!!.onGone("done")
            it.await()
        }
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
        page.posts("rejected", "not an SDP")
        assertEquals("not an SDP", assertIs<PeerConnectionException>(bad.await().exceptionOrNull()).message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
        val good = start { peer.acceptAnswer("good") }
        page.posts("accepted")
        good.await().getOrThrow()
        assertEquals(listOf("""accept("bad")""", """accept("good")"""), page.scripts)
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
            """send("\"\u003c/script>');alert(1)//\\\u000a\u2028é\ud83d\ude00", 34)""",
            page.scripts.single(),
        )
    }

    @Test
    fun sendsBytes() = runTest {
        offered()
        assertTrue(peer.send(byteArrayOf(0, -1, 127)))
        assertEquals("""send(decode("AP9/"), 3)""", page.scripts.single())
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
    fun aFailureLeavesNothingToWaitFor() = runTest {
        offered()
        page.posts("link", "failed")
        page.posts("sending")
        assertEquals(listOf(500L), page.closed)
    }

    @Test
    fun theOtherSideClosingFreesThePage() = runTest {
        offered()
        page.posts("closed")
        assertEquals(listOf(500L), page.closed)
        assertEquals(PeerConnectionState.CLOSED, peer.state.value)
        assertNull(peer.failure)
    }
}
