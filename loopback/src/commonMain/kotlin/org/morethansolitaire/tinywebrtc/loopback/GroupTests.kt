package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.AudioStats
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoTrack
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A screen with room for nine videos, in three rows; only used by [GroupTests] */
interface Stage {
    /** Shows [track] in the place [index], instead of what's there */
    suspend fun show(track: VideoTrack, index: Int)

    /** What's to be seen at the corners of the place [index], as in [VideoPage.CORNERS] */
    suspend fun seen(index: Int): String
}

/** Checks of [webRtc] with a web page that sends the audio and video of several people, as a server of group calls does. */
class GroupTests(private val webRtc: TinyWebRtc) {
    /** Follows people who come, leave and get the line of somebody who left, and never takes one for another */
    @Throws(Exception::class)
    suspend fun followsWhoComesAndGoes(page: WebPage) = inACall(page, people = 2) { peer ->
        page.runSoon("sit(0, 'anna', 0, 0.1); sit(1, 'ben', 1, 0.2); sit(2, 'cleo', 2, 0.3); ''")
        page.negotiate(peer)
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        // there's no room for the third one
        peer.has("anna", "ben")
        val (anna, ben) = peer.remoteVideos.value
        anna.hasSize(0)
        ben.hasSize(1)
        peer.hears(page, 0.1, 0.2)
        check(peer.remoteVideo.value === anna) { "The first video isn't the first of all" }
        peer.remoteAudios.value[1].volume = 0.0
        peer.hears(page, 0.1, 0.0)

        page.runSoon("leave(0); ''")
        page.negotiate(peer)
        peer.has("ben", "cleo")
        check(peer.remoteVideos.value[0] === ben) { "Who stays has another track now" }
        check(anna.size.value == null) { "Who left still has pictures" }
        peer.remoteVideos.value[1].hasSize(2)
        peer.hears(page, 0.0, 0.3)

        // somebody gets the line of another, whose camera isn't on yet
        page.runSoon("sit(1, 'dora', 3, 0.4, true); ''")
        page.negotiate(peer)
        peer.has("dora", "cleo")
        val dora = peer.remoteVideos.value[0]
        check(ben.size.value == null) { "Who left still has pictures" }
        coroutineScope {
            val sizes = async(start = CoroutineStart.UNDISPATCHED) {
                mutableListOf<VideoSize?>().also { all -> withTimeoutOrNull(8.seconds) { dora.size.collect(all::add) } }
            }
            delay(2.seconds)
            page.runSoon("start(1); ''")
            dora.hasSize(3)
            check(sizes.await().all { it == null || it == size(3) }) { "The video was somebody else's: ${sizes.await()}" }
        }
        peer.hears(page, 0.4, 0.3)
        check(peer.send("hello") && peer.nextText() == "HELLO") { "The channel doesn't work" }
    }

    /** Shows whoever gets the line of another only from their own first picture on, also in a view that's new */
    @Throws(Exception::class)
    suspend fun showsNobodyUnderAnothersName(page: WebPage, stage: Stage) = inACall(page, people = 1) { peer ->
        page.runSoon("sit(0, 'anna', 0, 0.1); ''")
        page.negotiate(peer)
        val anna = peer.remoteVideos.value.single()
        stage.show(anna, 0)
        stage.shows(corners(0), 0)
        page.runSoon("sit(0, 'ben', 1, 0.1, true); ''")
        page.negotiate(peer)
        val ben = peer.remoteVideos.value.single()
        check(ben.streamId == "ben" && ben.mid == anna.mid) { "It's ${ben.streamId} in ${ben.mid}" }
        stage.show(ben, 1)
        repeat(20) {
            check(stage.seen(1) != corners(0)) { "The video shows who had the line before" }
            delay(100.milliseconds)
        }
        page.runSoon("start(0); ''")
        val seen = mutableSetOf<String>()
        within("the new picture") {
            while (corners(1) !in seen) {
                seen += stage.seen(1)
                delay(20.milliseconds)
            }
        }
        check(corners(0) !in seen) { "The video showed who had the line before" }
        // the view of who left is empty
        check(stage.seen(0) != corners(0) && stage.seen(0) != corners(1)) { "The old view still shows ${stage.seen(0)}" }
    }

    /**
     * Has the app [leave] the screen, for longer than it takes to notice that no pictures come, and [comeBack]: every video goes on by itself,
     * also that of somebody who has another's line and whose pictures start while the app is away, or after that
     */
    @Throws(Exception::class)
    suspend fun goesOnAfterTheBackground(page: WebPage, stage: Stage, leave: suspend () -> Unit, comeBack: suspend () -> Unit) =
        inACall(page, people = 3) { peer ->
            page.runSoon("sit(0, 'anna', 0, 0.1); sit(1, 'ben', 1, 0.1); sit(2, 'ben 2', 1, 0.1); ''")
            page.negotiate(peer)
            peer.remoteVideos.value.forEach { if (it.streamId != "anna") it.hasSize(1) }
            page.runSoon("sit(1, 'cleo', 2, 0.1, true); sit(2, 'dora', 3, 0.1, true); ''")
            page.negotiate(peer)
            peer.has("anna", "cleo", "dora")
            val (anna, cleo, dora) = peer.remoteVideos.value
            listOf(anna, cleo, dora).forEachIndexed { i, track -> stage.show(track, i) }
            stage.shows(corners(0), 0)
            leave()
            delay(2.seconds)
            page.runSoon("start(1); ''")
            delay(5.seconds)
            val away = listOf(anna, cleo, dora).map { it.size.value }
            comeBack()
            page.runSoon("start(2); ''")
            try {
                stage.shows(corners(0), 0)
                stage.shows(corners(2), 1)
                stage.shows(corners(3), 2)
                anna.hasSize(0)
                cleo.hasSize(2)
                dora.hasSize(3)
            } catch (ex: IllegalStateException) {
                throw IllegalStateException("${ex.message}; in the background, the sizes were $away", ex)
            }
        }

    /**
     * Shows the videos of so many [people], nine at most, and plays their voices, all at once. If that fails, it says how many pictures [page] got to send, as old web
     * views stop for a while if the processor is too busy for them.
     */
    @Throws(Exception::class)
    suspend fun takesAWholeCall(page: WebPage, stage: Stage, people: Int = 9) = try {
        showsAWholeCall(page, stage, people)
    } catch (ex: IllegalStateException) {
        throw IllegalStateException("${ex.message}; ${page.progress()}", ex)
    }

    /** Does that */
    private suspend fun showsAWholeCall(page: WebPage, stage: Stage, people: Int) = inACall(page, people) { peer ->
        page.runSoon("for (var i = 0; i < $people; i++) sit(i, 'person ' + i, i, 0.1); ''")
        page.negotiate(peer)
        check(peer.remoteVideos.value.size == people && peer.remoteAudios.value.size == people) {
            "There are ${peer.remoteVideos.value.size}"
        }
        peer.remoteVideos.value.forEachIndexed { i, track -> stage.show(track, i) }
        for ((i, track) in peer.remoteVideos.value.withIndex()) {
            track.hasSize(i)
            stage.shows(corners(i), i)
        }
        peer.playsEvery(people)
        // the videos can be there before the channel is, on a slow emulator
        val from = TimeSource.Monotonic.markNow()
        within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
        println("Open ${from.elapsedNow()} after the videos")
        check(peer.state.value == PeerConnectionState.OPEN) { "The connection is ${peer.state.value}" }
    }

    /** Runs [block] with a connection that receives so many [people], whose offers [page] makes with [SERVER_PAGE], and closes it */
    private suspend fun inACall(page: WebPage, people: Int, block: suspend (PeerConnection) -> Unit) {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig(maxIncoming = people), video = VideoConfig(maxIncoming = people)))
        try {
            page.runSoon(TALKING_PAGE)
            page.runSoon(SERVER_PAGE)
            block(peer)
        } finally {
            peer.close()
        }
    }

    /** Has [peer] answer a new offer of the page */
    private suspend fun WebPage.negotiate(peer: PeerConnection) {
        runSoon("sdp = ''; make(); ''")
        runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(next("sdp")) })}); ''")
    }

    /** Fails unless these are the [names] of those who send audio and video, in that order */
    private fun PeerConnection.has(vararg names: String) {
        val videos = remoteVideos.value.map { it.streamId }
        val audios = remoteAudios.value.map { it.streamId }
        check(videos == names.toList() && audios == names.toList()) { "The videos are of $videos and the voices of $audios" }
    }

    /** Fails unless the voices are as loud as these [levels], in that order, or silent if they can be; says then whether they play, and what [page] sends */
    private suspend fun PeerConnection.hears(page: WebPage, vararg levels: Double) {
        var last = emptyList<AudioStats>()
        try {
            within("the voices") {
                while (true) {
                    last = stats().audioTracks.values.toList()
                    if (last.size == levels.size &&
                        last.zip(levels.toList()).all { (voice, expected) -> voice.level in expected * 0.7..expected * 1.3 }
                    ) {
                        break
                    }
                    delay(100.milliseconds)
                }
            }
        } catch (ex: IllegalStateException) {
            val heard = last.map { "${it.level}, playing: ${it.isPlaying}" }
            val sent = List(2) { page.sends().also { delay(1.seconds) } }
            throw IllegalStateException("${ex.message}; they were at $heard; the page sent $sent, a second apart", ex)
        }
    }

    /** Whether the page's sound runs, and for each person how many packets of their voice went out and how loud it is, if the web view tells */
    private suspend fun WebPage.sends(): String {
        runSoon("count(); ''")
        return next("voices")
    }

    /** How many pictures the page sent of how many it drew meanwhile, and what follows from that */
    private suspend fun WebPage.progress(): String {
        val pictures = try {
            within("the page to say what it sent", limit = 30.seconds) {
                run("pictures = ''; progress(); ''")
                next("pictures")
            }
        } catch (_: IllegalStateException) {
            return "and the page that sends doesn't answer in 30 seconds either (see ROADMAP.md, \"makes every call wait\")"
        }
        val (drawn, sent) = pictures.split(' ').let { it.first().toInt() to it.drop(1).map(String::toInt) }
        // whoever receives can't have more than that, whatever is wrong with them
        val behind = if (sent.min() * 3 <
            drawn
        ) {
            ", so it was behind itself, as on a slow machine (see ROADMAP.md, \"makes every call wait\")"
        } else {
            ""
        }
        return "the page sent $sent pictures of the $drawn it should have$behind"
    }

    /** Fails unless so [many] voices play */
    private suspend fun PeerConnection.playsEvery(many: Int) {
        var voices = emptyList<Boolean>()
        try {
            within("every voice") {
                while (voices.count { it } < many) {
                    voices = stats().audioTracks.values.map { it.isPlaying }
                    delay(200.milliseconds)
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; these play: $voices", ex)
        }
    }

    /** Fails unless there are pictures of the person [number] */
    private suspend fun VideoTrack.hasSize(number: Int) {
        val size = within("the pictures of $streamId") { size.first { it != null } }
        check(size == size(number)) { "The pictures of $streamId are $size" }
    }

    /** Fails unless [corners] get to be seen in the place [index] */
    private suspend fun Stage.shows(corners: String, index: Int) = try {
        within("$corners in the place $index") { while (seen(index) != corners) delay(100.milliseconds) }
    } catch (ex: IllegalStateException) {
        throw IllegalStateException("${ex.message}; the places show ${List(9) { seen(it) }}", ex)
    }

    /** How large the pictures of the person [number] are, which is different for each */
    private fun size(number: Int) = VideoSize(160 + 16 * number, 120)

    /** What the pictures of the person [number] have at their corners */
    private fun corners(number: Int) = (VideoPage.CORNERS + VideoPage.CORNERS).substring(number % 4, number % 4 + 4)

    private companion object {
        /**
         * What a page with [TALKING_PAGE] needs to play a server, with a line for audio and one for video for each seat: `sit` gives one to a
         * person, who sends at once or only after `start` if they wait, `leave` empties it, and `make` has the offer, in which the ids of the
         * streams are the names
         */
        val SERVER_PAGE =
            """
            pc = new RTCPeerConnection({ sdpSemantics: 'unified-plan' });
            use(pc.createDataChannel('data'));
            var seats = [], names = new Map(), voices = '';
            function drawn(number) {
              var canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), frame = 0;
              var colors = ['#f00', '#0f0', '#00f', '#fff'], width = canvas.width = 160 + 16 * number, height = canvas.height = 120;
              setInterval(() => {
                for (var i = 0; i < 4; i++) {
                  pen.fillStyle = colors[(i + number) % 4];
                  pen.fillRect(i % 2 * width / 2, Math.floor(i / 2) * height / 2, width / 2, height / 2);
                }
                pen.fillStyle = '#000';
                pen.fillRect(width * 0.45, frame++ * 4 % height, width * 0.1, height * 0.1);
              }, 100);
              return canvas.captureStream(10).getVideoTracks()[0];
            }
            function voice(gain) {
              var from = context.createOscillator(), quiet = context.createGain(), to = context.createMediaStreamDestination();
              quiet.gain.value = gain;
              from.connect(quiet);
              quiet.connect(to);
              from.start();
              return to.stream.getAudioTracks()[0];
            }
            function sit(seat, name, number, gain, waits) {
              var tracks = [voice(gain), drawn(number)];
              var it = seats[seat] = seats[seat] || { lines: tracks.map((track) => pc.addTransceiver(track.kind, { direction: 'sendonly' })) };
              it.tracks = tracks;
              // iOS's encoder for H.264 can keep the last pictures of one person until the next one starts, and send them then, which no
              // server that only passes them on does
              var all = window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities('video');
              if (all && it.lines[1].setCodecPreferences) it.lines[1].setCodecPreferences(all.codecs.filter((codec) => codec.mimeType === 'video/VP8'));
              it.lines.forEach((line) => { names.set(line, name); line.direction = 'sendonly'; });
              if (waits) return it.lines.forEach((line) => line.sender.replaceTrack(null));
              start(seat);
            }
            function start(seat) { seats[seat].lines.forEach((line, i) => line.sender.replaceTrack(seats[seat].tracks[i]).catch(failed)); }
            function leave(seat) { seats[seat].lines.forEach((line) => { line.direction = 'inactive'; line.sender.replaceTrack(null); }); }
            var pictures = '', since = Date.now();
            // how many pictures of each person there should be by now, at 10 a second, and how many were encoded for each
            function progress() {
              Promise.all(seats.map((it) => it.lines[1].sender.getStats().then((stats) => {
                var encoded = 0;
                stats.forEach((s) => { if (s.type === 'outbound-rtp') encoded = s.framesEncoded || 0; });
                return encoded;
              }))).then((all) => { pictures = [Math.round((Date.now() - since) / 100)].concat(all).join(' '); }).catch(failed);
            }
            function count() {
              voices = '';
              Promise.all(seats.map((it) => it.lines[0].sender.getStats().then((stats) => {
                var packets = 0, level = 'unknown';
                stats.forEach((s) => {
                  if (s.type === 'outbound-rtp') packets = s.packetsSent;
                  if (s.type === 'media-source' && typeof s.audioLevel === 'number') level = s.audioLevel;
                });
                return names.get(it.lines[0]) + ': ' + packets + ' at ' + level;
              }))).then((all) => { voices = context.state + ', ' + all.join(', '); }).catch(failed);
            }
            // the offer as such a server would write it, as a page can't choose the ids of its streams
            function named(text) {
              return text.split(/\r\n(?=m=)/).map((part) => {
                var mid = (/a=mid:(\S+)/.exec(part) || [])[1], line = pc.getTransceivers().find((it) => it.mid === mid);
                if (!line) return part;
                var name = names.get(line).replace(' ', '-');
                return part.replace(/a=msid:\S+/, 'a=msid:' + name).replace(/(a=ssrc:\d+ (?:msid|mslabel):)\S+/g, '${'$'}1' + name);
              }).join('\r\n');
            }
            function make() { pc.createOffer().then(describe).then(() => { sdp = named(sdp); }).catch(failed); }
            ''
            """.trimIndent()
    }
}
