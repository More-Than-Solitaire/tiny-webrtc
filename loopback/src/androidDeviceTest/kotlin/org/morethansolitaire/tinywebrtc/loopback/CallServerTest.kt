package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.CameraConfig
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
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
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, it)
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
    }
}
