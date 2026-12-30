package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.EncryptionConfig
import org.morethansolitaire.tinywebrtc.EncryptionKey
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.UnreviewedEncryption
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoLayer
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.devices.allow
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcCandidate
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcCryptor
import org.morethansolitaire.tinywebrtc.engine.RtcCryptorRules
import org.morethansolitaire.tinywebrtc.engine.RtcDescription
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver
import org.morethansolitaire.tinywebrtc.engine.createAnswer
import org.morethansolitaire.tinywebrtc.engine.setLocalDescription
import org.morethansolitaire.tinywebrtc.engine.setRemoteDescription
import org.morethansolitaire.tinywebrtc.frames
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Calls on real servers, which run on the computer an emulator is on, with `servers/bridge.mjs` next to them. Everybody's pictures have a width and
 * their voice a loudness of its own, so the test knows who is really seen and heard. Skipped unless it's run with `callServers`.
 */
class CallServerTest {
    /** For each test, as a server that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(240)

    /** The app's screens */
    @get:Rule
    val screens = Screens()

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The library under test */
    private val webRtc = TinyWebRtc(instrumentation.targetContext)

    @Test
    fun followsACallOnJanus() = followsACall("janus")

    @Test
    fun followsACallOnLiveKit() = followsACall("livekit")

    /** Janus offers a line for channels then, and opens none until somebody sends in theirs */
    @Test
    fun followsACallWhoseChannelNeverOpens() = followsACall("janus", withData = true)

    @Test
    fun sendsItsOwnToJanus() = sendsItsOwn("janus")

    @Test
    fun sendsItsOwnToLiveKit() = sendsItsOwn("livekit")

    @Test
    fun sendsAndReceivesOnOneConnection() = onServer("janus") { bridge ->
        allowDevices()
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true, sound = true), video = VideoConfig(camera = true)))
        try {
            peer.acceptAnswer(bridge.ask("echo", "sdp" to peer.createOffer()).getString("sdp"))
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            peer.startMicrophone()
            // an emulator's microphone is silent, but that takes data too
            within("its own voice") { while (peer.stats().audio?.isPlaying != true || !peer.arrives()) delay(200.milliseconds) }
            peer.startCamera(CameraConfig(width = 640, height = 480))
            within("its own video") { peer.remoteVideo.first { it != null }!!.size.first { it != null } }
            check(peer.send("hello") && "hello" in peer.nextText()) { "Not what was sent" }
        } finally {
            peer.close()
        }
    }

    /** Janus gets the video in three sizes, and sends back the one it's asked for */
    @Test
    fun sendsSeveralSizesToJanus() = onServer("janus") { bridge ->
        val peer = webRtc.connect(PeerConfig(video = VideoConfig(pictures = true, layers = LAYERS)))
        try {
            peer.acceptAnswer(bridge.ask("echo", "sdp" to peer.createOffer()).getString("sdp"))
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            coroutineScope {
                val sending = launch { peer.sendPictures(::busyPicture) }
                hasEverySize({ peer.remoteVideo.value?.size?.value?.width }) { bridge.ask("size", "number" to it) }
                sending.cancel()
            }
            // of each size, whoever gets which
            for (number in 0..2) {
                coroutineScope {
                    val sending = launch { peer.sendPictures(::busyPicture) }
                    hasEverySize({ peer.remoteVideo.value?.size?.value?.width }, listOf(number)) { bridge.ask("size", "number" to it) }
                    sending.cancel()
                }
                peer.remoteVideo.value!!.goesBlack("size $number")
            }
        } finally {
            peer.close()
        }
    }

    /** The same with LiveKit, which hands each size on to those who ask for it */
    @Test
    fun sendsSeveralSizesToLiveKit() = onServer("livekit") { bridge ->
        val sender = webRtc.connect(PeerConfig(video = VideoConfig(pictures = true, layers = LAYERS)))
        val listener = webRtc.connect(PeerConfig(audio = AudioConfig(maxIncoming = 8), video = VideoConfig(maxIncoming = 8)))
        try {
            listening(bridge, listener) {
                bridge.own = sender
                sender.acceptAnswer(bridge.ask("publish", "name" to "me", "sdp" to sender.createOffer()).getString("sdp"))
                coroutineScope {
                    val sending = launch { sender.sendPictures(::busyPicture) }
                    within("its own video") { listener.remoteVideo.first { it != null } }
                    hasEverySize({ listener.remoteVideo.value?.size?.value?.width }) { bridge.ask("size", "name" to "me", "number" to it) }
                    sending.cancel()
                }
                listener.remoteVideo.value!!.goesBlack("the largest size")
            }
        } finally {
            sender.close()
        }
    }

    /** Waits until this video is black, which its sender ended in [what] */
    private suspend fun VideoTrack.goesBlack(what: String) {
        val start = TimeSource.Monotonic.markNow()
        within("black in $what", limit = 5.seconds) {
            while (!frames.map { Picture(it).toString() }.first().endsWith("----")) delay(20.milliseconds)
        }
        println("Black ${start.elapsedNow().inWholeMilliseconds} ms after the end of $what")
    }

    /** Fails unless [width] gets to be that of each of [LAYERS] once the server was [asked][ask] for it, by its [numbers] from the smallest on */
    private suspend fun hasEverySize(width: () -> Int?, numbers: List<Int> = listOf(2, 0, 1, 2), ask: suspend (Int) -> Unit) {
        for (number in numbers) {
            val wanted = 960 / LAYERS[2 - number].scaleDownBy.toInt()
            val start = TimeSource.Monotonic.markNow()
            var asked = 0
            while (width() != wanted) {
                check(start.elapsedNow() < 45.seconds) { "Waited 45 seconds for a width of $wanted, and it's ${width()}" }
                // Janus waits for a whole picture of the other size, and if the one it asked for gets lost, it never asks again by itself
                if (start.elapsedNow() >= 5.seconds * asked) {
                    ask(number)
                    asked++
                }
                delay(200.milliseconds)
            }
        }
    }

    /** A picture of 960 by 540, a tenth of a second after the last one */
    private suspend fun busyPicture(): ByteArray {
        delay(100.milliseconds)
        return BUSY[(System.nanoTime() / 100_000_000 % BUSY.size).toInt()]
    }

    @Test
    fun understandsLiveKitsOwnClientWithVp8() = encryptsWithLiveKitsClient("vp8")

    @Test
    fun understandsLiveKitsOwnClientWithVp9() = encryptsWithLiveKitsClient("vp9")

    /**
     * Encrypts a call on LiveKit with LiveKit's own client in a browser, whose pictures use this [codec]: each side sees and hears the other with the same
     * secret, and nobody with another one
     */
    @OptIn(UnreviewedEncryption::class)
    private fun encryptsWithLiveKitsClient(codec: String) = onServer("livekit") { bridge ->
        val encryption = EncryptionConfig(EncryptionKey(ListeningServer.SECRET.encodeToByteArray()))
        val sender = webRtc.connect(
            PeerConfig(audio = AudioConfig(sound = true), video = VideoConfig(pictures = true), encryption = encryption),
        )
        val listener = webRtc.connect(
            PeerConfig(audio = AudioConfig(maxIncoming = 8), video = VideoConfig(maxIncoming = 8), encryption = encryption),
        )
        try {
            listening(bridge, listener) {
                bridge.own = sender
                val offer = sender.createOffer()
                sender.acceptAnswer(bridge.ask("publish", "name" to "me", "sdp" to offer, "isEncrypted" to true).getString("sdp"))
                val picture = ByteArrayOutputStream().also {
                    Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(Color.GREEN)
                    }.compress(Bitmap.CompressFormat.JPEG, 90, it)
                }.toByteArray()
                // LiveKit asks for DTX, with which a phone takes a tone that stays the same for silence after some seconds, and stops sending it
                val melody = listOf(440, 550, 660, 770, 880).map { hertz ->
                    ShortArray(4_800) { (sin(2 * PI * hertz * it / 48_000) * 9_830).toInt().toShort() }
                }
                var played = 0
                coroutineScope {
                    val sending =
                        listOf(
                            launch {
                                sender.sendPictures { picture.also { delay(50.milliseconds) } }
                            },
                            launch { sender.sendSound { melody[played++ % melody.size] } },
                        )
                    bridge.joinEncrypting("anna", ListeningServer.SECRET, codec)
                    bridge.joinEncrypting("ben", "somebody else's secret", codec)

                    var seen = JSONObject()
                    within("LiveKit's client to see and hear this side") {
                        while (true) {
                            seen = bridge.ask("sees", "name" to "anna", "who" to "me")
                            if (seen.optString("size") == "320x240" && seen.optInt("pictures") > 20 &&
                                seen.optDouble("level", 0.0) in 0.15..0.45
                            ) {
                                break
                            }
                            bridge.note("LiveKit's client has so far: $seen")
                            delay(1.seconds)
                        }
                    }
                    check(seen.getBoolean("videoIsEncrypted") && seen.getBoolean("audioIsEncrypted")) { "$seen" }
                    // it can't decrypt ben's
                    check("me: " !in seen.getString("failures") && "nobody: " !in seen.getString("failures")) {
                        "It couldn't decrypt all of this side: $seen"
                    }
                    bridge.note("LiveKit's client has of this side: $seen")

                    // number 0, so 160 wide and a tenth as loud as it could be; ben's can't be decrypted
                    within("this side to see and hear LiveKit's client") {
                        while (true) {
                            val videos = listener.remoteVideos.value.associateBy { bridge.whose(it.mid, it.streamId) }
                            val voices = listener.stats().audioTracks.mapKeys { (track) -> bridge.whose(track.mid, track.streamId) }
                            val (anna, ben) = videos["anna"] to videos["ben"]
                            val level = voices["anna"]?.level ?: 0.0
                            if (anna?.size?.value?.width == 160 && anna.isDecrypted!!.value && level in 0.07..0.13 && ben != null &&
                                "ben" in voices
                            ) {
                                bridge.note("This side has of LiveKit's client: ${anna.size.value}, $level")
                                break
                            }
                            delay(200.milliseconds)
                        }
                    }
                    delay(3.seconds)
                    val ben = listener.remoteVideos.value.first { bridge.whose(it.mid, it.streamId) == "ben" }
                    val voice = listener.stats().audioTracks.entries.first { (track) -> bridge.whose(track.mid, track.streamId) == "ben" }
                    check(ben.size.value == null && !ben.isDecrypted!!.value) { "It shows somebody with another secret" }
                    check(voice.value.level < 0.001 && !voice.key.isDecrypted!!.value) {
                        "It plays somebody with another secret: ${voice.value.level}"
                    }
                    val his = bridge.ask("sees", "name" to "ben", "who" to "me")
                    check(his.optInt("pictures") == 0 && his.optDouble("level", 0.0) < 0.001) { "Somebody with another secret has $his" }
                    sending.forEach { it.cancel() }
                }
            }
        } finally {
            sender.close()
        }
    }

    @Test
    fun theEngineTellsPeopleOnJanusApart() = tellsPeopleApart("janus", hasMids = true)

    @Test
    fun theEngineTellsPeopleOnJanusApartWithoutMids() = tellsPeopleApart("janus", hasMids = false)

    @Test
    fun theEngineTellsPeopleOnLiveKitApart() = tellsPeopleApart("livekit", hasMids = true)

    @Test
    fun theEngineTellsPeopleOnLiveKitApartWithoutMids() = tellsPeopleApart("livekit", hasMids = false)

    /**
     * A connection of the engine that encrypts gets several people of the server [kind], who come and go. On LiveKit they encrypt, and those with the same secret are seen and heard; on Janus they don't,
     * so there's nothing until the app says that it wants that. If not [hasMids], the server can't write into its packets which line they're for, so only the sources in its offers tell.
     */
    @OptIn(EngineApi::class)
    private fun tellsPeopleApart(kind: String, hasMids: Boolean) = onServer(kind) { bridge ->
        val encrypts = kind == "livekit"
        val engine = RtcEngine(instrumentation.targetContext, object : RtcEngine.Events {})
        engine.mute(microphone = false, playing = true)
        val connection = engine.connect(true)
        val problem = AtomicReference<String?>(null)
        val people = ConcurrentHashMap<RtcTransceiver, Person>()
        val events =
            object : RtcConnection.Events {
                override fun onState(state: String) {
                    if (state == "failed") problem.set("It failed")
                }

                override fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) {
                    // a line that somebody else has later is the same one, with the same cryptor
                    for (it in added) if (!people.containsKey(it)) people[it] = Person(it)
                }
            }

        suspend fun join(name: String, secret: String = ListeningServer.SECRET) =
            if (encrypts) bridge.joinEncrypting(name, secret, "vp8") else bridge.join(name)

        /** Waits until those who are seen and heard are [names], by the size of their pictures and how loud they are */
        suspend fun has(vararg names: String) {
            var last = ""
            val isDone =
                withTimeoutOrNull(60.seconds) {
                    while (true) {
                        val now = people.values.map { it.now() }
                        last = "$now"
                        problem.get()?.let { error(it) }
                        val seen = now.mapNotNull { it.first }.filter { it > 0 }.sorted()
                        val heard = now.mapNotNull { it.second }.filter { it > 0.02 }.sorted()
                        val numbers = names.map { NAMES.indexOf(it) }.sorted()
                        if (seen == numbers.map { 160 + 16 * it } && heard.size == numbers.size &&
                            heard.zip(numbers).all { (level, number) -> level in 0.06 * (number + 1)..0.15 * (number + 1) }
                        ) {
                            break
                        }
                        delay(500.milliseconds)
                    }
                    true
                }
            check(isDone == true) { "Not ${names.toList()} but width and loudness: $last" }
            bridge.note("$kind ${if (hasMids) "with" else "without"} mids, the engine has ${names.toList()}: $last")
        }
        try {
            coroutineScope {
                connection.start(RtcConfig(), rollsBack = true, events)
                launch {
                    for (offer in bridge.offers) {
                        val told = if (hasMids) offer else offer.replace(Regex("(?m)^a=extmap:.*sdes:mid.*\r?\n"), "")
                        connection.setRemoteDescription(RtcDescription("offer", told))
                        val answer = connection.createAnswer()
                        check(hasMids || "sdes:mid" !in answer.sdp) { "The server can still write mids" }
                        connection.setLocalDescription(answer)
                        bridge.ask("answer", "sdp" to answer.sdp)
                    }
                }
                launch {
                    for (it in bridge.candidates) {
                        connection.addCandidate(
                            RtcCandidate(it.candidate, it.sdpMid, it.sdpMLineIndex ?: 0),
                            null,
                        )
                    }
                }
                bridge.ask("listen")
                join("anna")
                join("cleo")
                // only LiveKit tells people apart by what they encrypt with
                if (encrypts) join("ben", "somebody else's secret")
                bridge.ask("update")
                val count = if (encrypts) 6 else 4
                within("$count lines") { while (people.size < count) delay(100.milliseconds) }
                // its app takes its time
                delay(5.seconds)
                check(
                    people.values.all {
                        it.isUntouched
                    },
                ) { "Something was played before it was decrypted: ${people.values.map { it.now() }}" }

                /** Has everybody go through a cryptor, which on Janus lets them through as they are */
                fun open() = people.values.forEach { it.open(encrypts) }
                open()
                has("anna", "cleo")
                bridge.ask("leave", "name" to "anna")
                join("dora")
                bridge.ask("update")
                // those that come later are told of one by one
                val opening = launch {
                    while (true) {
                        open()
                        delay(200.milliseconds)
                    }
                }
                has("cleo", "dora")
                opening.cancel()
                bridge.offers.close()
                bridge.candidates.close()
            }
        } finally {
            connection.release()
            engine.close()
        }
    }

    /** What the engine's app gets in [line], once it's played */
    @OptIn(EngineApi::class)
    private class Person(private val line: RtcTransceiver) :
        RtcTrack.FrameListener,
        RtcTrack.SampleListener {
        /** How wide its pictures are, when the last one or a block of sound came by [System.nanoTime], and how loud its last second was, from 0 to 1 */
        @Volatile private var width = 0

        @Volatile private var came = 0L

        @Volatile private var loudness = 0.0

        /** How loud each of the last 50 blocks was */
        private val last = ArrayDeque<Int>()

        /** What lets it through, or null as long as nothing may be played */
        private var cryptor: RtcCryptor? = null

        /** Whether nothing came so far */
        val isUntouched get() = width == 0 && loudness == 0.0

        init {
            if (line.isAudio) line.remoteTrack.addSampleListener(this) else line.remoteTrack.addFrameListener(this)
        }

        /** Has it played from now on, if it's encrypted with the secret or, if it isn't [encrypted], as it is */
        fun open(encrypted: Boolean) {
            if (cryptor != null) return
            cryptor = line.decrypt(RtcCryptorRules("LKFrameEncryptionKey".encodeToByteArray())).also {
                it.setKey(0, ListeningServer.SECRET.encodeToByteArray())
                it.turn(encrypted)
            }
        }

        /** The width of its pictures if there are some now, or how loud it is; the other one is null */
        fun now(): Pair<Int?, Double?> {
            val isOver = System.nanoTime() - came > 2_000_000_000
            return if (line.isAudio) null to (if (isOver) 0.0 else loudness) else (if (isOver) 0 else width) to null
        }

        override fun onFrames(count: Int, width: Int, height: Int) {
            this.width = width
            came = System.nanoTime()
        }

        override fun onSamples(data: ByteArray, rate: Int, number: Long) {
            last += (1 until data.size step 2).maxOf { data[it] }.toInt()
            if (last.size > 50) last.removeFirst()
            loudness = last.max() / 127.0
            came = System.nanoTime()
        }
    }

    /** People come, leave and take over each other's lines on the server [kind], and the right ones are seen and heard */
    private fun followsACall(kind: String, withData: Boolean = false) = onServer(kind, withData) { bridge ->
        val channel = if (withData) null else ChannelConfig()
        val peer = webRtc.connect(PeerConfig(channel = channel, audio = AudioConfig(maxIncoming = 8), video = VideoConfig(maxIncoming = 8)))
        listening(bridge, peer) {
            bridge.join("anna")
            bridge.join("ben")
            bridge.ask("update")
            peer.has(bridge, "anna", "ben")
            bridge.join("cleo", simulcast = true)
            bridge.ask("update")
            peer.has(bridge, "anna", "ben", "cleo")
            val cleo = peer.remoteVideos.value.first { it.streamId != null && bridge.whose(it.mid, it.streamId) == "cleo" }
            bridge.ask("leave", "name" to "anna")
            bridge.ask("update")
            peer.has(bridge, "ben", "cleo")
            bridge.join("dora")
            bridge.ask("update")
            peer.has(bridge, "ben", "cleo", "dora")
            // two changes at once
            bridge.ask("leave", "name" to "ben")
            bridge.join("emil")
            bridge.ask("update")
            peer.has(bridge, "cleo", "dora", "emil")
            check(cleo in peer.remoteVideos.value) { "Who stayed all the time has another track now" }
            bridge.ask("hangUp")
            val from = TimeSource.Monotonic.markNow()
            within("the end") { peer.state.first { it == PeerConnectionState.CLOSED } }
            bridge.note("$kind hung up, and it closed after ${from.elapsedNow()}: ${peer.failure}")
        }
    }

    /** Sends the microphone and the camera to the server [kind], and receives them on another connection */
    private fun sendsItsOwn(kind: String) = onServer(kind) { bridge ->
        allowDevices()
        // with sound, both are one stream, whose id the server may pass on
        val sender = webRtc.connect(PeerConfig(audio = AudioConfig(microphone = true, sound = true), video = VideoConfig(camera = true)))
        val listener = webRtc.connect(PeerConfig(audio = AudioConfig(maxIncoming = 8), video = VideoConfig(maxIncoming = 8)))
        try {
            listening(bridge, listener) {
                bridge.join("anna")
                bridge.own = sender
                val offer = sender.createOffer()
                sender.acceptAnswer(bridge.ask("publish", "name" to "me", "sdp" to offer).getString("sdp"))
                sender.startMicrophone()
                sender.startCamera(CameraConfig(width = 640, height = 480))
                bridge.ask("update")
                within("both videos") {
                    while (true) {
                        val names = listener.remoteVideos.value.associate { bridge.whose(it.mid, it.streamId) to it.size.value }
                        if (names.keys == setOf("anna", "me") && names["anna"]?.width == 160 && (names["me"]?.width ?: 0) > 160) break
                        delay(200.milliseconds)
                    }
                }
                within("both voices") {
                    while (true) {
                        val names = listener.stats().audioTracks.mapKeys { (track) -> bridge.whose(track.mid, track.streamId) }
                        // an emulator's microphone is silent
                        if ((names["anna"]?.level ?: 0.0) in 0.07..0.13 && names["me"]?.isPlaying == true) break
                        delay(200.milliseconds)
                    }
                }
            }
        } finally {
            sender.close()
        }
    }

    /** Fails unless exactly these [names] are seen and heard, as the server tells it and as their pictures and voices are */
    private suspend fun PeerConnection.has(bridge: Bridge, vararg names: String) {
        var last = ""
        try {
            within("${names.toList()}", limit = 30.seconds) {
                while (true) {
                    val seen = remoteVideos.value.map { bridge.whose(it.mid, it.streamId) to it.size.value?.width }
                    val heard = stats().audioTracks.map { (track, stats) -> bridge.whose(track.mid, track.streamId) to stats.level }
                    last = "seen: $seen, heard: $heard, ${state.value}"
                    val wanted = names.toSet()
                    val isSeen =
                        seen.size == names.size && seen.toMap().keys == wanted &&
                            seen.all { (name, width) -> width == 160 + 16 * NAMES.indexOf(name) }
                    val isHeard = heard.size == names.size && heard.toMap().keys == wanted &&
                        heard.all { (name, level) -> level in 0.1 * (NAMES.indexOf(name) + 1) * 0.7..0.1 * (NAMES.indexOf(name) + 1) * 1.3 }
                    if (isSeen && isHeard && state.value == PeerConnectionState.OPEN) break
                    delay(200.milliseconds)
                }
            }
            bridge.note(last)
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; $last", ex)
        }
    }

    /** Runs [block] while [peer] answers the offers of the server at [bridge], and closes it */
    private suspend fun listening(bridge: Bridge, peer: PeerConnection, block: suspend () -> Unit) {
        try {
            coroutineScope {
                launch {
                    for (offer in bridge.offers) {
                        val answer = peer.acceptOffer(offer)
                        bridge.ask("answer", "sdp" to answer)
                    }
                }
                launch { for (candidate in bridge.candidates) peer.addCandidate(candidate).await() }
                bridge.ask("listen")
                block()
                bridge.offers.close()
                bridge.candidates.close()
            }
        } finally {
            peer.close()
        }
    }

    /** Gives the app the microphone and the camera, which are made up in an emulator */
    private fun allowDevices() {
        assumeEmulator()
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).forEach {
            allow(it)
        }
        screens.activity()
    }

    /** Runs [block] with a call of its own on the server [kind], where people send [withData] or not, if the test is run next to one */
    private fun onServer(kind: String, withData: Boolean = false, block: suspend (Bridge) -> Unit) {
        assumeTrue("There are no servers", InstrumentationRegistry.getArguments().getString("callServers") == "true")
        runBlocking {
            Bridge().use {
                it.ask("start", "kind" to kind, "data" to withData)
                block(it)
            }
        }
    }

    /** What `servers/bridge.mjs` does for the test, on the computer the emulator is on */
    private class Bridge : Closeable {
        /** The way to it, which emulators have to their computer */
        private val socket = reach()

        /** The number of the last request */
        private val asked = AtomicInteger()

        /** The requests that aren't answered yet, by number */
        private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()

        /** The server's offers to the listener */
        val offers = Channel<String>(Channel.UNLIMITED)

        /** The server's candidates for the listener */
        val candidates = Channel<IceCandidate>(Channel.UNLIMITED)

        /** Who gets the server's candidates for the connection that publishes */
        @Volatile var own: PeerConnection? = null

        init {
            thread(isDaemon = true) {
                runCatching { socket.getInputStream().bufferedReader().forEachLine { got(JSONObject(it)) } }
                waiting.values.forEach { it.completeExceptionally(IllegalStateException("The bridge is gone")) }
            }
        }

        /** Connects to the bridge, once the emulator has a network, which can take a while after it started */
        private fun reach(): Socket {
            val end = TimeSource.Monotonic.markNow() + 60.seconds
            while (true) {
                try {
                    return Socket("10.0.2.2", 8100)
                } catch (ex: IOException) {
                    if (end.hasPassedNow()) throw IllegalStateException("The bridge can't be reached", ex)
                    Thread.sleep(500)
                }
            }
        }

        /** Takes a line of the bridge */
        private fun got(it: JSONObject) {
            when {
                it.has("offer") -> offers.trySend(it.getString("offer"))
                it.has("candidate") -> candidates.trySend(candidate(it.getJSONObject("candidate")))
                it.has("own") -> own?.addCandidate(candidate(it.getJSONObject("own")))
                it.has("error") -> waiting.remove(it.getInt("done"))?.completeExceptionally(IllegalStateException(it.getString("error")))
                else -> waiting.remove(it.getInt("done"))?.complete(it)
            }
        }

        /** An ICE candidate as a browser writes it */
        private fun candidate(it: JSONObject) = IceCandidate(
            it.getString("candidate"),
            it.optString("sdpMid").ifEmpty {
                null
            },
            if (it.isNull("sdpMLineIndex")) null else it.getInt("sdpMLineIndex"),
        )

        /** Has the bridge do [what] with these [values], and returns its answer */
        suspend fun ask(what: String, vararg values: Pair<String, Any?>): JSONObject {
            val number = asked.incrementAndGet()
            val answer = CompletableDeferred<JSONObject>()
            waiting[number] = answer
            val line = JSONObject(mapOf("do" to what, "id" to number, *values)).toString() + "\n"
            socket.getOutputStream().let { synchronized(it) { it.write(line.encodeToByteArray()) } }
            return within("the bridge to $what") { answer.await() }
        }

        /** Has [name], one of [NAMES], join the call and send */
        suspend fun join(name: String, simulcast: Boolean = false) {
            ask("join", "name" to name, "number" to NAMES.indexOf(name), "simulcast" to simulcast)
        }

        /** Has [name], one of [NAMES], join with LiveKit's own client, which encrypts with [secret] and sends pictures with [codec] */
        suspend fun joinEncrypting(name: String, secret: String, codec: String) {
            ask("joinEncrypting", "name" to name, "number" to NAMES.indexOf(name), "secret" to secret, "codec" to codec)
        }

        /** Puts [text] into the bridge's log */
        suspend fun note(text: String) {
            ask("note", "text" to text)
        }

        /** Who sends in the line [mid] with the stream [streamId], as this server tells it */
        suspend fun whose(mid: String, streamId: String?): String? {
            val answer = ask("whose", "mid" to mid, "streamId" to streamId)
            return if (answer.isNull("name")) null else answer.getString("name")
        }

        override fun close() = socket.close()
    }

    private companion object {
        /** The people, whose place in here makes the width of their pictures and the loudness of their voices */
        val NAMES = listOf("anna", "ben", "cleo", "dora", "emil")

        /** The sizes of a video, with the names that LiveKit has for them */
        val LAYERS = listOf(
            VideoLayer("f", maxBitrate = 900_000),
            VideoLayer("h", scaleDownBy = 2.0, maxBitrate = 300_000),
            VideoLayer("q", scaleDownBy = 4.0, maxBitrate = 100_000),
        )

        /** Pictures of 960 by 540 to send in turn, no two alike */
        val BUSY = List(4) { number ->
            val picture = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
            for (y in 0 until 540 step 20) {
                for (x in 0 until 960 step 20) {
                    val color = Color.rgb((x / 4 + number * 60) % 256, (y / 2 + number * 30) % 256, (x + y) / 6 % 256)
                    picture.setPixels(IntArray(400) { color }, 0, 20, x, y, 20, 20)
                }
            }
            ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        }
    }
}
