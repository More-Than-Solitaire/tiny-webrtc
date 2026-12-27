package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.AudioBlock
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.AudioTrack
import org.morethansolitaire.tinywebrtc.EncryptionConfig
import org.morethansolitaire.tinywebrtc.EncryptionKey
import org.morethansolitaire.tinywebrtc.MicrophoneState
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.UnreviewedEncryption
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Checks of the sound that an app gets as samples, with [webRtc]: one connection sends tones, and nothing is played aloud. Only [givesTheMicrophone] opens one, which has to be made up. */
class SamplesTests(private val webRtc: TinyWebRtc) {
    /** Gives what the other side sends, at the right pitch, as loud as it's sent though it's muted here, without a gap, to everybody who collects it */
    @Throws(Exception::class)
    suspend fun givesWhatTheOtherSideSends() = sending { peer, _ ->
        peer.volume = 0.0
        val track = peer.remoteAudios.value.single()
        coroutineScope {
            val both = List(2) { async { track.samples.tone() } }
            for (one in both) {
                val blocks = one.await()
                check(blocks.first().number > 0 && blocks.zipWithNext().all { (a, b) -> b.number == a.number + 1 }) { "Blocks are missing" }
                check(blocks.all { it.samples.size == it.sampleRate / 50 }) { "They aren't 20 ms long" }
            }
        }
    }

    /** Gives 50 blocks a second, no more and no fewer, whatever else goes on, and stops with the one who collects them */
    @Throws(Exception::class)
    suspend fun givesThemInTime() = sending { peer, other ->
        val track = peer.remoteAudios.value.single()
        // the first is there once the web view is ready
        val began = CompletableDeferred<TimeSource.Monotonic.ValueTimeMark>()
        coroutineScope {
            // more would keep an emulator so busy that the blocks come late
            val noise = launch {
                while (true) {
                    other.send("x".repeat(10_000))
                    delay(100)
                }
            }
            val count = async {
                var last: Duration = Duration.ZERO
                val blocks = track.samples.transformWhile { block ->
                    if (block.number == 0L) began.complete(TimeSource.Monotonic.markNow())
                    last = began.await().elapsedNow()
                    emit(block)
                    last < 6.seconds
                }.toList()
                (blocks.last().number + 1) / (last.inWholeMilliseconds / 1000.0)
            }
            val rate = within("6 seconds of sound", limit = 60.seconds) { count.await() }
            check(rate in 45.0..55.0) { "There were $rate blocks a second" }
            noise.cancelAndJoin()
        }
        // again, from 0
        check(within("the first block again") { track.samples.first() }.number == 0L) { "It doesn't begin with 0" }
    }

    /** With all of the app's sound outputs in use, they wait, and come by themselves once there's one again */
    @Throws(Exception::class)
    suspend fun waitsForASoundOutput(page: WebPage) = sending { peer, _ ->
        peer.volume = 0.0
        val track = peer.remoteAudios.value.single()
        // the one that sends has its own by then
        track.samples.tone()
        page.runSoon("var errors = []; ''")
        page.runSoon(SendSoundTests.OUTPUTS_PAGE)
        // Connections of the tests before can still have some, for as long as their pages are kept. So whenever one gets free, it's taken as well, until none is left.
        val began = TimeSource.Monotonic.markNow()
        var rounds = 0
        val used = within("every output to be taken", 90.seconds) {
            var before: String
            do {
                rounds++
                page.runSoon("filled = ''; outputs = outputs.filter((it) => it.currentTime > 0 || (it.close(), false)); fill(); ''")
                before = page.next("filled")
            } while (before.startsWith("all") && withTimeoutOrNull(3.seconds) { track.samples.first() } != null)
            before
        }
        println("Sound outputs in use beside the sender's: $used, after $rounds rounds and ${began.elapsedNow()}")
        coroutineScope {
            val heard = async { track.samples.tone() }
            // so that it looks for one before there is one
            delay(1.seconds)
            page.runSoon("outputs.forEach((it) => it.close()); ''")
            heard.await()
        }
    }

    /** Ends when the connection does, without an error, and there's nothing for one who comes later */
    @Throws(Exception::class)
    suspend fun endsWithTheConnection() = sending { peer, _ ->
        val track = peer.remoteAudios.value.single()
        coroutineScope {
            val begun = CompletableDeferred<Unit>()
            val all = async {
                track.samples.collect { begun.complete(Unit) }
                "over"
            }
            within("the first block") { begun.await() }
            peer.close()
            check(within("the end", limit = 5.seconds) { all.await() } == "over") { "It ended otherwise" }
        }
        check(within("nothing", limit = 5.seconds) { track.samples.toList() }.isEmpty()) { "There's still sound" }
    }

    /** Gives the microphone while it's on, which starts after somebody listens, and again when it starts again */
    @Throws(Exception::class)
    suspend fun givesTheMicrophone() = sending(AudioConfig(microphone = true, samples = true)) { peer, _ ->
        coroutineScope {
            var last = -1L
            var count = 0
            val listening = launch {
                peer.microphoneSamples.collect {
                    check(it.number == last + 1) { "${it.number} came after $last" }
                    last = it.number
                    count++
                }
            }
            delay(2.seconds)
            check(count == 0) { "There's sound of a microphone that's off" }
            repeat(2) {
                val before = count
                peer.startMicrophone()
                within("the microphone's sound") { while (count < before + 50) delay(20) }
                peer.stopMicrophone()
                within("the microphone to be off") { peer.microphone.first { it == MicrophoneState.OFF } }
                delay(1.seconds)
                val after = count
                delay(1.seconds)
                check(count == after) { "It goes on with the microphone off" }
            }
            listening.cancelAndJoin()
        }
    }

    /** Gives an encrypted voice as it is with its key, and only silence as long as there's another */
    @OptIn(UnreviewedEncryption::class)
    @Throws(Exception::class)
    suspend fun givesOnlyWhatItCanDecrypt() {
        val (right, wrong) = listOf("a", "b").map { EncryptionKey(it.repeat(16).encodeToByteArray()) }
        sending(AudioConfig(samples = true), right to wrong) { peer, _ ->
            val samples = peer.remoteAudios.value.single().samples
            val loudest = within("5 seconds") { samples.take(250).toList() }.maxOf { block -> block.samples.maxOf { abs(it.toInt()) } }
            check(loudest == 0) { "It hears something of $loudest" }
            peer.setEncryptionKey(right)
            samples.tone()
        }
    }

    /** Refuses it for a connection that wasn't asked to, which has no address for it */
    @Throws(Exception::class)
    suspend fun hasToBeAskedFor() = sending(AudioConfig(microphone = true)) { peer, _ ->
        val track = peer.remoteAudios.value.single()
        for (ask in listOf<() -> Unit>({ track.samples }, { peer.microphoneSamples })) {
            val refusal = runCatching(ask).exceptionOrNull()
            check(refusal is IllegalStateException && "samples = true" in refusal.message.orEmpty()) { "It gave $refusal" }
        }
    }

    /**
     * Runs [block] with a connection that has [audio], and the one that sends it a tone of 1000 Hz; they encrypt it if there are [keys], the first
     * of which is that of the one that sends
     */
    @OptIn(UnreviewedEncryption::class)
    private suspend fun sending(
        audio: AudioConfig = AudioConfig(samples = true),
        keys: Pair<EncryptionKey, EncryptionKey>? = null,
        block: suspend (PeerConnection, PeerConnection) -> Unit,
    ) {
        val sends = PeerConfig(audio = AudioConfig(sound = true), encryption = keys?.let { EncryptionConfig(it.first) })
        val listens = PeerConfig(audio = audio, encryption = keys?.let { EncryptionConfig(it.second) })
        webRtc.connected(offeringConfig = sends, answeringConfig = listens) { other, peer ->
            coroutineScope {
                val tone = ShortArray(4_800) { (sin(2 * PI * 1000 * it / 48_000) * 9_830).toInt().toShort() }
                val sending = launch { other.sendSound { tone } }
                block(peer, other)
                sending.cancelAndJoin()
            }
        }
    }

    /** The blocks of a second that has the tone of 1000 Hz all the time, once that arrives */
    private suspend fun Flow<AudioBlock>.tone(): List<AudioBlock> {
        var heard = emptyList<AudioBlock>()
        var last = ""
        try {
            within("a second with the tone") {
                first { block ->
                    val (tone, all) = block.levels()
                    last = "$tone of $all in block ${block.number}"
                    // 0.3 is sent, and hardly anything else may be in it
                    heard = if (tone in 0.2..0.4 && all < tone * 1.2) heard + block else emptyList()
                    heard.size == 50
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("${ex.message}; it was $last", ex)
        }
        return heard
    }

    /** How loud 1000 Hz is in this block, and how loud all of it, as a tone would have to be */
    private fun AudioBlock.levels(): Pair<Double, Double> {
        val turn = 2 * PI * 1000 / sampleRate
        val a = samples.indices.sumOf { samples[it] * cos(turn * it) }
        val b = samples.indices.sumOf { samples[it] * sin(turn * it) }
        return 2 * sqrt(a * a + b * b) / samples.size / 32_768 to sqrt(2 * samples.sumOf { it.toDouble() * it } / samples.size) / 32_768
    }
}
