package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.AudioCodec
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.ConnectionStats
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoCodec
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoLayer
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Checks of the codecs and the limits for bits with [webRtc]: two of its connections that send each other pictures a web page draws, and a tone if [bothPlay]. That can't be
 * on iOS, which pauses one of two connections that play. Neither uses a device.
 */
class CodecTests(private val webRtc: TinyWebRtc, private val bothPlay: Boolean = true) {
    /** Each side sends with what it likes, whatever the other one likes; a side that doesn't care goes by the other's wish */
    @Throws(Exception::class)
    suspend fun sendsWithWhatEachSideLikes(page: WebPage) {
        val pictures = page.pictures(320, 240)
        exchange(
            pictures,
            sending(listOf(VideoCodec.VP9), listOf(AudioCodec.PCMU)),
            sending(listOf(VideoCodec.VP8), listOf(AudioCodec.G722)),
        ) {
                one,
                other,
            ->
            one.sendsWith(VideoCodec.VP9, AudioCodec.PCMU)
            other.sendsWith(VideoCodec.VP8, AudioCodec.G722)
        }
        // whichever of them offers
        exchange(pictures, sending(listOf(VideoCodec.VP9), listOf(AudioCodec.PCMA)), sending()) { one, other ->
            one.sendsWith(VideoCodec.VP9, AudioCodec.PCMA)
            other.sendsWith(VideoCodec.VP9, AudioCodec.PCMA)
        }
        exchange(pictures, sending(), sending(listOf(VideoCodec.VP9), listOf(AudioCodec.PCMA))) { one, other ->
            one.sendsWith(VideoCodec.VP9, AudioCodec.PCMA)
            other.sendsWith(VideoCodec.VP9, AudioCodec.PCMA)
        }
    }

    /** What the web view doesn't have changes nothing, and one it has comes next */
    @Throws(Exception::class)
    suspend fun goesOnWithoutACodecThereIsnt(page: WebPage) {
        val support = webRtc.mediaSupport()
        println("The web view sends ${support.sentVideo} and ${support.audio}, and shows ${support.receivedVideo}")
        check(support.sentVideo.containsAll(setOf(VideoCodec.VP8, VideoCodec.VP9)) && support.receivedVideo.containsAll(support.sentVideo))
        check(support.audio == AudioCodec.entries.toSet())
        val missing = VideoCodec.entries - support.sentVideo
        exchange(page.pictures(320, 240), sending(missing + VideoCodec.VP9), sending()) { one, _ ->
            one.sendsWith(VideoCodec.VP9, AudioCodec.OPUS)
        }
    }

    /**
     * Pictures arrive with H.264 as the first wish, in every size: some devices have an encoder for it that gives none, without a word, or that WebRTC finds broken.
     * It says what was used, as that's another one then.
     */
    @Throws(Exception::class)
    suspend fun showsPicturesThoughTheEncoderGivesNone(page: WebPage) {
        for ((width, height) in listOf(320 to 240, 640 to 480)) {
            val wish = listOf(VideoCodec.H264, VideoCodec.VP8)
            exchange(page.pictures(width, height), sending(wish), sending(wish)) { one, other ->
                val start = TimeSource.Monotonic.markNow()
                for (peer in listOf(one, other)) {
                    within("a picture of $width by $height") { while (peer.remoteVideo.value?.size?.value == null) delay(100.milliseconds) }
                }
                println(
                    "With H.264 first, pictures of $width by $height came after ${start.elapsedNow()}, with ${one.stats().videoCodec} and ${other.stats().videoCodec}",
                )
                // and they go on
                val before = other.stats().bytesSent!!
                delay(5.seconds)
                check(other.stats().bytesSent!! - before > 20_000) { "Nothing more came" }
            }
        }
    }

    /** A side that sends its video in several sizes gives another app the largest, also in a web view that can't do that, and whoever offers */
    @Throws(Exception::class)
    suspend fun givesAnotherAppTheLargestOfSeveralSizes(page: WebPage) {
        println("The web view sends several sizes: ${webRtc.mediaSupport().layers}")
        val layers = listOf(VideoLayer("f"), VideoLayer("h", scaleDownBy = 2.0), VideoLayer("q", scaleDownBy = 4.0, maxBitrate = 100_000))
        val several = PeerConfig(video = VideoConfig(pictures = true, layers = layers))
        val single = PeerConfig(video = VideoConfig(pictures = true))
        for ((one, other) in listOf(several to single, single to several)) {
            exchange(page.pictures(640, 480), one, other) { answering, offering ->
                val seen = if (one === several) offering else answering
                var size: Any? = null
                within("the largest size, and not $size") {
                    while (seen.remoteVideo.value?.size?.value?.width != 640) {
                        size = seen.remoteVideo.value?.size?.value
                        delay(200.milliseconds)
                    }
                }
            }
        }
    }

    /** A limit counts from the start, can change at any time, on both sides, and ends */
    @Throws(Exception::class)
    suspend fun keepsToTheLimits(page: WebPage) {
        exchange(
            page.pictures(640, 480),
            PeerConfig(video = VideoConfig(pictures = true, maxBitrate = 150_000)),
            PeerConfig(video = VideoConfig(pictures = true)),
        ) {
                one,
                other,
            ->
            other.limitVideo(150_000)
            for (peer in listOf(one, other)) peer.uses { it in 40..230 }
            one.limitVideo(500_000)
            one.uses { it in 270..700 }
            other.uses { it in 40..230 }
            one.limitVideo(null)
            one.uses { it > 750 }
        }
    }

    /** What a side sends with all that this test can, and likes the codecs [video] and [audio] */
    private fun sending(video: List<VideoCodec> = emptyList(), audio: List<AudioCodec> = emptyList()) = PeerConfig(
        audio = if (bothPlay) AudioConfig(sound = true, codecs = audio) else null,
        video = VideoConfig(pictures = true, codecs = video),
    )

    /** Runs [block] with a connection of [one] to [other], which offers, while both send [pictures] in turn, and noise if they can */
    private suspend fun exchange(
        pictures: List<ByteArray>,
        one: PeerConfig,
        other: PeerConfig,
        block: suspend (PeerConnection, PeerConnection) -> Unit,
    ) = webRtc.connected(offeringConfig = other, answeringConfig = one) { offering, answering ->
        coroutineScope {
            val all = listOf(offering to other, answering to one).map { (peer, config) ->
                launch {
                    send(
                        peer,
                        pictures,
                        config.audio != null,
                    )
                }
            }
            block(answering, offering)
            all.forEach { it.cancelAndJoin() }
        }
    }

    /** Has [peer] send [pictures] in turn, some 15 a second, and noise if it's to have [sound] */
    private fun CoroutineScope.send(peer: PeerConnection, pictures: List<ByteArray>, sound: Boolean) {
        var turn = 0
        launch {
            peer.sendPictures {
                delay(60.milliseconds)
                pictures[turn++ % pictures.size]
            }
        }
        // what's quiet takes next to nothing
        if (sound) launch { peer.sendSound(8_000) { tone(8_000, 800, 1000) } }
    }

    /** Fails unless this side gets to send with these, as far as it sends sound */
    private suspend fun PeerConnection.sendsWith(video: VideoCodec, audio: AudioCodec) {
        var stats = ConnectionStats()
        try {
            within("$video and $audio", limit = 30.seconds) {
                while (stats.videoCodec != video || (bothPlay && stats.audioCodec != audio)) {
                    delay(200.milliseconds)
                    stats = stats()
                }
            }
        } catch (ex: IllegalStateException) {
            throw IllegalStateException("It sends with ${stats.videoCodec} and ${stats.audioCodec} instead of $video and $audio", ex)
        }
    }

    /** Fails unless this side gets to send as many kbit/s as [fits], over 3 seconds */
    private suspend fun PeerConnection.uses(fits: (Long) -> Boolean) {
        val seen = mutableListOf<Long>()
        while (seen.isEmpty() || !fits(seen.last())) {
            check(seen.size < 12) { "It sent $seen kbit/s, which doesn't fit" }
            val before = stats().bytesSent!!
            delay(3.seconds)
            seen += (stats().bytesSent!! - before) * 8 / 3000
        }
        println("It sent $seen kbit/s")
    }
}

/** Some pictures of [width] by [height] pixels with much in them, no two alike, so that an encoder takes all the bits it gets */
private suspend fun WebPage.pictures(width: Int, height: Int): List<ByteArray> = List(8) { number ->
    drawnPicture {
        run(
            """(() => { const c = document.createElement('canvas'), x = c.getContext('2d'); c.width = $width; c.height = $height;
            for (let i = 0; i < 600; i++) { x.fillStyle = 'hsl(' + (i * 47 + $number * 90) % 360 + ',90%,' + (20 + i % 60) + '%)';
            x.fillRect((i * 97 + $number * 61) % $width, (i * 53 + $number * 37) % $height, 8 + i % 40, 8 + i % 30); }
            return c.toDataURL('image/jpeg', 0.8).split(',')[1]; })()""",
        )
    }
}
