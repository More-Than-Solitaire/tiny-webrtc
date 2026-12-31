package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.AudioCodec
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.MicrophoneState
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Checks of the app's own sound with [webRtc]: tones that a web page gets and measures. Neither side plays anything. Only
 * [goesOnBesideTheMicrophone] opens one, which has to be made up. If a tone doesn't come, [pages] says what the sound of each page there is does.
 */
class SendSoundTests(
    private val webRtc: TinyWebRtc,
    private val newNetwork: () -> Network,
    private val pages: suspend () -> String = { "" },
) {
    /** Sends blocks of any length at any rate, at the right pitch and without breaking off, also one that's far longer than what's under way */
    @Throws(Exception::class)
    suspend fun sendsSoundAtAnyRate(page: WebPage) = listening(page) { peer ->
        for ((rate, size, hertz) in listOf(
            Triple(48_000, 960, 1000),
            Triple(44_100, 2_205, 2000),
            Triple(8_000, 808, 1000),
            Triple(96_000, 480_000, 2000),
        )) {
            sending(peer, rate, tone(rate, size, hertz)) {
                page.hears(hertz)
                // the start may break off
                delay(1.seconds)
                page.runSoon("silent = 0; ''")
                delay(3.seconds)
                val silent = page.runSoon("String(Math.round(silent))").toInt()
                // a slow emulator can be late now and then
                check(silent < 600) { "$silent of 3000 ms were silent, with blocks of $size at $rate" }
            }
        }
    }

    /**
     * Has [start] send the sound of the device, on which a tone at 1000 Hz plays, and fails unless [page] hears that if it says so, and nothing if not, and
     * unless that's over after [end]
     */
    suspend fun shares(page: WebPage, start: suspend CoroutineScope.(PeerConnection, isHeard: Boolean) -> Job, end: () -> Unit) =
        listening(page) { peer ->
            coroutineScope {
                val heard = start(peer, true)
                page.hears(1000)
                heard.cancelAndJoin()
                page.hearsNothing()
                val unheard = start(peer, false)
                delay(3.seconds)
                page.hearsNothing()
                check(unheard.isActive) { "It isn't shared any more" }
                end()
                within("the end", limit = 10.seconds) { unheard.join() }
                check(!unheard.isCancelled && peer.state.value == PeerConnectionState.OPEN) {
                    "It failed, and the connection is ${peer.state.value}"
                }
            }
        }

    /** Goes on while the app isn't on screen, once [leave] took it away */
    @Throws(Exception::class)
    suspend fun goesOnInTheBackground(page: WebPage, leave: suspend () -> Unit) = listening(page) { peer ->
        sending(peer, 48_000, tone(48_000, 4_800, 1000)) {
            page.hears(1000)
            leave()
            delay(8.seconds)
        }
        // what it hears is new, not from before
        sending(peer, 48_000, tone(48_000, 4_800, 2000)) { page.hears(2000) }
    }

    /** Goes together with the microphone, whichever starts first, and leaves it on when it ends, without a pause in what's sent */
    @Throws(Exception::class)
    suspend fun goesOnBesideTheMicrophone(page: WebPage) = listening(page, AudioConfig(microphone = true, sound = true)) { peer ->
        val block = tone(48_000, 4_800, 1000)
        within("the microphone") { peer.startMicrophone() }
        page.gets("audio")
        coroutineScope {
            val watching = async {
                repeat(3) { page.gets("audio") }
                check(peer.microphone.value == MicrophoneState.ON) { "It's ${peer.microphone.value}" }
            }
            sending(peer, 48_000, block) { page.hears(1000) }
            watching.await()
        }
        page.gets("audio")
        page.hearsNothing()
        check(peer.microphone.value == MicrophoneState.ON) { "It's ${peer.microphone.value}" }
        peer.stopMicrophone()
        sending(peer, 48_000, block) {
            page.hears(1000)
            within("the microphone during the sound") { peer.startMicrophone() }
            delay(1.seconds)
            page.hears(1000)
            peer.stopMicrophone()
            delay(1.seconds)
            page.hears(1000)
        }
    }

    /**
     * Goes on once another connection that plays what [other] sends is closed, where the system lets one page be heard at a time, and also while it's heard, unless there's the [microphone] too.
     * Only on iOS.
     */
    @Throws(Exception::class)
    suspend fun goesOnAfterAnotherIsHeard(page: WebPage, other: WebPage, microphone: Boolean) =
        listening(page, AudioConfig(microphone = microphone, sound = true)) { peer ->
            if (microphone) within("the microphone") { peer.startMicrophone() }
            sending(peer, 48_000, tone(48_000, 4_800, 1000)) {
                page.hears(1000)
                val heard = webRtc.connect(PeerConfig(audio = AudioConfig()))
                try {
                    other.runSoon(TALKING_PAGE)
                    other.runSoon("make(); ''")
                    other.runSoon("accept(${inPage(within("the answer") { heard.acceptOffer(other.next("sdp")) })}); ''")
                    heard.audio("the other one") { it.isPlaying && it.level > 0.005 }
                    delay(2.seconds)
                    if (!microphone) page.hears(1000)
                    heard.audio("that the other one is still heard") { it.isPlaying }
                } finally {
                    heard.close()
                }
                delay(2.seconds)
                page.hears(1000)
            }
        }

    /** Goes together with the app's own pictures, and in one stream with them if [isOneStream], which the other side's WebRTC keeps together */
    @Throws(Exception::class)
    suspend fun goesWithPictures(page: WebPage, isOneStream: Boolean, picture: suspend () -> ByteArray) =
        listening(page, video = VideoConfig(pictures = true)) { peer ->
            coroutineScope {
                val pictures = launch { peer.sendPictures { picture().also { delay(50.milliseconds) } } }
                sending(peer, 48_000, tone(48_000, 4_800, 1000)) {
                    page.hears(1000)
                    page.gets("video")
                    val (audio, video) = page.runSoon("streams.audio + ' ' + streams.video").split(' ')
                    // Chrome 69 says default for none
                    check((audio == video && audio != "default") == isOneStream) { "The streams are $audio and $video" }
                }
                pictures.cancelAndJoin()
            }
        }

    /** Gives sound with much in it more bits than a voice, once the other side said that nothing gets lost, and none of them to what comes after it */
    @Throws(Exception::class)
    suspend fun hasBitsForMusic(page: WebPage) = listening(page) { peer ->
        // 40 tones at once
        val block = ShortArray(4_800) { at -> (1..40).sumOf { sin(2 * PI * (it * 250) * at / 48_000 + it * it) * 700 }.toInt().toShort() }
        sending(peer, 48_000, block) {
            delay(3.seconds)
            val before = page.kbits()
            check(before in 10..60) { "It starts with $before kbit/s" }
            within("more bits") { while (page.kbits() < 90) delay(1.seconds) }
        }
        sending(peer, 48_000, block) {
            delay(3.seconds)
            val after = page.kbits()
            check(after in 10..60) { "It starts again with $after kbit/s" }
        }
    }

    /** How many kilobits of sound a second the page gets, over 2 seconds */
    private suspend fun WebPage.kbits(): Int {
        runSoon("arrived = ''; measure(); ''")
        return next("arrived").toInt()
    }

    /** Refuses a rate no web view takes, passes on what the app throws, skips empty blocks, and works again after each */
    @Throws(Exception::class)
    suspend fun refusesWhatIsNoSound(page: WebPage) = listening(page) { peer ->
        for (rate in listOf(0, 7_999, 96_001)) {
            val refusal = runCatching { peer.sendSound(rate) { ShortArray(100) } }.exceptionOrNull()
            check(refusal is IllegalArgumentException) { "At $rate, it ended with $refusal" }
        }
        // the app's source is gone
        val source = Channel<ShortArray>(3)
        repeat(3) { source.send(ShortArray(960)) }
        coroutineScope {
            val sending = async { peer.sendSound { source.receive() } }
            delay(500.milliseconds)
            check(sending.isActive) { "It ended while the app could still have some" }
            source.cancel()
            within("the end of the source") { sending.await() }
        }
        var given = 0
        val thrown = runCatching {
            peer.sendSound {
                if (given++ <
                    3
                ) {
                    ShortArray(960)
                } else {
                    throw IllegalStateException("mine")
                }
            }
        }.exceptionOrNull()
        check(thrown is IllegalStateException && thrown.message == "mine") { "It threw $thrown" }
        coroutineScope {
            val nothing = launch { peer.sendSound { ShortArray(0) } }
            delay(500.milliseconds)
            within("the end of nothing") { nothing.cancelAndJoin() }
        }
        check(peer.state.value == PeerConnectionState.OPEN) { "It's ${peer.state.value}" }
        val block = tone(48_000, 960, 1000)
        sending(peer, 48_000, block, { if (given++ % 2 == 0) ShortArray(0) else block }) { page.hears(1000) }
    }

    /** Returns when the connection closes, though the app has nothing to give yet, and when other sound takes its place */
    @Throws(Exception::class)
    suspend fun endsWithTheConnection(page: WebPage) = listening(page) { peer ->
        val (low, high) = listOf(tone(48_000, 4_800, 1000), tone(48_000, 4_800, 2000))
        coroutineScope {
            val before = async { peer.sendSound { low } }
            page.hears(1000)
            var given = 0
            val after = async { peer.sendSound { if (given++ < 20) high else awaitCancellation() } }
            within("the first one to end") { before.await() }
            page.hears(2000)
            peer.close()
            within("the end", limit = 5.seconds) { after.await() }
        }
        // there's nothing left to send it to
        within("the end") { peer.sendSound { low } }
    }

    /** Sends no more sound once the connection closes, though what was sent in the channel still goes out, all of it */
    @Throws(Exception::class)
    suspend fun endsBeforeTheLastMessage(page: WebPage) = listening(page) { peer ->
        val block = tone(48_000, 4_800, 1000)
        page.runSoon("got = 0; ''")
        coroutineScope {
            val sending = async { peer.sendSound { block } }
            page.hears(1000)
            val text = "x".repeat(60_000)
            repeat(MESSAGES) { check(peer.send(text)) { "Not sent" } }
            peer.close()
            within("the end", limit = 2.seconds) { sending.await() }
            // what was on its way
            delay(1.seconds)
            page.hearsNothing()
            page.getsAll(MESSAGES)
        }
    }

    /** Sends nothing to a side that takes no audio */
    @Throws(Exception::class)
    suspend fun isRefusedIfNobodyListens() =
        webRtc.connected(offeringConfig = PeerConfig(audio = AudioConfig(sound = true))) { offering, answering ->
            val refusal = runCatching { within("the refusal") { offering.sendSound { ShortArray(960) } } }.exceptionOrNull()
            check(refusal is PeerConnectionException && "takes no audio" in refusal.message.orEmpty()) { "It ended with $refusal" }
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
        }

    /** Runs [block] while [peer] sends what [next] gives, [samples] again and again by default */
    private suspend fun sending(
        peer: PeerConnection,
        rate: Int,
        samples: ShortArray,
        next: suspend () -> ShortArray = { samples },
        block: suspend CoroutineScope.() -> Unit,
    ) = coroutineScope {
        val sending = launch { peer.sendSound(rate, next) }
        block()
        sending.cancelAndJoin()
    }

    /** Runs [block] with a connection to [page] that can send [audio], and [video] if there's one, and [answers] the page's offer or makes one, which only goes [through] this network if there's one */
    private suspend fun listening(
        page: WebPage,
        audio: AudioConfig = AudioConfig(sound = true),
        video: VideoConfig? = null,
        answers: Boolean = false,
        through: Network? = null,
        block: suspend (PeerConnection) -> Unit,
    ) {
        page.runSoon(TALKING_PAGE)
        page.runSoon(EAR_PAGE)
        val peer = webRtc.connect(PeerConfig(audio = audio, video = video))
        try {
            if (answers) {
                page.runSoon("add = () => pc.addTrack(out.stream.getAudioTracks()[0], out.stream); make(); ''")
                page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
            } else {
                val offer = within("the offer") { peer.createOffer() }
                page.runSoon("take(${inPage(through?.let { offer.onlyAt(it.address, it.offeringPort) } ?: offer)}); ''")
                val answer = page.next("sdp")
                peer.acceptAnswer(through?.let { answer.onlyAt(it.address, it.answeringPort) } ?: answer)
            }
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            block(peer)
        } finally {
            peer.close()
        }
    }

    /** Sends dial tones, in turn, with nothing else beside them, and ends them at once when the app does */
    @Throws(Exception::class)
    suspend fun sendsDialTones(page: WebPage) {
        val network = newNetwork()
        try {
            listening(page, AudioConfig(tones = true), through = network) { peer ->
                page.getsDialTones("5D*1", network) {
                    val start = TimeSource.Monotonic.markNow()
                    coroutineScope {
                        // at once, as on iOS the one after it could otherwise be first, on another thread
                        val sending =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                peer.sendTones("5,D*", duration = 1.seconds, gap = 500.milliseconds)
                            }
                        val next = launch { peer.sendTones("1", duration = 1.seconds) }
                        sending.join()
                        val time = start.elapsedNow()
                        check(time > 6.seconds) { "They took only $time" }
                        next.join()
                    }
                }
                page.hearsNothing()
                page.notesDialTones()
                coroutineScope {
                    val cancelled = launch { peer.sendTones("5".repeat(20), duration = 1.seconds) }
                    page.heardDialTones("5")
                    cancelled.cancelAndJoin()
                }
                page.hearsNothing()
                page.getsDialTones("08", network) { peer.sendTones("08", duration = 1.seconds) }
                page.heardThemFor(2.seconds)
                check(peer.state.value == PeerConnectionState.OPEN) { "The connection is ${peer.state.value}" }
            }
        } finally {
            network.close()
        }
    }

    /** Sends dial tones that the other side hears for as long as asked, also short ones, which web views sent for a sixth of it */
    @Throws(Exception::class)
    suspend fun sendsDialTonesOfTheRightLength(page: WebPage) {
        // web views choose the tones differently on the side that answers
        for (answers in listOf(false, true)) {
            listening(page, AudioConfig(tones = true), answers = answers) { peer ->
                val heard = page.lengthOfDialTones(peer)
                println("A dial tone of 100 ms is heard for $heard from the side that ${if (answers) "answers" else "offers"}")
                // from Chrome 69 to 159 it was 121 to 139 ms, and 47 to 56 with the tones they choose themselves
                check(heard in 70.milliseconds..200.milliseconds) { "The page hears a dial tone of 100 ms for $heard" }
            }
        }
    }

    /** Sends dial tones after others, with a pause that takes a WebRTC that receives them out of step if no sound goes out meanwhile, so that it cuts them */
    @Throws(Exception::class)
    suspend fun sendsDialTonesAfterAPause(page: WebPage) = listening(page, AudioConfig(tones = true)) { peer ->
        val heard = List(4) {
            page.notesDialTones()
            peer.sendTones("08", duration = 500.milliseconds, gap = 200.milliseconds)
            delay(1300.milliseconds)
            page.runSoon("String(Math.round(loud))").toInt().milliseconds
        }
        println("Dial tones of 1 s are heard for $heard after pauses")
        check(heard.fold(Duration.ZERO, Duration::plus) in 3400.milliseconds..5.seconds) { "The page hears dial tones of 1 s for $heard" }
    }

    /** How long the page hears each of 10 dial tones of 100 ms from [peer], on average; takes a second more than they do */
    private suspend fun WebPage.lengthOfDialTones(peer: PeerConnection): Duration {
        notesDialTones()
        peer.sendTones("1234567890", duration = 100.milliseconds, gap = 150.milliseconds)
        // the last one may still be on its way
        delay(1.seconds)
        return runSoon("String(Math.round(loud))").toInt().milliseconds / 10
    }

    /** Sends them beside the app's own sound, which goes on after them, and with a codec that telephones have */
    @Throws(Exception::class)
    suspend fun sendsDialTonesBesideSound(page: WebPage) =
        listening(page, AudioConfig(sound = true, tones = true, codecs = listOf(AudioCodec.PCMU))) { peer ->
            sending(peer, 48_000, tone(48_000, 960, 1000)) {
                page.hears(1000)
                page.notesDialTones()
                peer.sendTones("59", duration = 1.seconds)
                page.heardDialTones("59")
                page.heardThemFor(2.seconds)
                page.hears(1000)
                check(peer.stats().audioCodec == AudioCodec.PCMU) { "It sends with ${peer.stats().audioCodec}" }
            }
        }

    /**
     * Fails unless [send] sends these [tones] of a second each through [network], and the page hears them. If it misses some that went out as they should,
     * they're sent once more, as web views do that now and then: in iOS's simulator 3 of 1,800.
     */
    private suspend fun WebPage.getsDialTones(tones: String, network: Network, send: suspend () -> Unit) {
        val kinds = Regex("a=rtpmap:(\\d+) telephone-event").findAll(runSoon("pc.localDescription.sdp")).map {
            it.groupValues[1].toInt()
        }.toSet()
        for (isLast in listOf(false, true)) {
            val packets = Channel<RtpHeader>(Channel.UNLIMITED)
            network.line.watch = { packets.trySend(it) }
            notesDialTones()
            send()
            within("the sound after ${tones.length} dial tones") { packets.haveDialTones(tones.length, kinds) }
            network.line.watch = null
            try {
                return heardDialTones(tones)
            } catch (ex: IllegalStateException) {
                val left = tones.iterator()
                val onlyMissed = runSoon("digits").all { digit -> left.asSequence().any { it == digit } }
                if (isLast || !onlyMissed) throw ex
                println("They went out as they should, so they're sent again: ${ex.message}")
            }
        }
    }

    /** Waits for the packets of [count] dial tones of one of these [kinds], and fails unless each tone has one time in all of its packets, after the sound before and a second before the sound after */
    private suspend fun Channel<RtpHeader>.haveDialTones(count: Int, kinds: Set<Int>) {
        var last: RtpHeader? = null
        var tone: RtpHeader? = null
        var packets = 0
        var tones = 0
        // Chrome 91 can swap some on their way out, which the other side puts right by their places
        val early = mutableListOf<RtpHeader>()
        while (tones < count) {
            val next = receive()
            if (next.stream != (last ?: early.firstOrNull() ?: next).stream) continue
            early.add(early.indexOfLast { (next.place - it.place).toShort() > 0 } + 1, next)
            if (early.size < 10) continue
            val packet = early.removeAt(0)
            val since = packet.time - (last ?: packet).time
            check(since >= 0) { "After $tones dial tones, a packet's time is ${-since} before that of the last one" }
            if (tone != null && packet.time != tone.time) {
                // 48 a millisecond, however fast tones count in the description
                val length = (packet.time - tone.time) / 48
                check(length in 1000..1100 && packets in 40..60) {
                    "Dial tone ${tones + 1} has $packets packets, and the sound goes on $length ms after its start"
                }
                tone = null
                tones++
            }
            if (packet.kind in kinds) {
                if (tone == null) packets = 0
                tone = packet
                packets++
            }
            last = packet
        }
    }

    /** Has the page write down the dial tones it hears from now on, once for each tone however long it is */
    private suspend fun WebPage.notesDialTones() {
        next("window.ear ? 'yes' : ''")
        runSoon(DIAL_TONES)
    }

    /** Fails unless the dial tones the page wrote down lasted [time] together, or nearly so, as a slow device can miss some */
    private suspend fun WebPage.heardThemFor(time: Duration) {
        // the last one may still be going on
        delay(500.milliseconds)
        val heard = runSoon("String(Math.round(lasted))").toInt().milliseconds
        println("Dial tones of $time were heard for $heard")
        check(heard in time * 0.6..time * 1.2) { "The page heard them for $heard instead of $time" }
    }

    /** Fails unless these are the dial tones the page wrote down, or get to be */
    private suspend fun WebPage.heardDialTones(tones: String) {
        var last = ""
        try {
            within("the dial tones $tones", limit = 15.seconds) {
                while (last != tones) {
                    delay(100.milliseconds)
                    last = runSoon("digits")
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("The page heard the dial tones \"$last\" instead of \"$tones\". ${pages()}", ex)
        }
    }

    /** With all of the app's sound outputs in use, dial tones fail instead of seeming sent, and go out once there's an output again */
    @Throws(Exception::class)
    suspend fun refusesDialTonesWithoutAnOutput(page: WebPage) {
        var isDone = false
        // An output that gets free just now can still go to the connection instead of the page, and it keeps that. So another one has to try then.
        for (time in 1..5) {
            if (isDone) break
            listening(page, AudioConfig(tones = true)) { peer ->
                val taken = page.takesOutputs()
                page.notesDialTones()
                val refused = taken?.let { runCatching { peer.sendTones("5", duration = 1.seconds) }.exceptionOrNull() }
                page.freesOutputs()
                if (taken != null) {
                    if (refused == null && time < 5) return@listening
                    check(refused is PeerConnectionException) { "With $taken outputs in use, the tones ended with $refused" }
                    println("Dial tones without an output: ${refused.message}")
                }
                peer.sendTones("08", duration = 1.seconds)
                page.heardDialTones("08")
                isDone = true
            }
        }
    }

    /** With all of the app's sound outputs in use, the sound waits, and goes on by itself once they're free; says how many there are, if the web view has a limit */
    @Throws(Exception::class)
    suspend fun waitsForASoundOutput(page: WebPage) = listening(page) { peer ->
        val taken = page.takesOutputs()
        println("Sound outputs in use beside one more: $taken")
        val samples = tone(48_000, 960, 1000)
        if (taken != null) {
            // one that gets free just now can still go to the library instead of the page, which then takes it afterwards
            within("the sound to wait for an output", 90.seconds) {
                var isHeard = true
                while (isHeard) {
                    sending(peer, 48_000, samples) {
                        delay(3.seconds)
                        isHeard = page.runSoon("heard()").split(' ')[1].toDouble() >= 0.01
                    }
                }
            }
        }
        sending(peer, 48_000, samples) {
            // so that it looks for one before there is one
            delay(1.seconds)
            page.freesOutputs()
            page.hears(1000)
        }
    }

    /** Sends it with the codec the app likes best, which the page takes too, and which the stats tell */
    @Throws(Exception::class)
    suspend fun sendsWithTheCodecItLikes(page: WebPage) {
        for (codecs in listOf(listOf(AudioCodec.PCMU), listOf(AudioCodec.G722, AudioCodec.PCMA), emptyList())) {
            listening(page, AudioConfig(sound = true, codecs = codecs)) { peer ->
                sending(peer, 48_000, tone(48_000, 960, 1000)) {
                    page.hears(1000)
                    val used = peer.stats().audioCodec
                    check(used == (codecs.firstOrNull() ?: AudioCodec.OPUS)) { "With $codecs, it sends with $used" }
                }
            }
        }
    }

    /** Fails unless the page gets to hear a tone at [hertz] */
    private suspend fun WebPage.hears(hertz: Int) {
        var last = ""
        try {
            within("a tone at $hertz Hz", limit = 30.seconds) {
                while (true) {
                    last = runSoon("heard()")
                    val (loudest, level) = last.split(' ').map { it.toDouble() }
                    if (loudest in hertz - 25.0..hertz + 25.0 && level > 0.15) break
                    delay(100.milliseconds)
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; it hears $last, and its sound is ${runSoon("context.state")}. ${pages()}", ex)
        }
    }

    /** Fails unless the page gets to hear nothing */
    private suspend fun WebPage.hearsNothing() = within("silence") {
        // a tone that comes in pieces is silent for a moment too
        var quiet = 0
        while (quiet < 4) {
            quiet = if (runSoon("heard()").split(' ')[1].toDouble() > 0.01) 0 else quiet + 1
            delay(100.milliseconds)
        }
    }

    private companion object {
        /** How many messages of 60 KB wait when a connection closes, which are 12 MB */
        const val MESSAGES = 200

        /** What a page with [EAR_PAGE] needs to write down the dial tones it hears: two pitches at once, in two blocks one after the other so that a click doesn't count.
         * If a busy device gets the packets late, one tone comes in pieces, so the same digit only counts again after 0.3 seconds without it. */
        val DIAL_TONES =
            """
            var digits = '', digit = '', before = '', without = 0, lasted = 0, loud = 0, hear = window.hear || ear.onaudioprocess;
            ear.onaudioprocess = (event) => {
              hear(event);
              // 3 ms each; the two pitches of a tone together are never quiet for that long
              for (var j = 0; j < kept.length; j += 128) if (Math.max.apply(null, kept.subarray(j, j + 128).map(Math.abs)) > 0.05) loud += 128 / context.sampleRate * 1000;
              var level = (hertz) => {
                var a = 0, b = 0, w = 2 * Math.PI * hertz / context.sampleRate;
                for (var i = 0; i < kept.length; i++) { a += kept[i] * Math.cos(w * i); b += kept[i] * Math.sin(w * i); }
                return 2 * Math.sqrt(a * a + b * b) / kept.length;
              };
              var best = (all) => { var levels = all.map(level), most = Math.max.apply(null, levels); return most > 0.03 ? levels.indexOf(most) : NaN; };
              var now = '123A456B789C*0#D'[best([697, 770, 852, 941]) * 4 + best([1209, 1336, 1477, 1633])] || '';
              var time = kept.length / context.sampleRate * 1000;
              if (now) lasted += time;
              if (now !== digit) without += time;
              if (now && now === before) {
                if (now !== digit || without > 300) digits += now;
                digit = now;
                without = 0;
              }
              before = now;
            };
            ''
            """.trimIndent()

        /** What a page with [TALKING_PAGE] needs to hear something, without playing it */
        val EAR_PAGE =
            """
            // the ear of the call before would go on, and what it last heard would count as this one's
            if (window.ear) {
              ear.onaudioprocess = null;
              ear.disconnect();
              ear = hear = null;
            }
            add = () => {};
            var got = 0, silent = 0, streams = {}, arrived = '', kept = new Float32Array(2048), muted = new Audio();
            pc.ondatachannel = (e) => { e.channel.onmessage = () => { got++; }; };
            pc.ontrack = (e) => {
              streams[e.track.kind] = e.streams[0] ? e.streams[0].id : e.track.kind;
              if (e.track.kind !== 'audio') return;
              var stream = new MediaStream([e.track]), ear = context.createScriptProcessor(2048, 1, 1);
              // Chrome only gets the sound if something plays it
              muted.muted = true;
              muted.srcObject = stream;
              muted.play().catch(() => {});
              context.createMediaStreamSource(stream).connect(ear);
              ear.connect(context.destination);
              ear.onaudioprocess = (event) => {
                kept = Float32Array.from(event.inputBuffer.getChannelData(0));
                for (var i = 0; i < 2048; i += 256) {
                  if (Math.max.apply(null, kept.subarray(i, i + 256).map(Math.abs)) < 0.1) silent += 256 / context.sampleRate * 1000;
                }
              };
              // or it may be thrown away
              window.ear = ear;
            };
            function measure() {
              var bytes = () => pc.getStats().then((all) => {
                var sum = 0;
                all.forEach((s) => { if (s.type === 'inbound-rtp' && (s.kind || s.mediaType) === 'audio') sum += s.bytesReceived; });
                return [sum, Date.now()];
              });
              bytes().then((first) => setTimeout(() => bytes().then((last) => {
                arrived = String(Math.round((last[0] - first[0]) * 8 / (last[1] - first[1])));
              }).catch(failed), 2000)).catch(failed);
            }
            function heard() {
              var best = [0, 0];
              for (var hertz = 300; hertz < 4000; hertz += 10) {
                var a = 0, b = 0, w = 2 * Math.PI * hertz / context.sampleRate;
                for (var i = 0; i < kept.length; i++) { a += kept[i] * Math.cos(w * i); b += kept[i] * Math.sin(w * i); }
                var level = 2 * Math.sqrt(a * a + b * b) / kept.length;
                if (level > best[1]) best = [hertz, level];
              }
              return best.join(' ');
            }
            ''
            """.trimIndent()
    }
}

/** A block of [size] samples, [rate] a second, with a tone at [hertz], which goes on in the next one if [size] is a whole number of waves */
internal fun tone(rate: Int, size: Int, hertz: Int) = ShortArray(size) { (sin(2 * PI * hertz * it / rate) * 9_830).toInt().toShort() }
