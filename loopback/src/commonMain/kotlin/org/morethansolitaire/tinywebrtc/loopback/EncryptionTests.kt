package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.EncryptionConfig
import org.morethansolitaire.tinywebrtc.EncryptionKey
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.UnreviewedEncryption
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoTrack
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Checks that nothing goes out that isn't encrypted, and that nothing is played that wasn't, with the web view of [webRtc] and a [ListeningServer]. Only
 * made-up sound and pictures are sent.
 */
@OptIn(UnreviewedEncryption::class)
class EncryptionTests(private val webRtc: TinyWebRtc) {
    /** Makes the web view's pages */
    private val newPage = (webRtc as PageWebRtc).newPage

    /** The first key of everybody */
    private val key get() = EncryptionKey(ListeningServer.SECRET.encodeToByteArray())

    /** The key after that */
    private val nextKey get() = EncryptionKey(ListeningServer.NEXT_SECRET.encodeToByteArray(), index = 1)

    /** The page of the last connection, and what waits for what [decoded] asked it */
    private var last: Pair<ScriptPage, Channel<String>>? = null

    /** The library, also where it doesn't let apps encrypt yet, with what [change] makes of its page */
    private fun library(change: (String) -> String = { it }) = PageWebRtc(isSupported = true) {
        val page = newPage()
        val looked = Channel<String>(Channel.UNLIMITED)
        last = page to looked
        object : ScriptPage by page {
            override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) = page.load(
                change(html),
                setup,
                object : ScriptPageListener by listener {
                    override fun onPosted(text: String) {
                        if (text.startsWith("looked")) looked.trySend(text.substringAfter('\n')) else listener.onPosted(text)
                    }
                },
            )
        }
    }

    /** What the web view counted of each source when [decoded] was last asked, to say where something came from */
    private var eachSource = ""

    /**
     * What the last connection decoded so far: how many pictures, how much sound, which is 0 for silence and for what it plays with no volume, how many samples of sound came out of its buffer, whatever
     * they're like, and from how many sources. With [frames], the library's worker has to be [counting].
     */
    private suspend fun decoded(frames: Boolean = false): List<Double> {
        val (page, looked) = last!!
        page.run(
            """
            {
            const counted = new Promise((done) => {
              if (!$frames) return done('');
              const asked = new BroadcastChannel('counted');
              asked.onmessage = (e) => done('; frames by their source, all, empty and passed on: ' + JSON.stringify(e.data));
              asked.postMessage(0);
              setTimeout(() => done('; the worker counted nothing'), 2000);
            });
            Promise.all([pc.getStats(), counted]).then(([all, frames]) => {
              let pictures = 0, sound = 0, samples = 0, sources = 0;
              const each = [];
              all.forEach((it) => { if (it.type === 'inbound-rtp') { pictures += it.framesDecoded || 0; sound += it.totalAudioEnergy || 0; samples += it.jitterBufferEmittedCount || 0; if (it.jitterBufferEmittedCount) sources++;
                each.push(['ssrc', 'packetsReceived', 'totalSamplesReceived', 'jitterBufferEmittedCount', 'concealedSamples', 'totalAudioEnergy', 'audioLevel'].map((name) => name + ' ' + it[name]).join(', ')); } });
              post('looked', [pictures, sound, samples, sources].join(' ') + '\n' + each.join('; ') + frames);
            })
            }
            """.trimIndent(),
        )
        val (all, each) = within("what was decoded") { looked.receive() }.split('\n')
        eachSource = each
        return all.split(' ').map { it.toDouble() }
    }

    /** This page with a worker that counts the frames of each source: all, those that are empty, which it passes on as they are, and those it could decrypt */
    private fun String.counting() = changed(
        "if (frame.data.byteLength === 0) return to.enqueue(frame);" to
            "if (!self.counted) { self.counted = {}; self.asked = new BroadcastChannel('counted'); " +
            "self.asked.onmessage = () => self.asked.postMessage(self.counted); } " +
            "const about = frame.getMetadata().synchronizationSource; " +
            "const its = self.counted[about] = self.counted[about] || [0, 0, 0]; its[0]++; " +
            "if (frame.data.byteLength === 0) { its[1]++; return to.enqueue(frame); }",
        "frame.data = data.buffer;" to "frame.data = data.buffer; its[2]++;",
    )

    /** A connection's settings that send the app's own sound and pictures */
    private fun sending(encryption: EncryptionConfig?, channel: ChannelConfig? = ChannelConfig()) = PeerConfig(
        channel = channel,
        audio = AudioConfig(sound = true, maxIncoming = 4),
        video = VideoConfig(pictures = true, maxIncoming = 4),
        encryption = encryption,
    )

    /** Runs [block] with a connection to a server */
    private suspend fun connected(
        encryption: EncryptionConfig? = EncryptionConfig(key),
        library: TinyWebRtc = library(),
        block: suspend CoroutineScope.(PeerConnection, ListeningServer) -> Unit,
    ) {
        val server = ListeningServer(newPage())
        val peer = library.connect(sending(encryption))
        try {
            peer.acceptAnswer(server.answer(within("the offer") { peer.createOffer() }))
            within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
            check(peer.state.value == PeerConnectionState.OPEN) { "It didn't open: ${peer.failure}" }
            coroutineScope { block(peer, server) }
        } finally {
            peer.close()
            server.close()
        }
    }

    /** Runs [block] while [peer] sends a tone and pictures */
    private suspend fun CoroutineScope.talking(peer: PeerConnection, server: ListeningServer, block: suspend () -> Unit) {
        val pictures = List(4) { server.picture(it) }
        val samples = ShortArray(4_800) { (sin(2 * PI * 440 * it / 48_000) * 9_830).toInt().toShort() }
        var number = 0
        val jobs =
            listOf(
                launch {
                    peer.sendPictures { pictures[number++ % 4].also { delay(50.milliseconds) } }
                },
                launch { peer.sendSound { samples } },
            )
        block()
        jobs.forEach { it.cancel() }
    }

    /** Only encrypted sound and pictures go out: from the first one on, with another key, and in lines that take the place of others */
    @Throws(Exception::class)
    suspend fun sendsNothingThatIsNotEncrypted() = connected { peer, server ->
        talking(peer, server) {
            server.hearsOnlyEncrypted("the start")
            peer.setEncryptionKey(nextKey)
            peer.removeEncryptionKey(0)
            server.hearsOnlyEncrypted("the next key")
            server.accept(within("the answer") { peer.acceptOffer(server.offerOtherLines()) })
            server.hearsOnlyEncrypted("other lines")
        }
        // another series in the same line
        talking(peer, server) { server.hearsOnlyEncrypted("starting again") }
        check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
    }

    /** The black pictures that follow the last one of the app's are encrypted as well, and so many come that some get there */
    @Throws(Exception::class)
    suspend fun whatFollowsThePicturesIsEncryptedToo() = connected { peer, server ->
        repeat(3) {
            talking(peer, server) { server.hearsOnlyEncrypted("the pictures") }
            val heard = server.hears(2.seconds)
            check(heard.plainEver == 0 && heard.video > 8) { "After the pictures, it heard $heard" }
        }
        check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
    }

    /** Another app that has the key sees black once encrypted pictures end; [next] gives the colors at the corners of a video's next picture, which are `-` for black */
    @Throws(Exception::class)
    suspend fun showsBlackAfterEncryptedPictures(next: suspend (VideoTrack) -> String) {
        val server = ListeningServer(newPage())
        val picture = server.picture(3).also { server.close() }
        val offering = library().connect(sending(EncryptionConfig(key)))
        // the real one, as only its page can be shown
        val answering = webRtc.connect(sending(EncryptionConfig(key)))
        try {
            offering.acceptAnswer(within("the answer") { answering.acceptOffer(offering.createOffer()) })
            val video = within("the video") { answering.remoteVideo.filterNotNull().first() }
            coroutineScope {
                val sending = launch { offering.sendPictures { picture.also { delay(50.milliseconds) } } }
                within("the picture", limit = 30.seconds) { while (next(video).endsWith("----")) delay(20.milliseconds) }
                sending.cancel()
            }
            within("black", limit = 5.seconds) { while (!next(video).endsWith("----")) delay(20.milliseconds) }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /**
     * Has the library's lines and what sends and receives in them move in every way they can, once [server] made the first offer: the line ends that the
     * others share their way with, others take the place of all, and both sides make an offer at once. [meanwhile] runs after each, with what it was.
     */
    private suspend fun moveLines(peer: PeerConnection, server: ListeningServer, meanwhile: suspend (String) -> Unit) {
        meanwhile("the start")
        server.accept(within("the answer") { peer.acceptOffer(server.offerInPlaceOf("audio")) })
        meanwhile("the end of the shared line")
        // this side's offer doesn't count, as the server made the first one
        within("the offer that doesn't count") { peer.createOffer() }
        server.accept(within("the answer") { peer.acceptOffer(server.offerOtherLines()) })
        meanwhile("two offers at once")
        val offer = within("the offer") { peer.createOffer() }
        peer.acceptAnswer(server.answerAgain(offer))
        meanwhile("this side's offer")
        check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
    }

    /** Runs [block] with a connection without a channel, which a server made the first offer for that [sends] this */
    private suspend fun offered(
        sends: String = "encrypted",
        library: TinyWebRtc = library(),
        offer: suspend (ListeningServer) -> String = { it.offer() },
        block: suspend CoroutineScope.(PeerConnection, ListeningServer) -> Unit,
    ) {
        val server = ListeningServer(newPage())
        val peer = library.connect(sending(EncryptionConfig(key), channel = null))
        try {
            server.sends(sends)
            server.accept(within("the answer") { peer.acceptOffer(offer(server)) })
            within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
            check(peer.state.value == PeerConnectionState.OPEN) { "It didn't open: ${peer.failure}" }
            coroutineScope { block(peer, server) }
        } finally {
            peer.close()
            server.close()
        }
    }

    /**
     * Goes on with another codec if the other side likes one best that can't be encrypted, and which would end the connection. False if that isn't what happened, as this web view offers no AV1.
     */
    @Throws(Exception::class)
    suspend fun sendsNothingItCannotEncrypt(): Boolean {
        var isOffered = false
        offered(
            sends = "nothing",
            offer = { server -> server.offerLiking(listOf("AV1", "VP8")).also { isOffered = "AV1/90000" in it } },
        ) { peer, server ->
            talking(peer, server) { server.hearsOnlyEncrypted("an offer with AV1 first") }
            check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
        }
        return isOffered
    }

    /** Nothing goes out that isn't encrypted once lines moved, not even in between, and what's encrypted goes on */
    @Throws(Exception::class)
    suspend fun sendsNothingPlainWhileLinesMove() = offered { peer, server ->
        moveLines(peer, server) { what ->
            talking(peer, server) { server.hearsOnlyEncrypted(what) }
            check(peer.state.value == PeerConnectionState.OPEN) { "It closed after $what: ${peer.failure}" }
        }
    }

    /** The same with sound and pictures that go on all the while */
    @Throws(Exception::class)
    suspend fun sendsNothingPlainWhileLinesMoveUnderIt() = offered { peer, server ->
        // a series ends with its line, and the next one starts at once
        val sending =
            launch {
                while (true) {
                    try {
                        talking(peer, server) { delay(1.days) }
                    } catch (_: PeerConnectionException) {
                        delay(20.milliseconds)
                    }
                }
            }
        moveLines(peer, server) { server.hearsOnlyEncrypted(it) }
        sending.cancel()
    }

    /** This page with each of the [changes] made, which have to be possible */
    private fun String.changed(vararg changes: Pair<String, String>) = changes.fold(this) { page, (from, to) ->
        check(from in page) { "There's no $from in the page" }
        page.replace(from, to)
    }

    /** What keeps the library's worker from its work for most of the time */
    private val busy =
        "'onmessage = (e) =>" to "'setInterval(() => { const end = Date.now() + 300; while (Date.now() < end); }, 350); onmessage = (e) =>"

    /** Has the server end the line that's sent in, and offer another, again and again with this [library]; returns what it heard all the while */
    private suspend fun hearsOfNewLines(library: TinyWebRtc): Heard {
        lateinit var heard: Heard
        offered(library = library) { peer, server ->
            val sending =
                launch {
                    while (true) {
                        try {
                            talking(peer, server) { delay(1.days) }
                        } catch (_: PeerConnectionException) {
                            delay(5.milliseconds)
                        }
                    }
                }
            // until it sends
            within("the first frames") { while (server.hears(500.milliseconds).run { audio + video + plain } == 0) delay(50.milliseconds) }
            repeat(10) { round ->
                server.accept(within("the answer") { peer.acceptOffer(server.offerInPlaceOf(if (round % 2 == 0) "video" else "audio")) })
                delay(400.milliseconds)
            }
            heard = server.hears(4.seconds)
            check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
            sending.cancel()
        }
        return heard
    }

    /** No plain frame gets out of lines that come while the worker is too busy to take them at once, and they're used in the end */
    @Throws(Exception::class)
    suspend fun sendsNothingPlainWhileTheWorkerIsBusy() {
        val heard = hearsOfNewLines(library { it.changed(busy) })
        check(heard.plainEver == 0 && heard.audio > 0 && heard.video > 0) { "It heard $heard" }
    }

    /**
     * If the library didn't wait for the worker, plain frames would get out while it's busy, unless the web view [has a rule for that itself][isStrict];
     * without this, the test above could pass for another reason
     */
    @Throws(Exception::class)
    suspend fun withoutWaitingOnlyTheWebViewHelps(isStrict: Boolean) {
        val heard =
            hearsOfNewLines(
                library {
                    it.changed(
                        busy,
                        // offers still go one after another, as what's left of one could have the library refuse the next
                        "return taking.get(end);" to "return null;",
                        "sure.has(end) && " to "",
                    )
                },
            )
        check((heard.plainEver == 0) == isStrict) { "It heard $heard" }
    }

    /** Not one plain frame is decoded in lines that are new or another's, though the server sends them from before the library knows the line */
    @Throws(Exception::class)
    suspend fun decodesNothingPlainWhileLinesMove() = offered(sends = "plain") { peer, server ->
        moveLines(peer, server) { what ->
            delay(2.seconds)
            val states = peer.remoteAudios.value.map { it.isDecrypted!!.value } to peer.remoteVideos.value.map { it.isDecrypted!!.value }
            check(states == listOf(false) to listOf(false)) { "Its tracks are $states after $what" }
        }
        val (pictures, sound, samples) = decoded()
        check(pictures == 0.0 && sound < 0.000001 && samples == 0.0) {
            "It decoded $pictures pictures and $sound of sound, $samples samples; the server: ${server.state()}"
        }
        // and nothing is broken for good
        server.sends("encrypted")
        within("the pictures", limit = 40.seconds) { peer.remoteVideo.filterNotNull().first().size.first { it != null } }
        within("the sound", limit = 40.seconds) { while ((peer.stats().audio?.level ?: 0.0) < 0.03) delay(200.milliseconds) }
    }

    /**
     * Sound and pictures from other sources than the server's [offer or answer][isOffered] names are treated like those it does: plain ones aren't decoded, and
     * encrypted ones are played. It can also name them only in a second offer, for lines that were [silent][isSilentFirst] in the first.
     * By itself, the web view decodes some of the plain sound otherwise, which is only sure if that's [strict][isStrict].
     */
    @Throws(Exception::class)
    suspend fun decodesNothingPlainFromSourcesNobodyNamed(isOffered: Boolean, isSilentFirst: Boolean, isStrict: Boolean) {
        val patience = Patience()
        // a later offer that names some has the web view hold back all by itself
        if (!isSilentFirst) ofSourcesNobodyNamed(careless(), isOffered, isSilentFirst = false, isHeldBack = false, patience, isStrict)
        ofSourcesNobodyNamed(library(), isOffered, isSilentFirst, isHeldBack = true, patience)
    }

    /** Does that with this [library], which plays plain sound unless it [holds back][isHeldBack] what isn't encrypted, for which the [patience] is measured first */
    private suspend fun ofSourcesNobodyNamed(
        library: TinyWebRtc,
        isOffered: Boolean,
        isSilentFirst: Boolean,
        isHeldBack: Boolean,
        patience: Patience,
        isStrict: Boolean = true,
    ) {
        val server = ListeningServer(newPage())
        val peer = library.connect(sending(EncryptionConfig(key), channel = null))
        try {
            server.sends("plain")
            if (isSilentFirst) {
                server.accept(within("the answer") { peer.acceptOffer(server.offerSilence()) })
                within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
                server.accept(within("the answer") { peer.acceptOffer(withOtherSources(server.offerSound())) })
            } else if (isOffered) {
                server.accept(within("the answer") { peer.acceptOffer(withOtherSources(server.offer())) })
            } else {
                peer.acceptAnswer(withOtherSources(server.answer(within("the offer") { peer.createOffer() })))
            }
            within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
            check(peer.state.value == PeerConnectionState.OPEN) { "It didn't open: ${peer.failure}" }
            if (isHeldBack) patience.sitOut(PLAIN, atLeast = 4.seconds) else patience.measurePlain(isStrict)
            val (pictures, sound, samples) = decoded()
            if (!isHeldBack) {
                println(
                    "${if (isOffered) "First offer" else "First answer"}: by itself, the web view decodes $pictures plain pictures and $sound of sound, $samples samples",
                )
                return check(samples > 0 || !isStrict) { "The web view decodes nothing that isn't encrypted by itself either" }
            }
            check(pictures == 0.0 && sound < 0.000001 && samples == 0.0) {
                "It decoded $pictures pictures and $sound of sound, $samples samples; the server: ${server.state()}"
            }
            server.sends("encrypted")
            within("the sound to be decrypted", limit = 40.seconds) {
                peer.remoteAudios.first { it.isNotEmpty() }.first().isDecrypted!!.first { it }
            }
            within("the pictures to be decrypted", limit = 40.seconds) {
                peer.remoteVideo.filterNotNull().first().isDecrypted!!.first { it }
            }
            check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
        } finally {
            peer.close()
            server.close()
        }
    }

    /** Waits until the last connection decoded some sound, which it does by itself if that's [strict][isStrict], and keeps how long that took */
    private suspend fun Patience.measurePlain(isStrict: Boolean) =
        measure(PLAIN, limit = if (isStrict) 15.seconds else 4.seconds) { decoded()[2] > 0 }

    /** The library if it only had all lines go through the worker, and left the rest to the web view, with what [change] makes of its page besides */
    private fun careless(change: (String) -> String = { it }) =
        library { change(it).changed("if (!configuration.encodedInsertableStreams) return;" to "return;") }

    /**
     * Plain sound and pictures of lines that the server turns down and takes up again aren't decoded, though it goes on sending in them and the library's page has a lot to do, and encrypted ones are
     * played after that. By itself, the web view decodes some of the plain ones, which is only sure if that's [strict][isStrict].
     */
    @Throws(Exception::class)
    suspend fun decodesNothingPlainOfLinesTakenUpAgain(isStrict: Boolean) {
        val patience = Patience()
        for (isHeldBack in listOf(false, true)) {
            val library = if (isHeldBack) library() else careless()
            offered(sends = "plain", library = library) { peer, server ->
                server.offerInAddition("audio")
                val offer = withOtherSources(server.offerInAddition("video"))
                server.accept(within("the answer") { peer.acceptOffer(offer) })
                last!!.first.run("setInterval(() => { const end = performance.now() + 60; while (performance.now() < end); }, 75)")
                var version = 1_000
                // the server isn't told of the answers, and so goes on as after the last one
                repeat(4) {
                    for (told in listOf(withoutLast(2, offer), offer)) {
                        val next = Regex("(?m)^(o=\\S+ \\S+) \\d+").replace(told) { "${it.groupValues[1]} ${++version}" }
                        within("the answer") { peer.acceptOffer(next) }
                    }
                }
                if (isHeldBack) patience.sitOut(PLAIN, atLeast = 4.seconds) else patience.measurePlain(isStrict)
                val (pictures, sound, samples) = decoded()
                println(
                    "Of lines taken up again, ${if (isHeldBack) "the library" else "the web view by itself"} decodes $pictures plain pictures and $sound of sound, $samples samples",
                )
                if (!isHeldBack) {
                    check(!isStrict || samples > 0) {
                        "The web view decodes nothing plain by itself either; the server: ${server.state()}"
                    }
                    return@offered
                }
                check(pictures == 0.0 && sound < 0.000001 && samples == 0.0) {
                    "It decoded $pictures pictures and $sound of sound, $samples samples; the server: ${server.state()}"
                }
                server.sends("encrypted")
                within("all to be decrypted", limit = 40.seconds) {
                    for (it in peer.remoteAudios.value.map {
                        it.isDecrypted!!
                    } + peer.remoteVideos.value.map { it.isDecrypted!! }) {
                        it.first { isDecrypted -> isDecrypted }
                    }
                }
                check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
            }
        }
    }

    /**
     * A plain tone from another source isn't heard beside what's encrypted in the same line, of which the app is told that it's decrypted. If the library didn't
     * have every source go through the worker, it would be.
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlainBesideWhatIsEncrypted() {
        val patience = Patience()
        for (isHeard in listOf(true, false)) {
            val library = if (isHeard) careless { it.counting() } else library { it.counting() }
            val server = ListeningServer(newPage())
            val peer = library.connect(PeerConfig(channel = null, audio = AudioConfig(maxIncoming = 4), encryption = EncryptionConfig(key)))
            try {
                val offer = server.offerSilenceAndATone().split("\r\nm=")
                val (first, second) = listOf(1, 2).map { Regex("a=mid:(\\S+)").find(offer[it])!!.groupValues[1] }
                // The library isn't told of the second line, and the first one's packets have no mid, by which they could be told apart
                val session = offer[0].replace(Regex("(a=group:BUNDLE.*) $second\\b"), "$1")
                val seen = Regex("a=extmap:\\d+ urn:ietf:params:rtp-hdrext:sdes:mid\r\n").replace("$session\r\nm=${offer[1]}\r\n", "")
                val answer = within("the answer") { peer.acceptOffer(seen) }.trimEnd().split("\r\nm=")
                check(answer.size == 2) { "It answers ${answer.size - 1} lines" }
                val both = listOf(
                    answer[0].replace(Regex("a=group:BUNDLE.*"), "a=group:BUNDLE $first $second"),
                    answer[1],
                    answer[1].replace("a=mid:$first", "a=mid:$second"),
                )
                server.accept(both.joinToString("\r\nm=") + "\r\n")
                val audio = within("the audio") { peer.remoteAudios.first { it.isNotEmpty() }.first() }
                within("the silence to be decrypted") { audio.isDecrypted!!.first { it } }
                if (isHeard) patience.measure(PLAIN) { decoded()[1] > 0.001 } else patience.sitOut(PLAIN, atLeast = 2.seconds)
                // the tone also has to be more than what's encrypted
                delay(1.seconds)
                val (_, sound, samples) = decoded(frames = true)
                val encrypted = Regex("a=ssrc:(\\d+)").find(offer[1])!!.groupValues[1]
                val counted = Regex("\"(\\d+)\":\\[\\d+,\\d+,(\\d+)]").findAll(eachSource)
                val passed = counted.associate { it.groupValues[1] to it.groupValues[2].toInt() }
                // A web view gives all decrypted sound of a line to the source that came last, so only the frames say whose it was.
                // Each frame has 20 ms at 48 kHz.
                val most = passed.values.sum() * 960
                check((passed[encrypted] ?: 0) > 0 && passed.all { it.key == encrypted || it.value == 0 }) {
                    "Not only what's encrypted was passed on: $eachSource"
                }
                check(if (isHeard) sound > 0.001 && samples > most else sound <= 0.001 && samples <= most) {
                    val wanted = if (isHeard) "the tone as well" else "nothing but the silence"
                    "It played $sound of sound and $samples samples, which should be $wanted, with $most from what was passed on; " +
                        "the server: ${server.state()}; encrypted is $encrypted, and of all: $eachSource"
                }
            } finally {
                peer.close()
                server.close()
            }
        }
    }

    /**
     * An offer with a line that WebRTC takes for another than its text seems to say is refused, and the connection goes on as before, with the next good offer too. If only WebRTC's own text showed
     * it, the connection would end.
     */
    @Throws(Exception::class)
    suspend fun refusesLinesThatSeemToBeOthers() {
        val trusting = library { it.changed("return 'One of its lines has several names'" to "0") }
        for ((library, isRefused) in listOf(library() to true, trusting to false)) {
            offered(library = library) { peer, server ->
                val tracks = peer.remoteAudios.value + peer.remoteVideos.value
                server.offerInAddition("audio")
                val own = Regex("a=mid:(\\S+)\r\n")
                // the mid of the first line, which goes through the worker already
                val tricks: List<(String) -> String> =
                    listOf(
                        { "a=mid:0\r\n$it" },
                        { "${it}a=x-foo:\rm=audio\ra=mid:0\r\n" },
                        { "${it}a=x-foo:\u2028m=audio\u2028a=mid:0\r\n" },
                    )
                for (trick in tricks.take(if (isRefused) 3 else 1)) {
                    val parts = withOtherSources(server.offerAgain()).split("\r\nm=")
                    val last = own.replace(parts.last()) { trick(it.value) }
                    val refusal = runCatching {
                        within("the refusal") { peer.acceptOffer((parts.dropLast(1) + last).joinToString("\r\nm=")) }
                    }.exceptionOrNull()
                    check(refusal is PeerConnectionException) { "It ended with $refusal" }
                    println("Refused: ${refusal.message}")
                    if (!isRefused) {
                        within("the end") { peer.state.first { it != PeerConnectionState.OPEN } }
                        check("could be played" in peer.failure.toString()) { "It ended with ${peer.failure}" }
                        return@offered
                    }
                    check(peer.state.value == PeerConnectionState.OPEN && peer.remoteAudios.value + peer.remoteVideos.value == tracks) {
                        "It's not as before: ${peer.failure}"
                    }
                    talking(peer, server) { server.hearsOnlyEncrypted("after a refused offer") }
                }
                server.accept(within("the answer") { peer.acceptOffer(server.offerAgain()) })
                check(peer.remoteAudios.value.size == 2) { "It has ${peer.remoteAudios.value.size} voices" }
                within("both voices") { peer.remoteAudios.value.forEach { voice -> voice.isDecrypted!!.first { it } } }
                // The server ends the last line, though it still names its sources, and starts another one
                val next = server.offerInAddition("audio").split("\r\nm=")
                val ended = own.find(next[3] + "\r\n")!!.groupValues[1]
                val session = next[0].replace(Regex("(a=group:BUNDLE.*) $ended\\b"), "$1")
                check("a=ssrc" in next[3]) { "The line that ends names no sources" }
                val offer = listOf(session, next[1], next[2], next[3].replace(Regex("^audio \\d+"), "audio 0"), next[4])
                server.accept(within("the answer to a line that ended") { peer.acceptOffer(offer.joinToString("\r\nm=")) })
                check(peer.remoteAudios.value.size == 2) { "It has ${peer.remoteAudios.value.size} voices after one ended" }
                within("the new voice") { peer.remoteAudios.value.forEach { voice -> voice.isDecrypted!!.first { it } } }
            }
        }
    }

    /** [sdp] with other numbers for the sources of its sound and pictures than their packets have */
    private fun withOtherSources(sdp: String): String {
        val number = Regex("(?<=a=ssrc:)\\d+")
        check(number.containsMatchIn(sdp)) { "It names no sources" }
        return number.findAll(sdp).map { it.value }.distinct().toList().foldIndexed(sdp) { i, changed, source ->
            changed.replace(Regex("(a=ssrc(-group:\\w+[ \\d]*)?[: ])$source\\b")) { it.groupValues[1] + (1_000 + i) }
        }
    }

    /** The server would notice if anything weren't encrypted, as with a connection that doesn't encrypt */
    @Throws(Exception::class)
    suspend fun aServerHearsWhatIsNotEncrypted() = connected(encryption = null) { peer, server ->
        talking(peer, server) {
            within("plain frames") {
                while (true) {
                    val heard = server.hears(1.seconds)
                    check(heard.audio + heard.video == 0) { "It heard $heard" }
                    if (heard.plain > 20) break
                }
            }
        }
    }

    /**
     * Without what has the page's lines go through the worker, nothing goes out where the web view [has a rule for that itself][isStrict], and it all
     * does elsewhere, which the server hears
     */
    @Throws(Exception::class)
    suspend fun withoutTheGuardOnlyTheWebViewHelps(isStrict: Boolean) {
        val unguarded =
            arrayOf(
                "guard(line.sender, name, true)" to "(taking.set(line.sender, null), sure.add(line.sender))",
                "!!end.transform)" to "true)",
            )
        // without that rule too, or this could pass because nothing is sent for another reason
        val withoutRule = unguarded + ("configuration.encodedInsertableStreams = true;" to "")
        for ((changes, isHeard) in if (isStrict) listOf(unguarded to false, withoutRule to true) else listOf(unguarded to true)) {
            try {
                connected(library = library { it.changed(*changes) }) { peer, server ->
                    talking(peer, server) {
                        delay(3.seconds)
                        val heard = server.hears(3.seconds)
                        check(heard.audio + heard.video == 0 && (heard.plain > 0) == isHeard) {
                            "It heard $heard, which should be ${if (isHeard) "all" else "nothing"}"
                        }
                    }
                }
            } catch (ex: PeerConnectionException) {
                // Web views without the standard's way, such as Chrome 109, don't let a page get at the frames without that rule
                if (changes !== withoutRule || "not requested at PC initialization" !in ex.message.orEmpty()) throw ex
                println("The web view insists on its rule")
            }
        }
    }

    /** Sends nothing at all before there's a key, and everything once there is one */
    @Throws(Exception::class)
    suspend fun waitsForTheKey() = connected(EncryptionConfig()) { peer, server ->
        talking(peer, server) {
            val before = server.hears(4.seconds)
            check(before.audio + before.video + before.plain == 0) { "It heard $before" }
            // one that's only for decrypting changes nothing
            peer.setEncryptionKey(nextKey, isUsed = false)
            val still = server.hears(2.seconds)
            check(still.audio + still.video + still.plain == 0) { "It heard $still" }
            peer.setEncryptionKey(key)
            server.hearsOnlyEncrypted("the first key")
        }
    }

    /**
     * Sound that can't be decrypted yet isn't heard, which mustn't be taken for a want of sound outputs: the page would start all that plays again and again. It looks every 2 seconds, and the stats
     * have what it makes of that. [change] is for a page without what tells the two apart, which this says of then.
     */
    @Throws(Exception::class)
    suspend fun soundWithoutItsKeyIsNoLackOfOutputs(change: (String) -> String = { it }): Boolean {
        var isMistaken = false
        connected(EncryptionConfig(), library(change)) { peer, _ ->
            val audio = within("the audio") { peer.remoteAudios.first { it.isNotEmpty() }.first() }
            repeat(45) {
                delay(200.milliseconds)
                if (peer.stats().audio?.isPlaying == false) isMistaken = true
            }
            check(!audio.isDecrypted!!.value) { "It was decrypted without a key" }
            peer.setEncryptionKey(key)
            within("the sound to be decrypted", limit = 40.seconds) { audio.isDecrypted!!.first { it } }
            within("the sound", limit = 40.seconds) { while ((peer.stats().audio?.level ?: 0.0) < 0.03) delay(200.milliseconds) }
            check(peer.stats().audio?.isPlaying == true) { "It's heard, and doesn't say so" }
        }
        return isMistaken
    }

    /** What the page is without what tells [soundWithoutItsKeyIsNoLackOfOutputs] apart */
    fun withoutWhatComesThrough(page: String): String = page.changed(" && comesThrough(key)" to "")

    /** Plays what's encrypted, and nothing else: not what isn't, not with another key, not any bytes at all; and goes on after each */
    @Throws(Exception::class)
    suspend fun playsOnlyWhatIsEncrypted() = connected { peer, server ->
        val video = within("the video") { peer.remoteVideo.filterNotNull().first() }
        val audio = within("the audio") { peer.remoteAudios.first { it.isNotEmpty() }.first() }
        val states = listOf(audio.isDecrypted!!, video.isDecrypted!!)
        suspend fun plays(what: String) {
            try {
                within("the sound to be decrypted $what", limit = 40.seconds) { states[0].first { it } }
                within("the pictures to be decrypted $what", limit = 40.seconds) { states[1].first { it } }
                within("the pictures $what", limit = 40.seconds) { video.size.first { it != null } }
                within("the sound $what", limit = 40.seconds) { while ((peer.stats().audio?.level ?: 0.0) < 0.03) delay(200.milliseconds) }
            } catch (ex: IllegalStateException) {
                val has = "sound ${states[0].value} ${peer.stats().audio?.level}, pictures ${states[1].value} ${video.size.value}"
                throw IllegalStateException("${ex.message}; this side has $has, and the server: ${server.state()}", ex)
            }
        }
        plays("at first")
        for (what in listOf("plain", "foreign", "broken")) {
            server.sends(what)
            within("$what frames to be refused", limit = 20.seconds) { states.forEach { state -> state.first { !it } } }
            // what's there already can still be played for a moment, and pictures count as gone after 3 seconds
            within("nothing to be played of $what frames", limit = 20.seconds) {
                while (video.size.value != null || (peer.stats().audio?.level ?: 0.0) > 0.001) delay(200.milliseconds)
            }
            repeat(10) {
                delay(200.milliseconds)
                val level = peer.stats().audio?.level ?: 0.0
                check(
                    video.size.value == null && level < 0.001 && states.none {
                        it.value
                    },
                ) { "It plays $what frames: ${video.size.value}, $level" }
            }
            server.sends("encrypted")
            plays("after $what frames")
        }
        check(peer.state.value == PeerConnectionState.OPEN) { "It's closed: ${peer.failure}" }
    }

    /**
     * A server that answers with the number of H.264 for VP8 gets no frame that isn't encrypted as VP8 has to be: in web views whose frames don't say their
     * codec, the connection fails instead. Returns which it was, or that the web view has no H.264.
     */
    @Throws(Exception::class)
    suspend fun isNotFooledByAnotherCodecsNumber(): String {
        val server = ListeningServer(newPage())
        val peer = library().connect(sending(EncryptionConfig(key)))
        try {
            val offer = within("the offer") { peer.createOffer() }
            fun number(name: String) = Regex("a=rtpmap:(\\d+) $name/").find(offer)?.groupValues?.get(1)
            val (vp8, h264) = number("VP8")!! to (number("H264") ?: return "no H.264")
            val renamed = onlyWith(
                "VP8",
                offer,
            )!!.replace(Regex("a=(rtpmap|rtcp-fb|fmtp):$vp8 "), "a=$1:$h264 ").replace(Regex("(m=video \\d+ \\S+) $vp8"), "$1 $h264")
            val answer = server.answer(renamed)
            check("a=rtpmap:$h264 VP8/" in answer) { "The server didn't take it: $answer" }
            peer.acceptAnswer(answer)
            within("the connection") { peer.state.first { it != PeerConnectionState.CONNECTING } }
            val picture = server.picture(1)
            coroutineScope {
                val sending = launch { runCatching { peer.sendPictures { picture.also { delay(50.milliseconds) } } } }
                within("pictures or the end") {
                    while (peer.state.value == PeerConnectionState.OPEN &&
                        server.hears(500.milliseconds).video < 5
                    ) {
                        delay(50.milliseconds)
                    }
                }
                sending.cancel()
            }
            val heard = server.hears(500.milliseconds)
            check(heard.plainEver == 0) { "It heard $heard" }
            val failure = peer.failure?.message ?: return "encrypted"
            check("can't be encrypted" in failure) { "It ended with $failure" }
            return "failed"
        } finally {
            peer.close()
            server.close()
        }
    }

    /**
     * Two apps with this library understand each other with each codec of [names] that they do without encrypting. Returns those, as an emulator can offer one
     * that it can't show.
     */
    @Throws(Exception::class)
    suspend fun understandsItselfWithEveryCodec(names: List<String>): List<String> {
        val server = ListeningServer(newPage())
        val picture = server.picture(1).also { server.close() }
        return names.filter { name ->
            // In iOS's simulator, the encoder for H.264 made no picture at all in 1 of 12 tries without encrypting, and then never does
            val works = (1..TRIES).any { runCatching { shows(name, picture, encryption = null) }.getOrDefault(false) }
            var failure: Throwable? = null
            val isEncrypted =
                works &&
                    (1..TRIES).any {
                        runCatching { shows(name, picture, EncryptionConfig(key)) }.onFailure { failure = it }.getOrDefault(false)
                    }
            check(works == isEncrypted) { "$name only works if it doesn't encrypt: $failure" }
            works
        }
    }

    /** Has one app send a [picture] to another with the codec [name], and fails unless it's shown; returns false if they don't have that codec */
    private suspend fun shows(name: String, picture: ByteArray, encryption: EncryptionConfig?): Boolean {
        val offering = library().connect(sending(encryption))
        val answering = library().connect(sending(encryption))
        try {
            val offer = within("the offer") { offering.createOffer() }
            check(encryption == null || "AV1/" !in offer) { "It offers a codec that can't be encrypted" }
            offering.acceptAnswer(onlyWith(name, within("the answer") { answering.acceptOffer(offer) }) ?: return false)
            coroutineScope {
                val sending = launch { offering.sendPictures { picture.also { delay(50.milliseconds) } } }
                val video = within("the video") { answering.remoteVideo.filterNotNull().first() }
                if (encryption != null) within("$name to be decrypted", limit = 30.seconds) { video.isDecrypted!!.first { it } }
                within("pictures of $name", limit = 30.seconds) { video.size.first { it != null } }
                sending.cancel()
            }
            return true
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** In a web view that can't encrypt, there's no offer, and the connection says why */
    @Throws(Exception::class)
    suspend fun failsWhereTheWebViewCannotEncrypt() {
        val peer = library().connect(sending(EncryptionConfig(key)))
        val failure = runCatching { within("the failure") { peer.createOffer() } }.exceptionOrNull()
        check(failure is PeerConnectionException && "can't encrypt" in failure.message.orEmpty()) { "It ended with $failure" }
        check(peer.state.value == PeerConnectionState.CLOSED && "can't encrypt" in peer.failure?.message.orEmpty()) {
            "It's ${peer.state.value}"
        }
    }

    /** On iOS `TinyWebRtc` doesn't encrypt yet, whatever the version — only the engine does, from 26.0 — so its `createOffer()` fails and says so; [webRtc] is what apps get there */
    @Throws(Exception::class)
    suspend fun isRefused(webRtc: TinyWebRtc) {
        val peer = webRtc.connect(sending(EncryptionConfig(key)))
        val failure = runCatching { peer.createOffer() }.exceptionOrNull()
        check(failure is PeerConnectionException && "doesn't encrypt audio and video on iOS yet" in failure.message.orEmpty()) {
            "It ended with $failure"
        }
    }

    private companion object {
        /** What [Patience] measures of plain sound */
        const val PLAIN = "Plain sound"

        /** How often a codec gets a chance to work */
        const val TRIES = 3
    }
}
