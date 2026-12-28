package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.CameraState
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoCodec
import org.morethansolitaire.tinywebrtc.VideoConfig
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Checks of the app's own pictures with [webRtc], which a web page draws and gets back. Only [givesWayToTheCameraAndTakesItBack] uses a camera, which has to be made up. */
class SendPicturesTests(private val webRtc: TinyWebRtc) {
    /** Sends pictures of other sizes and shapes, as of a phone that's turned, and keeps the last one while the app has no new one */
    @Throws(Exception::class)
    suspend fun sendsPicturesOfAnySize(page: WebPage) = showing(page) { peer ->
        val pictures = listOf(page.picture(320, 240, 0, "jpeg"), page.picture(240, 320, 1, "png"), page.picture(640, 480, 2, "jpeg"))
        for ((picture, shown) in pictures.zip(listOf("320x240 rgbw", "240x320 gbwr", "640x480 bwrg"))) {
            sending(peer, picture) { page.shows(shown) }
        }
        // one series with all of them, of which the last one stays
        coroutineScope {
            val left = ArrayDeque(pictures + pictures.first())
            val sending = launch { peer.sendPictures { left.removeFirstOrNull() ?: awaitCancellation() } }
            page.shows("320x240 rgbw")
            val before = page.decoded()
            // far longer than the 3 seconds after which the other side would take it that there are none
            delay(5.seconds)
            val more = page.decoded() - before
            check(more >= 3) { "Only $more pictures came in 5 seconds" }
            page.shows("320x240 rgbw")
            sending.cancelAndJoin()
        }
    }

    /**
     * Sends pictures larger than 720 by 1280 in their own size: a phone's screen, upright and turned, and one that stays. It says with which codec, as iOS now and then takes another one than
     * H.264 by itself. Whoever calls this has to see that the library didn't warn, as then its encoder gave nothing until the library took another one.
     */
    @Throws(Exception::class)
    suspend fun sendsLargePictures(page: WebPage) {
        for ((width, height) in listOf(1080 to 1920, 1080 to 2400, 1920 to 1080)) {
            for (isStill in listOf(false, true)) {
                // the page offers half of them
                showing(page, isOffering = !isStill) { peer ->
                    val picture = page.picture(width, height, 0, "jpeg")
                    val start = TimeSource.Monotonic.markNow()
                    var isGiven = false
                    coroutineScope {
                        val sending = launch {
                            peer.sendPictures {
                                if (isStill &&
                                    isGiven
                                ) {
                                    awaitCancellation()
                                } else {
                                    picture.also { delay(50.milliseconds) }.also { isGiven = true }
                                }
                            }
                        }
                        page.shows("${width}x$height rgbw")
                        val took = start.elapsedNow().inWholeMilliseconds
                        println(
                            "${if (isStill) "One picture" else "Pictures"} of $width by $height came after $took ms, with ${peer.stats().videoCodec}",
                        )
                        sending.cancelAndJoin()
                    }
                }
            }
        }
    }

    /** Films with a made-up camera of 1920 by 1080 until its picture had the time to grow to that, which has to go on coming. About the codec, see [sendsLargePictures]. */
    @Throws(Exception::class)
    suspend fun goesOnWithALargeCamera(page: WebPage) = showing(page, VideoConfig(camera = true)) { peer ->
        within("the camera") { peer.startCamera(CameraConfig(width = 1920, height = 1080)) }
        page.showsSomebody()
        repeat(8) {
            val before = page.decoded()
            delay(5.seconds)
            val more = page.decoded() - before
            println("$more pictures in 5 seconds, ${page.seen()}, with ${peer.stats().videoCodec}")
            check(more >= 10) { "Only $more pictures came in 5 seconds, after ${it * 5}" }
        }
    }

    /** Goes on with another codec by itself if iOS's encoder gives nothing, as of a picture that's too large for H.264 */
    @Throws(Exception::class)
    suspend fun sendsWhatIsTooLargeForH264(page: WebPage) = showing(page) { peer ->
        sending(peer, page.picture(3200, 3200, 0, "jpeg")) {
            page.shows("3200x3200 rgbw")
            val codec = peer.stats().videoCodec
            check(codec != null && codec != VideoCodec.H264) { "It's sent with $codec" }
        }
    }

    /** Sends no H.265 to a page that likes it best, as iOS's web view never sends a whole picture with it */
    @Throws(Exception::class)
    suspend fun sendsNoH265(page: WebPage) = showing(page, isOffering = false, codec = "H265") { peer ->
        check("H265/90000" in page.runSoon("pc.localDescription.sdp")) { "This web view has no H.265 to leave out" }
        sending(peer, page.picture(640, 480, 0, "jpeg")) {
            page.shows("640x480 rgbw")
            val sent = page.next("codec().then((it) => { usedCodec = it; }).catch(failed); usedCodec")
            check(sent in listOf("video/H264", "video/VP8")) { "It's sent with $sent" }
        }
    }

    /** Sends what [next] gives, and fails unless [page] gets to show [what] */
    @Throws(Exception::class)
    suspend fun sends(page: WebPage, what: String, next: suspend () -> ByteArray) = showing(page) { peer ->
        coroutineScope {
            val sending = launch { peer.sendPictures(next) }
            page.shows(what)
            sending.cancelAndJoin()
        }
    }

    /** Has [start] send pictures, fails unless [page] gets to show [what], and unless that's over after [end] */
    suspend fun shares(page: WebPage, what: String, start: suspend CoroutineScope.(PeerConnection) -> Job, end: suspend () -> Unit) =
        showing(page) { peer ->
            coroutineScope {
                val sharing = start(peer)
                page.shows(what)
                end()
                within("the end", limit = 10.seconds) { sharing.join() }
                check(peer.state.value == PeerConnectionState.OPEN) { "The connection is ${peer.state.value}" }
            }
        }

    /** Goes on while the app isn't on screen, once [leave] took it away, as when another app's screen is shared */
    @Throws(Exception::class)
    suspend fun goesOnInTheBackground(page: WebPage, leave: suspend () -> Unit) = showing(page) { peer ->
        val pictures = listOf(page.picture(720, 1280, 0, "jpeg"), page.picture(1280, 720, 1, "jpeg"))
        var turned = false
        coroutineScope {
            val sending = launch { peer.sendPictures { pictures[if (turned) 1 else 0].also { delay(50.milliseconds) } } }
            page.shows("720x1280 rgbw")
            leave()
            delay(8.seconds)
            val before = page.decoded()
            delay(5.seconds)
            val more = page.decoded() - before
            check(more >= 10) { "Only $more pictures came in 5 seconds" }
            // what it shows is new, not from before
            turned = true
            page.shows("1280x720 gbwr")
            sending.cancelAndJoin()
        }
    }

    /** Refuses what isn't a picture or is too large, passes on what the app throws, and works again after each */
    @Throws(Exception::class)
    suspend fun refusesWhatIsNoPicture(page: WebPage) = showing(page) { peer ->
        val good = page.picture(320, 240, 0, "jpeg")
        val script = "<svg xmlns='http://www.w3.org/2000/svg' width='9' height='9'><script>window.broken = 1</script></svg>"
        val bad =
            listOf(
                "not a picture".encodeToByteArray(),
                ByteArray(0),
                good.copyOf(100),
                script.encodeToByteArray(),
                // not even waited for, as a web view may not have a canvas this large
                Base64.decode(page.runSoon("drawn(5000, 4000, 0, 'jpeg')")),
            )
        for (bytes in bad) {
            // as the first one, and after others
            failure { peer.sendPictures { bytes } }
            var number = 0
            failure { peer.sendPictures { if (number++ < 2) good else bytes } }
            check(peer.state.value == PeerConnectionState.OPEN) { "It's ${peer.state.value}" }
        }
        val thrown = runCatching { peer.sendPictures { throw IllegalStateException("mine") } }.exceptionOrNull()
        check(thrown is IllegalStateException && thrown.message == "mine") { "It threw $thrown" }
        sending(peer, good) { page.shows("320x240 rgbw") }
    }

    /** Returns when the connection closes, though the app is still making a picture, and when another one takes its place */
    @Throws(Exception::class)
    suspend fun endsWithTheConnection(page: WebPage) = showing(page) { peer ->
        val (first, second) = listOf(page.picture(320, 240, 0, "jpeg"), page.picture(320, 240, 1, "jpeg"))
        coroutineScope {
            val before = async { peer.sendPictures { first.also { delay(100.milliseconds) } } }
            page.shows("320x240 rgbw")
            var given = false
            val after = async { peer.sendPictures { if (given) awaitCancellation() else second.also { given = true } } }
            within("the first ones to end") { before.await() }
            page.shows("320x240 gbwr")
            peer.close()
            within("the end", limit = 5.seconds) { after.await() }
        }
        // there's nothing left to send them to
        within("the end") { peer.sendPictures { first } }
    }

    /** Sends nothing but black once the connection closes, though what was sent in the channel still goes out, all of it */
    @Throws(Exception::class)
    suspend fun endsBeforeTheLastMessage(page: WebPage) = showing(page) { peer ->
        val picture = page.picture(320, 240, 0, "jpeg")
        page.runSoon("got = 0; ''")
        coroutineScope {
            val sending = async { peer.sendPictures { picture.also { delay(30.milliseconds) } } }
            page.shows("320x240 rgbw")
            val text = "x".repeat(60_000)
            repeat(MESSAGES) { check(peer.send(text)) { "Not sent" } }
            peer.close()
            within("the end", limit = 2.seconds) { sending.await() }
            // while the messages still go out
            page.goesBlack("a connection that closes")
            page.getsAll(MESSAGES)
        }
    }

    /** Sends nothing to a side that takes no video */
    @Throws(Exception::class)
    suspend fun isRefusedIfNobodyLooks(page: WebPage) {
        page.runSoon(TALKING_PAGE)
        page.runSoon(SCREEN_PAGE)
        val picture = page.picture(320, 240, 0, "jpeg")
        webRtc.connected(offeringConfig = PeerConfig(video = VideoConfig(pictures = true))) { offering, answering ->
            val refusal = runCatching { within("the refusal") { offering.sendPictures { picture } } }.exceptionOrNull()
            check(refusal is PeerConnectionException && "takes no video" in refusal.message.orEmpty()) { "It ended with $refusal" }
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
        }
    }

    /** Of the camera and the pictures, the one that starts last is sent */
    @Throws(Exception::class)
    suspend fun givesWayToTheCameraAndTakesItBack(page: WebPage) = showing(page, VideoConfig(camera = true, pictures = true)) { peer ->
        val picture = page.picture(320, 240, 0, "jpeg")
        coroutineScope {
            val sending = async { peer.sendPictures { picture.also { delay(50.milliseconds) } } }
            page.shows("320x240 rgbw")
            // which has nothing to stop
            peer.stopCamera()
            delay(500.milliseconds)
            check(sending.isActive) { "The pictures ended" }
            within("the camera") { peer.startCamera(CameraConfig(width = 640, height = 480)) }
            within("the pictures to end") { sending.await() }
        }
        within("the camera to be seen") { while (page.seen().startsWith("320x240")) delay(100.milliseconds) }
        check(peer.camera.value == CameraState.ON) { "It's ${peer.camera.value}" }
        sending(peer, picture) {
            page.shows("320x240 rgbw")
            check(peer.camera.value == CameraState.OFF && peer.localVideo.value == null) { "It's ${peer.camera.value}" }
        }
    }

    /**
     * Has the other side see black, and nobody's last picture, whenever the pictures end: right after the first one, while they go on, and with each codec that the web view has. New ones can start while
     * black is still sent, and after it nothing is.
     */
    @Throws(Exception::class)
    suspend fun leavesNoPictureBehind(page: WebPage) {
        val codecs = webRtc.mediaSupport().sentVideo.ifEmpty { listOf(null) }
        for (codec in codecs) {
            showing(page, VideoConfig(pictures = true, codecs = listOfNotNull(codec).ifEmpty { null })) { peer ->
                val picture = page.picture(320, 240, 0, "jpeg")
                repeat(2) {
                    sending(peer, picture) { page.shows("320x240 rgbw") }
                    page.goesBlack("pictures with $codec, at once")
                }
                sending(peer, picture) { delay(3.seconds) }
                page.goesBlack("pictures with $codec")
                if (codec != codecs.first()) return@showing
                // an old web view only hears of the network now and then, and goes on until it does
                within("the black pictures to end", limit = 25.seconds) {
                    var before = -1
                    while (before != page.decoded().also { before = it }) delay(2.seconds)
                }
                check(page.seen().endsWith("black")) { "It shows ${page.seen()}" }
            }
        }
    }

    /** Does the same with a made-up camera, which is off at once, also if the app stops it twice; and once [leave] took the app off the screen, until [comeBack], unless [leave] is null */
    @Throws(Exception::class)
    suspend fun leavesNobodyBehind(page: WebPage, leave: (suspend () -> Unit)?, comeBack: suspend () -> Unit = {}) =
        showing(page, VideoConfig(camera = true)) { peer ->
            for (time in listOf(0.seconds, 3.seconds)) {
                within("the camera") { peer.startCamera(CameraConfig(width = 640, height = 480)) }
                page.showsSomebody()
                delay(time)
                peer.stopCamera()
                peer.stopCamera()
                page.goesBlack("the camera after $time")
            }
            if (leave == null) return@showing
            within("the camera") { peer.startCamera(CameraConfig(width = 640, height = 480)) }
            page.showsSomebody()
            leave()
            page.goesBlack("the camera of an app that left")
            delay(6.seconds)
            check(page.seen().endsWith("black")) { "It shows ${page.seen()}" }
            comeBack()
            page.showsSomebody()
        }

    /** Has the other side see black after a network that loses everything when the pictures end, and on one that loses a lot */
    @Throws(Exception::class)
    suspend fun leavesNoPictureBehindOnABadNetwork(page: WebPage, newNetwork: () -> Network) {
        for (isDown in listOf(true, false)) {
            val network = newNetwork()
            try {
                showing(page, through = network) { peer ->
                    sending(peer, page.picture(320, 240, 0, "jpeg")) {
                        page.shows("320x240 rgbw")
                        network.line.isDown = isDown
                        if (!isDown) network.line.lost = 25
                    }
                    if (isDown) {
                        // the picture stays meanwhile, as nothing gets there
                        delay(4.seconds)
                        network.line.isDown = false
                    }
                    page.goesBlack(if (isDown) "pictures after an outage" else "pictures on a bad network", limit = 20.seconds)
                }
            } finally {
                network.close()
            }
        }
    }

    /** This description of a side that can only be reached at [address] and [port], in all of its lines */
    private fun String.onlyAt(address: String, port: Int): String = trimEnd().lines()
        .filterNot { it.startsWith("a=candidate:") }
        .flatMap { if (it.startsWith("a=ice-pwd:")) listOf(it, "a=candidate:1 1 udp 2122260223 $address $port typ host") else listOf(it) }
        .joinToString("\r\n", postfix = "\r\n")

    /** Waits until all of what the page shows is black, and says how long that took */
    private suspend fun WebPage.goesBlack(what: String, limit: Duration = 5.seconds) {
        val start = TimeSource.Monotonic.markNow()
        var last = ""
        while (!last.endsWith("black")) {
            check(start.elapsedNow() < limit) { "It still shows $last $limit after the end of $what" }
            last = seen()
            delay(30.milliseconds)
        }
        println("Black ${start.elapsedNow().inWholeMilliseconds} ms after the end of $what")
    }

    /** Waits until the page shows a picture that isn't black */
    private suspend fun WebPage.showsSomebody() = within("somebody") {
        while (seen().let { it == "nothing" || it.endsWith("black") }) delay(50.milliseconds)
    }

    /** Runs [block] while [peer] sends [picture] again and again */
    private suspend fun sending(peer: PeerConnection, picture: ByteArray, block: suspend CoroutineScope.() -> Unit) = coroutineScope {
        val sending = launch { peer.sendPictures { picture.also { delay(50.milliseconds) } } }
        block()
        sending.cancelAndJoin()
    }

    /** Runs [block] with a connection that can send this [video], which [page] shows, which only goes [through] this network if there's one, and for which the page makes the offer unless this side [isOffering] */
    private suspend fun showing(
        page: WebPage,
        video: VideoConfig = VideoConfig(pictures = true),
        through: Network? = null,
        isOffering: Boolean = true,
        codec: String = "",
        block: suspend (PeerConnection) -> Unit,
    ) {
        page.runSoon(TALKING_PAGE)
        page.runSoon(SCREEN_PAGE)
        val peer = webRtc.connect(PeerConfig(video = video))
        try {
            if (isOffering) {
                val offer = within("the offer") { peer.createOffer() }
                page.runSoon("take(${inPage(through?.let { offer.onlyAt(it.address, it.offeringPort) } ?: offer)}); ''")
                val answer = page.next("sdp")
                peer.acceptAnswer(through?.let { answer.onlyAt(it.address, it.answeringPort) } ?: answer)
            } else {
                page.runSoon(
                    "use(pc.createDataChannel('data')); like(pc.addTransceiver('video', { direction: 'recvonly' }), '$codec'); pc.createOffer().then(describe).catch(failed); ''",
                )
                val offer = page.next("sdp")
                page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(offer) })}); ''")
            }
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            block(peer)
        } finally {
            peer.close()
        }
    }

    /** A picture this large of the [type] jpeg or png, whose corners are [VideoPage.CORNERS] moved on by [turn] */
    private suspend fun WebPage.picture(width: Int, height: Int, turn: Int, type: String): ByteArray =
        drawnPicture { runSoon("drawn($width, $height, $turn, '$type')") }

    /** What the page shows: the size, and the colors of the corners, or `black` if all of it is */
    private suspend fun WebPage.seen(): String = runSoon("seen()")

    /** Fails unless the page gets to show [what] */
    private suspend fun WebPage.shows(what: String) {
        var last = ""
        try {
            within(what, limit = 30.seconds) {
                while (last != what) {
                    last = seen()
                    delay(50.milliseconds)
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; it shows $last", ex)
        }
    }

    /** How many pictures the page got */
    private suspend fun WebPage.decoded(): Int {
        runSoon("decoded(); ''")
        return next("pictures").toInt()
    }

    private companion object {
        /** How many messages of 60 KB wait when a connection closes, which are 12 MB */
        const val MESSAGES = 200

        /** What a page with [TALKING_PAGE] needs to show a video, and to make pictures */
        val SCREEN_PAGE =
            """
            add = () => {};
            var got = 0;
            pc.ondatachannel = (e) => { e.channel.onmessage = () => { got++; }; };
            var shownVideo = document.createElement('video'), pictures = '';
            shownVideo.muted = true;
            shownVideo.setAttribute('playsinline', '');
            document.body.appendChild(shownVideo);
            pc.ontrack = (e) => { shownVideo.srcObject = new MediaStream([e.track]); shownVideo.play().catch(() => {}); };
            function drawn(width, height, turn, type) {
              var canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), colors = ['#f00', '#0f0', '#00f', '#fff'];
              canvas.width = width;
              canvas.height = height;
              for (var i = 0; i < 4; i++) {
                pen.fillStyle = colors[(i + turn) % 4];
                pen.fillRect(i % 2 * width / 2, Math.floor(i / 2) * height / 2, width / 2, height / 2);
              }
              return canvas.toDataURL('image/' + type, 0.8).split(',')[1];
            }
            function seen() {
              if (!shownVideo.videoWidth) return 'nothing';
              var canvas = document.createElement('canvas'), pen = canvas.getContext('2d');
              canvas.width = canvas.height = 40;
              pen.drawImage(shownVideo, 0, 0, 40, 40);
              if (pen.getImageData(0, 0, 40, 40).data.every((it, i) => i % 4 === 3 || it < 60)) return shownVideo.videoWidth + 'x' + shownVideo.videoHeight + ' black';
              return shownVideo.videoWidth + 'x' + shownVideo.videoHeight + ' ' + [[8, 10], [32, 10], [8, 30], [32, 30]].map((at) => {
                var p = pen.getImageData(at[0], at[1], 1, 1).data, r = p[0] > 150, g = p[1] > 150, b = p[2] > 150;
                return r && g && b ? 'w' : r && !g && !b ? 'r' : g && !r && !b ? 'g' : b && !r && !g ? 'b' : '?';
              }).join('');
            }
            // offers this codec first in a line, if it's one
            function like(line, name) {
              if (!name) return;
              var all = RTCRtpReceiver.getCapabilities('video').codecs, isIt = (it) => it.mimeType === 'video/' + name;
              line.setCodecPreferences(all.filter(isIt).concat(all.filter((it) => !isIt(it))));
            }
            // what the pictures came with
            var usedCodec = '';
            function codec() {
              return pc.getStats().then((all) => {
                var used = '';
                all.forEach((s) => { if (s.type === 'inbound-rtp' && s.kind === 'video' && s.codecId) used = all.get(s.codecId).mimeType; });
                return used;
              });
            }
            function decoded() {
              pictures = '';
              pc.getStats().then((all) => {
                var count = 0;
                all.forEach((s) => { if (s.type === 'inbound-rtp' && (s.kind || s.mediaType) === 'video') count += s.framesDecoded || 0; });
                pictures = String(count);
              }).catch(failed);
            }
            ''
            """.trimIndent()
    }
}
