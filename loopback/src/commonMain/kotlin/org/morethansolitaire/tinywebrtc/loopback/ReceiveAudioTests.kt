package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.AudioStats
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.seconds

/**
 * Checks of audio with [webRtc], from a web page that sends a quiet tone. A page has to be allowed to make one without a tap. In web views from
 * 2019, audio [canBeSilent] though it arrives and plays, in a plain web page too, so there that's enough.
 */
class ReceiveAudioTests(private val webRtc: TinyWebRtc, private val canBeSilent: Boolean = false) {
    /** Plays the audio of a page that answers, also after an ICE restart, and closes a channel while it goes on */
    @Throws(Exception::class)
    suspend fun playsWhatAPageAnswersWith(page: WebPage) = listening(AudioConfig()) { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("take(${inPage(within("the offer") { peer.createOffer() })}); ''")
        peer.acceptAnswer(page.next("sdp"))
        checkPlays(peer, page)

        peer.restartIce()
        page.runSoon("sdp = ''; take(${inPage(within("a new offer") { peer.offers.first() })}); ''")
        peer.acceptAnswer(page.next("sdp"))
        checkPlays(peer, page)

        val other = peer.openChannel(ChannelConfig(label = "other")).opened()
        check(other.send("bye")) { "Not sent" }
        other.close()
        page.next("(ended.indexOf('other') >= 0 ? 'closed' : '')")
        checkPlays(peer, page)
    }

    /** Plays the audio of a page that makes the offer */
    @Throws(Exception::class)
    suspend fun playsWhatAPageOffers(page: WebPage) = listening(AudioConfig()) { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        checkPlays(peer, page)
    }

    /** Plays nothing with a volume of 0, set before connecting, and plays as loud as it's turned up after that, or in full if it [onlyMutes] */
    @Throws(Exception::class)
    suspend fun playsAsLoudAsTheAppSays(page: WebPage, onlyMutes: Boolean) = listening(AudioConfig()) { peer ->
        peer.volume = 0.0
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        checkEcho(peer)
        peer.audio("silence", canBeSilent) { it.isPlaying && it.level == 0.0 }
        peer.volume = 0.5
        peer.audio("half the tone", canBeSilent) { it.level in if (onlyMutes) 0.008..0.012 else 0.004..0.006 }
        peer.volume = 1.0
        checkPlays(peer, page)
    }

    /** Turns down audio that wasn't asked for, so the page doesn't send it, and connects all the same */
    @Throws(Exception::class)
    suspend fun turnsDownAudioNobodyWants(page: WebPage) = listening(null) { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        val answer = within("the answer") { peer.acceptOffer(page.next("sdp")) }
        check("a=inactive" in answer.substringAfter("m=audio")) { "The answer takes the audio: $answer" }
        page.runSoon("accept(${inPage(answer)}); ''")
        checkEcho(peer)
        check(peer.stats().audio == null) { "There's audio nobody wants" }
        check(page.next("pc.getTransceivers()[0].currentDirection") == "inactive") { "The page sends it" }
    }

    /** Goes on playing the page [two] once the call with the page [one], which played first, is closed. Not on iOS, where only one plays at a time. */
    @Throws(Exception::class)
    suspend fun goesOnWhenAnotherCallCloses(one: WebPage, two: WebPage) = listening(AudioConfig()) { second ->
        listening(AudioConfig()) { first ->
            first.answers(one)
            first.follows(one)
            second.answers(two)
            second.follows(two)
        }
        // the page of the first goes a moment after its connection
        delay(2.seconds)
        second.follows(two)
    }

    /** Plays each of several calls with pages, the next one as soon as the one before is closed */
    @Throws(Exception::class)
    suspend fun playsRightAfterAnotherCall(pages: List<WebPage>) = pages.forEach { page ->
        listening(AudioConfig()) { peer ->
            peer.answers(page)
            // by then, the page before is gone
            delay(2.seconds)
            peer.follows(page)
        }
    }

    /** Answers the call of a [page] with a tone */
    private suspend fun PeerConnection.answers(page: WebPage) {
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { acceptOffer(page.next("sdp")) })}); ''")
    }

    /** Fails unless what's played gets silent and loud again with the [page]'s tone. If nothing is played any more, the level stays what it was last. */
    private suspend fun PeerConnection.follows(page: WebPage) {
        audio("the tone", canBeSilent = false) { it.level > 0.005 }
        page.runSoon("quieter.gain.value = 0; ''")
        audio("silence", canBeSilent = false) { it.level < 0.003 }
        page.runSoon("quieter.gain.value = 0.01; ''")
        audio("the tone again", canBeSilent = false) { it.level > 0.005 }
    }

    /** Connects two sides that only listen, though there's nothing to hear */
    @Throws(Exception::class)
    suspend fun bothSidesCanListen() {
        val config = PeerConfig(audio = AudioConfig())
        webRtc.connected(offeringConfig = config, answeringConfig = config) { offering, answering ->
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
            check(offering.stats().audio == null && answering.stats().audio == null) { "There's audio nobody sends" }
        }
    }

    /** Runs [block] with a connection that does [audio] */
    private suspend fun listening(audio: AudioConfig?, block: suspend (PeerConnection) -> Unit) {
        val peer = webRtc.connect(PeerConfig(audio = audio))
        try {
            block(peer)
        } finally {
            peer.close()
        }
    }

    /** Fails unless messages arrive, and the page's tone comes out as loud as it is */
    private suspend fun checkPlays(peer: PeerConnection, page: WebPage) {
        checkEcho(peer)
        check(page.next("context.state") == "running") { "The page may not make a tone" }
        peer.audio("the tone", canBeSilent) { it.isPlaying && it.level in 0.008..0.012 }
    }

    /** Fails unless the page answers a message */
    private suspend fun checkEcho(peer: PeerConnection) {
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        check(peer.send("hello") && peer.nextText() == "HELLO") { "Not what the page answers" }
    }
}

/**
 * Returns once there's audio that [fits], which [what] describes, or if it [canBeSilent], as in web views from 2019, once it plays and arrives
 * without a sound
 */
internal suspend fun PeerConnection.audio(what: String, canBeSilent: Boolean, fits: (AudioStats) -> Boolean) {
    var last: AudioStats? = null
    try {
        within(what, limit = if (canBeSilent) 10.seconds else 60.seconds) {
            while (true) {
                last = stats().audio
                if (last?.let(fits) == true) break
                delay(100)
            }
        }
    } catch (ex: IllegalStateException) {
        if (canBeSilent && last?.let { it.isPlaying && it.level < 0.001 } == true && arrives()) return
        throw IllegalStateException("${ex.message}; it was ${last?.let { "at ${it.level}, playing: ${it.isPlaying}" }}", ex)
    }
}

/** Whether as much arrives in a second as audio takes */
internal suspend fun PeerConnection.arrives(): Boolean {
    val before = stats().bytesReceived ?: return false
    delay(1.seconds)
    return (stats().bytesReceived ?: 0) - before > 2_000
}

/**
 * A page that sends a tone at 1% of full volume and answers messages in capitals, but plays nothing. [WebPage.next] gets its offer or answer
 * from `sdp`, and `count(kind)` puts the number of audio or video packets it got in `packets`. `makeApart(track)` offers a line that only sends that
 * track, and after it one that only receives, as servers do; `picture()` is a track with video.
 */
internal val TALKING_PAGE =
    """
    var pc = new RTCPeerConnection(), sdp = '', errors = [], ended = [], packets = '';
    var context = new (window.AudioContext || window.webkitAudioContext)();
    var tone = context.createOscillator(), quieter = context.createGain(), out = context.createMediaStreamDestination();
    quieter.gain.value = 0.01;
    tone.connect(quieter);
    quieter.connect(out);
    tone.start();
    function use(channel) {
      channel.onmessage = (m) => { if (channel.label !== 'other') channel.send(m.data.toUpperCase()); };
      channel.onclose = () => ended.push(channel.label);
    }
    pc.ondatachannel = (e) => use(e.channel);
    var failed = (e) => errors.push(String(e));
    var add = () => { if (pc.getSenders().every((it) => !it.track)) pc.addTrack(out.stream.getAudioTracks()[0], out.stream); };
    function describe(description) {
      return pc.setLocalDescription(description).then(() => new Promise((done) => {
        const look = () => { if (pc.iceGatheringState === 'complete') done(); else setTimeout(look, 50); };
        look();
      })).then(() => { sdp = pc.localDescription.sdp; });
    }
    function make() {
      add();
      use(pc.createDataChannel('data'));
      pc.createOffer().then(describe).catch(failed);
    }
    function take(offer) {
      pc.setRemoteDescription({ type: 'offer', sdp: offer }).then(() => { add(); return pc.createAnswer(); }).then(describe).catch(failed);
    }
    function picture() {
      var canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), turn = 0;
      canvas.width = canvas.height = 128;
      setInterval(() => { pen.fillStyle = turn++ % 2 ? '#f00' : '#00f'; pen.fillRect(0, 0, 128, 128); }, 100);
      return canvas.captureStream(10).getVideoTracks()[0];
    }
    function makeApart(track) {
      pc = new RTCPeerConnection({ sdpSemantics: 'unified-plan' });
      use(pc.createDataChannel('data'));
      pc.addTransceiver(track, { direction: 'sendonly' });
      pc.addTransceiver(track.kind, { direction: 'recvonly' });
      pc.createOffer().then(describe).catch(failed);
    }
    function count(kind) {
      packets = '';
      pc.getStats().then((stats) => {
        let sum = 0;
        stats.forEach((s) => { if (s.type === 'inbound-rtp' && (s.kind || s.mediaType) === kind) sum += s.packetsReceived; });
        packets = String(sum);
      }).catch(failed);
    }
    function accept(answer) { pc.setRemoteDescription({ type: 'answer', sdp: answer }).catch(failed); }
    ''
    """.trimIndent()
