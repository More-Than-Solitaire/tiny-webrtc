package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoSize
import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * [UpstreamTests] of audio and video: WebRTC's pc/ and Android tests at a99b1de360ea, and WPT's webrtc/ at 970f4ae8f727. Each throws if it
 * fails.
 *
 * The other side is a web page, or a second connection of this library. What they send is made up: a tone and pictures, of which the page's are of
 * another size each time, so that what arrives is new. Neither plays anything the tests make, but for the page's quiet tone, which this library
 * plays. One that [isOld], from 2019 or before, can be silent though audio arrives, and looks for new candidates for each new line, for
 * which its link can be gone for a moment. One whose page [leavesQuietly], as on iOS, doesn't always tell that it closed once a line has ended.
 */
class UpstreamMediaTests(private val webRtc: TinyWebRtc, private val isOld: Boolean = false, private val leavesQuietly: Boolean = false) {
    /** Sends and receives everything there is */
    private val both = PeerConfig(audio = AudioConfig(sound = true), video = VideoConfig(pictures = true))

    /** The same but for sound of its own: iOS lets only one of an app's connections play sound at a time, so there the other side has nothing to play */
    private val silent = PeerConfig(audio = AudioConfig(), video = both.video)

    /** Receives eight of each */
    private val eight = PeerConfig(audio = AudioConfig(maxIncoming = 8), video = VideoConfig(maxIncoming = 8))

    /**
     * peer_connection_integrationtest.cc "AnswererRejectsAudioSection", "AnswererRejectsVideoSection", "AnswererRejectsAudioAndVideoSections" (with
     * the channel its comment misses) and "OneAudioOneVideoToNoMediaRemote": the page turns some down in its answer, and the rest goes on
     */
    @Throws(Exception::class)
    suspend fun anAnswerTurnsDownMedia(page: WebPage) = listOf(false to true, true to false, false to false).forEach { (audio, video) ->
        calling(page) { call ->
            page.runSoon("want('audio', '${if (audio) "sendrecv" else "off"}'); want('video', '${if (video) "sendrecv" else "off"}'); ''")
            val (_, answer) = call.libraryOffers()
            check(answer.isOff("audio") == !audio && answer.isOff("video") == !video) { "The page didn't turn it down: $answer" }
            call.opens()
            call.sends(audio, video)
            call.libraryGets(audio, video)
            call.pageGets(audio, video)
            if (!audio) failure { call.peer.sendSound { ShortArray(960) } }
            if (!video) failure { call.peer.sendPictures { ByteArray(1) } }
            call.echoes()
        }
    }

    /**
     * peer_connection_integrationtest.cc "ReOfferWithStoppedBundleTaggedTransceiver" and WPT RTCRtpTransceiver.https.html "checkBundleTagRejected": the
     * line that all the others share their way with ends, whether candidates come with an answer or after it, and whether this side needs a channel or not,
     * and the connection goes on
     */
    @Throws(Exception::class)
    suspend fun theFirstLineCanEnd(page: WebPage) = listOf(false to true, true to true, false to false).forEach { (trickle, hasChannel) ->
        val channel = if (hasChannel) ChannelConfig() else null
        calling(page, PeerConfig(channel = channel, audio = both.audio, video = both.video, trickle = trickle)) { call ->
            page.runSoon("want('audio', 'sendrecv'); ''")
            call.pageOffers()
            call.opens()
            call.libraryGets(audio = true, video = false)
            page.runSoon("want('audio', 'stop'); want('video', 'sendrecv'); ''")
            call.pageOffers()
            call.sends(audio = false)
            call.libraryGets(audio = false, video = true)
            call.pageGets(audio = false, video = true)
            if (hasChannel) call.echoes()
            // which only the way the others got since can tell without a channel
            page.runSoon("pc.close(); ''")
            call.ends(canBeLate = leavesQuietly)
        }
    }

    /**
     * The same if it's the only line there is: nothing is left that could tell this side about the end of the connection, so it closes, without a failure
     */
    @Throws(Exception::class)
    suspend fun theOnlyLineCanEnd(page: WebPage) = calling(page, PeerConfig(channel = null, audio = both.audio)) { call ->
        page.runSoon("withoutChannels = true; want('audio', 'sendrecv'); ''")
        call.pageOffers()
        call.opens()
        call.libraryGets(audio = true, video = false)
        page.runSoon("want('audio', 'stop'); ''")
        // its answer can come too late
        runCatching { call.pageOffers() }
        call.ends()
    }

    /**
     * The same if that's the line of the channels, which no browser ends by itself: audio goes on if this side needs no channel, and the connection
     * closes with its last one otherwise, without a failure
     */
    @Throws(Exception::class)
    suspend fun theChannelsLineCanEnd(page: WebPage) = listOf(false, true).forEach { needsChannel ->
        calling(page, if (needsChannel) both else PeerConfig(channel = null, audio = both.audio)) { call ->
            call.pageOffers()
            call.opens()
            page.runSoon("want('audio', 'sendrecv'); ''")
            call.pageOffers()
            call.libraryGets(audio = true, video = false)
            page.runSoon("endsChannels = true; ''")
            if (needsChannel) {
                runCatching { call.pageOffers() }
                within("the end", limit = 10.seconds) { call.peer.state.first { it == PeerConnectionState.CLOSED } }
                check(call.peer.failure == null) { "It failed: ${call.peer.failure}" }
            } else {
                val (offer, _) = call.pageOffers()
                check("m=application 0 " in offer) { "The page didn't end them: $offer" }
                call.sends(video = false)
                call.libraryGets(audio = true, video = false)
                call.pageGets(audio = true, video = false)
            }
        }
    }

    /**
     * Android PeerConnectionEndToEndTest "testRollback", peer_connection_integrationtest.cc "AudioKeepsFlowingAfterImplicitRollback" (disabled there):
     * both sides offer at the same time while media flows both ways
     */
    @Throws(Exception::class)
    suspend fun mediaFlowsWhenBothOfferAtOnce(page: WebPage) {
        page.runSoon(MEDIA_PAGE)
        webRtc.signaling(config = both, answeringConfig = silent) { offering, answering ->
            val sides = listOf(offering.peer, answering.peer)
            sending(page, offering.peer)
            sending(page, answering.peer, audio = false)
            offering.peer.gets(silent)
            answering.peer.gets(both)
            val tracks = sides.map { it.remoteVideos.value + it.remoteAudios.value }
            repeat(3) {
                val before = sides.map { it.stats().bytesReceived ?: 0 }
                sides.forEach { it.restartIce() }
                // both offers, and the one that has to be made again
                delay(3.seconds)
                sides.zip(before).forEach { (peer, bytes) ->
                    check((peer.stats().bytesReceived ?: 0) > bytes) { "Nothing arrives any more" }
                }
            }
            offering.peer.gets(silent)
            answering.peer.gets(both)
            check(sides.map { it.remoteVideos.value + it.remoteAudios.value } == tracks) { "The tracks are new ones" }
        }
    }

    /**
     * WPT RTCPeerConnection-perfect-negotiation.https.html "Perfect negotiation glare", in which each side adds a line: the page adds audio and video while
     * this side has made an offer to restart ICE, which the page never sees. The page's counts, and this side still gets its restart.
     */
    @Throws(Exception::class)
    suspend fun mediaJoinsWhileThisSideOffers(page: WebPage) = listOf(false, true).forEach { trickle ->
        calling(page, PeerConfig(audio = both.audio, video = both.video, trickle = trickle)) { call ->
            val before = call.pageOffers()
            call.opens()
            call.peer.restartIce()
            within("an offer nobody gets") { call.peer.createOffer() }
            page.runSoon("want('audio', 'sendrecv'); want('video', 'sendrecv'); ''")
            call.pageOffers()
            call.sends()
            call.libraryGets(audio = true, video = true)
            call.pageGets(audio = true, video = true)
            call.echoes()
            val after = call.libraryOffers(within("the offer again") { call.peer.offers.first() })
            check(ufrag(after.first) != ufrag(before.second) && ufrag(after.second) != ufrag(before.first)) { "ICE didn't restart" }
            call.libraryGets(audio = true, video = true)
            call.pageGets(audio = true, video = true)
            call.echoes()
        }
    }

    /**
     * peer_connection_rtp_unittest.cc "CanClosePeerConnectionWithoutCrashing", WPT RTCPeerConnection-remote-track-mute.https.html "pc.close() on one side
     * causes mute events on the other" and RTCPeerConnection-transceivers.https.html "Closing the PC stops the transceivers": either side closes, or
     * both do, while everything flows both ways
     */
    @Throws(Exception::class)
    suspend fun closesWhileFramesCome(page: WebPage) {
        page.runSoon(MEDIA_PAGE)
        for ((first, second) in listOf(true to false, false to true, true to true)) {
            webRtc.connected(offeringConfig = both, answeringConfig = silent) { offering, answering ->
                coroutineScope {
                    val sides = listOf(offering, answering)
                    val all = sending(page, offering) + sending(page, answering, audio = false)
                    offering.gets(silent)
                    answering.gets(both)
                    if (first) offering.close()
                    if (second) answering.close()
                    for (peer in sides) {
                        within("the end", limit = 20.seconds) { peer.state.first { it == PeerConnectionState.CLOSED } }
                        check(peer.failure == null) { "It failed: ${peer.failure}" }
                        check(peer.remoteVideo.value == null && peer.remoteAudios.value.isEmpty()) {
                            "There's still something to see or hear"
                        }
                    }
                    // without an error, too
                    within("the end of what's sent") { all.forEach { it.join() } }
                    check(all.none { it.isCancelled }) { "Sending failed" }
                }
            }
        }
    }

    /** Has [peer] send a tone and [page]'s pictures until this ends, or as much of that as it's told */
    private suspend fun CoroutineScope.sending(
        page: WebPage,
        peer: PeerConnection,
        audio: Boolean = true,
        video: Boolean = true,
        width: Int = 320,
        height: Int = 240,
    ): List<Job> {
        // 1% of full volume, as another connection plays it
        val block = ShortArray(4_800) { (sin(2 * PI * 1000 * it / 48_000) * 328).toInt().toShort() }
        val pictures = if (video) List(2) { Base64.decode(page.runSoon("drawn($width, $height, $it)")) } else emptyList()
        var number = 0
        return listOfNotNull(
            if (audio) launch { peer.sendSound { block } } else null,
            if (video) launch { peer.sendPictures { pictures[number++ % 2].also { delay(50.milliseconds) } } } else null,
        )
    }

    /** Fails unless this side gets what one with the config [theirs] sends, and nothing else */
    private suspend fun PeerConnection.gets(theirs: PeerConfig) {
        val (audio, video) = (theirs.audio?.sound == true) to (theirs.video?.pictures == true)
        check(remoteAudios.value.isNotEmpty() == audio && (remoteVideo.value != null) == video) {
            "It has ${remoteAudios.value} and ${remoteVideo.value}"
        }
        if (audio) audio("the tone", isOld) { it.isPlaying && it.level > 0.005 }
        if (video) {
            val track = checkNotNull(remoteVideo.value)
            within("pictures") { track.size.first { it != null } }
            // longer than the 3 seconds after which there would be none
            delay(4.seconds)
            check(track.size.value != null) { "The pictures stopped" }
        }
    }

    /** Runs [block] with a connection with this [config] and what [page] needs to call it, and closes both */
    private suspend fun calling(page: WebPage, config: PeerConfig = both, block: suspend CoroutineScope.(Call) -> Unit) {
        page.runSoon(MEDIA_PAGE)
        val peer = webRtc.connect(config)
        try {
            coroutineScope {
                // which never end while it's open
                launch { peer.candidates.collect { if (!it.isLast) page.runSoon("trickle(${inPage(it.candidate)}, '${it.sdpMid}'); ''") } }
                block(Call(page, peer, this))
                currentCoroutineContext().cancelChildren()
            }
        } finally {
            peer.close()
            page.runSoon("pc.close(); ''")
        }
    }

    /** A call of [peer] with [page], which negotiates as an app would */
    private inner class Call(private val page: WebPage, val peer: PeerConnection, private val scope: CoroutineScope) {
        /** How wide the page's last pictures are, which are wider each time, so that new ones can be told */
        private var width = 160

        /** Has the page make an offer, which [change] may change on its way, and take the answer; gives both */
        suspend fun pageOffers(change: (String) -> String = { it }): Pair<String, String> {
            page.runSoon("sdp = taken = ''; makeOffer(); ''")
            val offer = page.next("sdp")
            val answer = within("the answer") { peer.acceptOffer(change(offer)) }
            page.runSoon("takeAnswer(${inPage(answer)}); ''")
            page.next("taken")
            return offer to answer
        }

        /** Has the page answer [offer], or a new one of [peer], which [change] may change on its way, as [changeAnswer] the answer; gives both */
        suspend fun libraryOffers(
            offer: String? = null,
            change: (String) -> String = { it },
            changeAnswer: (String) -> String = { it },
        ): Pair<String, String> {
            val made = offer ?: within("the offer") { peer.createOffer() }
            page.runSoon("sdp = ''; takeOffer(${inPage(change(made))}); ''")
            val answer = page.next("sdp")
            within("the answer to be taken") { peer.acceptAnswer(changeAnswer(answer)) }
            return made to answer
        }

        /** Returns once the connection is open */
        suspend fun opens() {
            val state = within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
            check(state == PeerConnectionState.OPEN) { "It's $state: ${peer.failure}" }
        }

        /** Returns once the connection has closed, without a failure unless it [canBeLate], as when the other side is gone without a word */
        suspend fun ends(canBeLate: Boolean = false) {
            within("the end", limit = if (canBeLate) 40.seconds else 10.seconds) { peer.state.first { it == PeerConnectionState.CLOSED } }
            check(peer.failure == null || canBeLate) { "It failed: ${peer.failure}" }
        }

        /** Has [peer] send a tone and pictures from now on, or as much of that as it's told */
        suspend fun sends(audio: Boolean = true, video: Boolean = true, width: Int = 320, height: Int = 240) {
            scope.sending(page, peer, audio, video, width, height)
        }

        /** Fails unless [peer] has new audio and video of the page, or none, as this says; [size] is that of the pictures then */
        suspend fun libraryGets(audio: Boolean, video: Boolean, size: VideoSize? = null) {
            check(peer.remoteAudios.value.isNotEmpty() == audio) { "The audio is ${peer.remoteAudios.value}" }
            check((peer.remoteVideo.value != null) == video) { "The video is ${peer.remoteVideo.value}" }
            if (audio) peer.audio("the page's tone", isOld) { it.isPlaying && it.level > 0.005 }
            if (video) {
                width += 32
                val next = size ?: VideoSize(width, 120)
                page.runSoon("resize(${next.width}, ${next.height}); ''")
                val track = checkNotNull(peer.remoteVideo.value)
                within("pictures of ${next.width} by ${next.height}") { track.size.first { it == next } }
            }
        }

        /** Fails unless the page gets new audio and video, or none, as this says; [shape] is the pictures' width by their height then */
        suspend fun pageGets(audio: Boolean, video: Boolean, shape: Double? = null) {
            // what was on its way
            if (!audio || !video) delay(1.seconds)
            val before = arrived()
            if (audio) within("sound in the page") { while (arrived().first < before.first + 20) delay(200.milliseconds) }
            if (video) within("pictures in the page") { while (arrived().second < before.second + 5) delay(200.milliseconds) }
            if (!audio && !video) delay(1.seconds)
            val after = arrived()
            check(audio || after.first <= before.first) { "The page got ${after.first - before.first} packets of sound" }
            check(video || after.second <= before.second) { "The page got ${after.second - before.second} pictures" }
            if (shape != null) {
                val (width, height) = page.runSoon("shown()").split('x').map { it.toDouble() }
                check(width / height in shape * 0.98..shape * 1.02) { "The page shows $width by $height" }
            }
        }

        /** How many packets of audio and how many pictures the page got */
        private suspend fun arrived(): Pair<Int, Int> {
            page.runSoon("counted = ''; count(); ''")
            val (audio, video) = page.next("counted").split(' ').map { it.toInt() }
            return audio to video
        }

        /** Fails unless the page answers a message */
        suspend fun echoes() = check(peer.send("hello") && peer.nextText() == "HELLO") { "The channel doesn't work" }
    }

    /** The candidates in this SDP */
    private fun String.candidates() = lines().filter { it.startsWith("a=candidate:") }.toSet()

    /** This SDP without the lines that match [what] */
    private fun String.without(what: Regex) = trimEnd().lines().filterNot { what.matches(it) }.joinToString("\r\n", postfix = "\r\n")

    /** Whether the first line for this [kind] in this SDP is turned down, or ended */
    private fun String.isOff(kind: String) = lines().first { it.startsWith("m=$kind ") }.startsWith("m=$kind 0 ") &&
        "a=bundle-only" !in split("m=$kind ")[1].substringBefore("\nm=")

    private companion object {
        /**
         * The other side of a call. `want(name, direction)` says what the page does with its line `name`, which starts with its kind, from its next
         * offer or answer on: a direction, `stop` to end it in an offer, or `off` to turn it down in an answer. Its tone is at 1% of full volume, and it plays nothing. [WebPage.next] gets its offer or
         * answer from `sdp`, `taken` once it took an answer, and what came of `count()` from `counted`.
         */
        val MEDIA_PAGE =
            """
            var pc = null, sdp = '', taken = '', counted = '', errors = [], wants = {}, lines = {}, restarts = false, endsChannels = false, withoutChannels = false, screens = {}, seen = null, mine = new MediaStream();
            var context = context || new (window.AudioContext || window.webkitAudioContext)();
            var failed = (e) => errors.push(String(e));
            var tone = null;
            function track(name) {
              if (name.indexOf('audio') === 0) {
                if (!tone) {
                  var from = context.createOscillator(), quieter = context.createGain(), out = context.createMediaStreamDestination();
                  quieter.gain.value = 0.01;
                  from.connect(quieter);
                  quieter.connect(out);
                  from.start();
                  tone = out.stream.getAudioTracks()[0];
                }
                return tone;
              }
              if (!screens[name]) {
                var canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), turn = 0;
                canvas.width = 160;
                canvas.height = 120;
                setInterval(() => { pen.fillStyle = turn++ % 2 ? '#f00' : '#00f'; pen.fillRect(0, 0, canvas.width, canvas.height); }, 66);
                screens[name] = { canvas: canvas, track: canvas.captureStream(15).getVideoTracks()[0] };
              }
              return screens[name].track;
            }
            function resize(width, height, name) {
              var it = screens[name || 'video'].canvas;
              it.width = width;
              it.height = height;
            }
            function drawn(width, height, turn) {
              var canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), colors = ['#f00', '#0f0', '#00f', '#fff'];
              canvas.width = width;
              canvas.height = height;
              for (var i = 0; i < 4; i++) {
                pen.fillStyle = colors[(i + turn) % 4];
                pen.fillRect(i % 2 * width / 2, Math.floor(i / 2) * height / 2, width / 2, height / 2);
              }
              return canvas.toDataURL('image/jpeg', 0.8).split(',')[1];
            }
            function connect(configuration) {
              if (pc) pc.close();
              pc = new RTCPeerConnection(Object.assign({ sdpSemantics: 'unified-plan' }, configuration));
              wants = {};
              lines = {};
              errors = [];
              restarts = endsChannels = withoutChannels = false;
              pc.ondatachannel = (e) => use(e.channel);
              pc.ontrack = (e) => {
                var it = e.track.kind === 'audio' ? new Audio() : document.createElement('video');
                it.muted = true;
                it.setAttribute('playsinline', '');
                it.srcObject = new MediaStream([e.track]);
                it.play().catch(() => {});
                if (e.track.kind === 'video') seen = it;
              };
            }
            function use(channel) { channel.onmessage = (m) => channel.send(m.data.toUpperCase()); pc.channel = channel; }
            function want(name, direction) {
              wants[name] = direction;
              if (lines[name]) turn(name);
            }
            function turn(name) {
              var line = lines[name], direction = wants[name];
              if (direction === 'stop') {
                line.stop();
                delete lines[name];
                delete wants[name];
                return;
              }
              line.direction = direction === 'off' ? 'inactive' : direction;
              line.sender.replaceTrack(direction.indexOf('send') === 0 ? track(name) : null).catch(failed);
            }
            // the iOS simulator's H.264 can keep pictures back
            function preferVp8() {
              var all = window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities('video');
              if (!all) return;
              var isVp8 = (it) => it.mimeType === 'video/VP8', codecs = all.codecs.filter(isVp8).concat(all.codecs.filter((it) => !isVp8(it)));
              pc.getTransceivers().forEach((it) => { if (it.receiver.track.kind === 'video' && !it.stopped && it.setCodecPreferences) it.setCodecPreferences(codecs); });
            }
            function described(description) {
              return pc.setLocalDescription(description).then(() => new Promise((done) => {
                var look = (tries) => { if (pc.iceGatheringState === 'complete' || (tries > 200 && /a=candidate/.test(pc.localDescription.sdp))) done(); else setTimeout(look, 50, tries + 1); };
                look(0);
              })).then(() => { sdp = pc.localDescription.sdp; });
            }
            function makeOffer() {
              Object.keys(wants).forEach((name) => {
                if (lines[name]) return;
                var sends = wants[name].indexOf('send') === 0;
                lines[name] = pc.addTransceiver(sends ? track(name) : name.replace(/\d+$/, ''), { direction: wants[name], streams: sends ? [mine] : [] });
              });
              if (!pc.channel && !withoutChannels) use(pc.createDataChannel('data'));
              preferVp8();
              var options = { iceRestart: restarts };
              restarts = false;
              pc.createOffer(options).then((offer) => (endsChannels ? { type: 'offer', sdp: turnOff(offer.sdp, 'application') } : offer)).then(described).catch(failed);
            }
            // turns the lines off that end, or those of one kind, which stop() only does in offers, and nothing for channels
            function turnOff(sdp, kind) {
              return sdp.split(/^(?=m=)/m).map((part, i, all) => {
                var ends = all.slice(1).filter((it) => (kind ? it.indexOf('m=' + kind) === 0 : wants[/^m=(\w+)/.exec(it)[1]] === 'off')).map((it) => /^a=mid:(\S+)/m.exec(it)[1]);
                if (i === 0) return part.replace(/^(a=group:BUNDLE)(.*)$/m, (all, group, mids) => group + mids.split(' ').filter((it) => ends.indexOf(it) < 0).join(' '));
                return ends.indexOf(/^a=mid:(\S+)/m.exec(part)[1]) >= 0 ? part.replace(/^(m=\w+) \d+/, '$1 0') : part;
              }).join('');
            }
            function takeOffer(offer) {
              pc.setRemoteDescription({ type: 'offer', sdp: offer }).then(() => {
                pc.getTransceivers().forEach((it) => {
                  var kind = it.receiver.track.kind;
                  if (it.stopped || !wants[kind] || Object.keys(lines).some((name) => lines[name] === it)) return;
                  lines[kind] = it;
                  turn(kind);
                });
                preferVp8();
                return pc.createAnswer();
              }).then((answer) => ({ type: 'answer', sdp: turnOff(answer.sdp) })).then(described).catch(failed);
            }
            function trickle(candidate, mid) { pc.addIceCandidate({ candidate: candidate, sdpMid: mid }).catch(failed); }
            function takeAnswer(answer) { pc.setRemoteDescription({ type: 'answer', sdp: answer }).then(() => { taken = 'yes'; }).catch(failed); }
            function directions() { return Object.keys(lines).map((name) => name + ' ' + lines[name].currentDirection).join(', '); }
            function shown() { return seen.videoWidth + 'x' + seen.videoHeight; }
            function count() {
              pc.getStats().then((all) => {
                var audio = 0, video = 0;
                all.forEach((s) => {
                  if (s.type !== 'inbound-rtp') return;
                  if ((s.kind || s.mediaType) === 'audio') audio += s.packetsReceived; else video += s.framesDecoded || 0;
                });
                counted = audio + ' ' + video;
              }).catch(failed);
            }
            connect();
            ''
            """.trimIndent()
    }
}
