package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.AudioStats
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Media
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** Checks of audio with [webRtc], from a web page that sends a quiet tone. A page has to be allowed to make one without a tap. */
class ReceiveAudioTests(private val webRtc: TinyWebRtc) {
    /** Plays the audio of a page that answers, also after an ICE restart, and closes a channel while it goes on */
    @Throws(Exception::class)
    suspend fun playsWhatAPageAnswersWith(page: WebPage) = listening(Media.RECEIVE) { peer ->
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
    suspend fun playsWhatAPageOffers(page: WebPage) = listening(Media.RECEIVE) { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        checkPlays(peer, page)
    }

    /** Plays nothing with a volume of 0, set before connecting, and plays as loud as it's turned up after that, or in full if it [onlyMutes] */
    @Throws(Exception::class)
    suspend fun playsAsLoudAsTheAppSays(page: WebPage, onlyMutes: Boolean) = listening(Media.RECEIVE) { peer ->
        peer.volume = 0.0
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
        checkEcho(peer)
        peer.audio("silence") { it.isPlaying && it.level == 0.0 }
        peer.volume = 0.5
        peer.audio("half the tone") { it.level in if (onlyMutes) 0.008..0.012 else 0.004..0.006 }
        peer.volume = 1.0
        checkPlays(peer, page)
    }

    /** Turns down audio that wasn't asked for, so the page doesn't send it, and connects all the same */
    @Throws(Exception::class)
    suspend fun turnsDownAudioNobodyWants(page: WebPage) = listening(Media.NONE) { peer ->
        page.runSoon(TALKING_PAGE)
        page.runSoon("make(); ''")
        val answer = within("the answer") { peer.acceptOffer(page.next("sdp")) }
        check("a=inactive" in answer.substringAfter("m=audio")) { "The answer takes the audio: $answer" }
        page.runSoon("accept(${inPage(answer)}); ''")
        checkEcho(peer)
        check(peer.stats().audio == null) { "There's audio nobody wants" }
        check(page.next("pc.getTransceivers()[0].currentDirection") == "inactive") { "The page sends it" }
    }

    /** Connects two sides that only listen, though there's nothing to hear */
    @Throws(Exception::class)
    suspend fun bothSidesCanListen() {
        val config = PeerConfig(audio = Media.RECEIVE)
        webRtc.connected(offeringConfig = config, answeringConfig = config) { offering, answering ->
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
            check(offering.stats().audio == null && answering.stats().audio == null) { "There's audio nobody sends" }
        }
    }

    /** Runs [block] with a connection that does [audio] */
    private suspend fun listening(audio: Media, block: suspend (PeerConnection) -> Unit) {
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
        peer.audio("the tone") { it.isPlaying && it.level in 0.008..0.012 }
    }

    /** Fails unless the page answers a message */
    private suspend fun checkEcho(peer: PeerConnection) {
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        check(peer.send("hello") && peer.nextText() == "HELLO") { "Not what the page answers" }
    }

    /** Returns once there's audio that [fits], which [what] describes */
    private suspend fun PeerConnection.audio(what: String, fits: (AudioStats) -> Boolean) {
        var last: AudioStats? = null
        try {
            within(what) {
                while (true) {
                    last = stats().audio
                    if (last?.let(fits) == true) break
                    delay(100)
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; it was ${last?.let { "at ${it.level}, playing: ${it.isPlaying}" }}", ex)
        }
    }
}

/**
 * A page that sends a tone at 1% of full volume and answers messages in capitals, but plays nothing. [WebPage.next] gets its offer or answer
 * from `sdp`, and `count()` puts the number of audio packets it got in `packets`.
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
    function count() {
      packets = '';
      pc.getStats().then((stats) => {
        let sum = 0;
        stats.forEach((s) => { if (s.type === 'inbound-rtp' && (s.kind || s.mediaType) === 'audio') sum += s.packetsReceived; });
        packets = String(sum);
      }).catch(failed);
    }
    function accept(answer) { pc.setRemoteDescription({ type: 'answer', sdp: answer }).catch(failed); }
    ''
    """.trimIndent()
