package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.FactoryPage
import org.morethansolitaire.tinywebrtc.engine.RtcCodec
import org.morethansolitaire.tinywebrtc.engine.RtcCryptorRules
import org.morethansolitaire.tinywebrtc.engine.RtcDescription
import org.morethansolitaire.tinywebrtc.engine.RtcDirection
import org.morethansolitaire.tinywebrtc.engine.RtcEncoding
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcLines
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests of a connection's lines, with the test posting as the page's script does */
class RtcLinesTest {
    /** The scripts since the last [ran] */
    private val scripts = mutableListOf<String>()

    /** What the app was told, by the ids of the other side's tracks */
    private val news = mutableListOf<String>()

    /** What went wrong */
    private val problems = mutableListOf<String>()

    /** A page that only takes note of its scripts */
    private inner class FakePage : ScriptPage {
        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) = listener.onPosted("ready")

        override fun refusal(device: Device): String? = null

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) = Unit
    }

    /** The engine that the connection belongs to */
    private val engine =
        RtcEngine(
            { FakePage() },
            object : EngineThread {
                override fun post(block: Runnable): Boolean {
                    block.run()
                    return true
                }

                override fun call(block: Runnable) = block.run()

                override fun postDelayed(block: Runnable, delayMs: Long) = Unit

                override fun cancel(block: Runnable) = Unit

                override fun end() = Unit
            },
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) = Unit

                override fun onMicrophoneRefused(reason: String) = Unit

                override fun onMicrophoneLost(reason: String) = Unit

                override fun onCodecs() = Unit

                override fun onProblem(text: String, isError: Boolean) {
                    problems += text
                }
            },
        )

    /** Where the connection is */
    private val page: FactoryPage = engine.page().also { scripts.clear() }

    /** The last answer */
    private var answer: RtcDescription? = null

    /** The lines of the connection 3 */
    private val lines =
        RtcLines(engine, page, 3, encrypts = false, { answer }) { added, removed ->
            news += "+${added.map { it.remoteTrack.id }} -${removed.map { it.remoteTrack.id }}"
        }

    /** The scripts since the last call, without the one that tells the page of a track */
    private fun ran(): List<String> = scripts.filterNot { it.startsWith("newTrack") }.also { scripts.clear() }

    /** A track of the microphone */
    private fun track(id: String): RtcTrack = engine.microphone(id)

    /** Posts what's in all lines, each as `key kind track direction mid now tones stopped receives streams…` */
    private fun posts(vararg all: String) = lines.onPosted("lines", 0, all.joinToString("\n"))

    /** An encoding with nothing but [maxBitrate] */
    private fun encoding(maxBitrate: Int?) = RtcEncoding("", true, null, maxBitrate, null, null, null, null)

    @Test
    fun aTrackGetsALineAndItsIdIsTheSenders() {
        val sender = lines.addTrack(track("mic"), listOf("me", "a'b"))
        assertEquals(
            listOf("at(3).addTrack(1, 1, ${FactoryPage.quote("mic")}, [${FactoryPage.quote("me")}, ${FactoryPage.quote("a'b")}, ])"),
            ran(),
        )
        assertEquals("mic", sender.id)
        assertEquals(listOf(sender.transceiver), lines.all())
        assertSame(sender, sender.transceiver.sender)
        assertEquals(RtcDirection.SEND_RECV, sender.transceiver.direction)
        assertNull(sender.transceiver.mid)
    }

    @Test
    fun aTrackIsSentOnceAndNoTwoSendersHaveTheSameId() {
        val mic = track("mic")
        lines.addTrack(mic, emptyList())
        assertFailsWith<IllegalStateException> { lines.addTrack(mic, emptyList()) }
        // an app can send it in another line all the same, or another one with its id
        val again = lines.add(RtcTrack.AUDIO, mic, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        assertNotEquals("mic", again.sender.id)
        assertNotEquals("mic", lines.addTrack(track("mic"), emptyList()).id)
    }

    @Test
    fun aFreeLineIsUsedAgainAndOneThatSentIsNot() {
        val first = lines.add(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
        val video = lines.add(RtcTrack.VIDEO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
        val sender = lines.addTrack(track("mic"), listOf("me"))
        assertSame(first, sender.transceiver)
        assertEquals(RtcDirection.SEND_RECV, first.direction)
        assertEquals(listOf("me"), sender.streams)
        posts("1 audio a sendrecv 0 sendrecv false false false", "2 video v recvonly 1 recvonly false false false")
        assertTrue(lines.removeTrack(sender))
        assertEquals(RtcDirection.RECV_ONLY, first.direction)
        val next = lines.addTrack(track("other"), emptyList())
        assertNotSame(first, next.transceiver)
        assertEquals(listOf(first, video, next.transceiver), lines.all())
    }

    @Test
    fun aNewLineIsAsTheAppWantsIt() {
        val encodings =
            listOf(
                RtcEncoding("f", true, null, null, 15, null, "high", null),
                RtcEncoding("h", false, 2.0, 9, null, "L1T3", null, null),
            )
        val line = lines.add(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), encodings)
        val sizes =
            "{ active: true, rid: ${FactoryPage.quote(
                "f",
            )}, maxBitrate: null, maxFramerate: 15, networkPriority: ${FactoryPage.quote("high")} }, " +
                "{ active: false, rid: ${FactoryPage.quote("h")}, scaleResolutionDownBy: 2.0, maxBitrate: 9, maxFramerate: null, " +
                "scalabilityMode: ${FactoryPage.quote("L1T3")} }, "
        assertEquals(
            listOf("at(3).addTransceiver(1, 'video', null, ${FactoryPage.quote(line.sender.id)}, [], 'sendonly', [$sizes])"),
            ran(),
        )
        assertEquals(encodings, line.sender.encodings)
        assertFailsWith<IllegalStateException> { lines.add(RtcTrack.VIDEO, null, RtcDirection.STOPPED, emptyList(), emptyList()) }
        assertEquals(listOf(line), lines.all())
    }

    @Test
    fun aTrackThatIsOverOrTheOtherSidesIsNotSent() {
        val over = track("over").also { it.end() }
        val sender = lines.addTrack(track("mic"), emptyList())
        for (it in listOf(over, sender.transceiver.remoteTrack)) {
            assertFailsWith<IllegalStateException> { lines.addTrack(it, emptyList()) }
            assertFailsWith<IllegalStateException> { lines.add(RtcTrack.AUDIO, it, RtcDirection.SEND_RECV, emptyList(), emptyList()) }
            assertFalse(lines.setTrack(sender, it))
        }
        assertEquals("mic", sender.track?.id)
        assertEquals(1, lines.all().size)
    }

    @Test
    fun aSenderGoesOnWithAnotherTrackOfItsKindAndLetsGoOfTheOneBefore() {
        val before = track("before")
        val sender = lines.addTrack(before, emptyList())
        before.release()
        assertFalse(before.isEnded)
        ran()
        assertFalse(lines.setTrack(sender, engine.video("camera", engine.source())))
        assertFalse(before.isEnded)
        assertTrue(lines.setTrack(sender, track("after")))
        assertTrue(before.isEnded)
        assertTrue("at(3).setTrack(1, 3)" in ran())
        assertTrue(lines.setTrack(sender, null))
        assertNull(sender.track)
        assertEquals(listOf("at(3).setTrack(1, null)"), ran())
    }

    @Test
    fun aRemovedTrackIsLetGoAndItsSenderStays() {
        val mic = track("mic")
        val sender = lines.addTrack(mic, emptyList())
        mic.release()
        ran()
        assertTrue(lines.removeTrack(sender))
        assertTrue(mic.isEnded)
        assertEquals(listOf("at(3).removeTrack(1)", "endTrack(1)"), ran())
        assertTrue(lines.removeTrack(sender))
        assertEquals(emptyList(), ran())
        assertEquals(listOf(sender), lines.all().map { it.sender })
        val others = RtcLines(engine, page, 4, encrypts = false, { null }) { _, _ -> }
        assertFalse(others.removeTrack(sender))
    }

    @Test
    fun theOtherSidesLinesAreThereAndTheAppHearsWhatChanged() {
        posts("-1 audio a recvonly 0  false false true them all", "-2 video v recvonly 1  false false false")
        val (audio, video) = lines.all()
        assertEquals(listOf("them", "all"), audio.remoteStreams)
        assertNull(video.remoteStreams)
        assertEquals(listOf("0", "1"), lines.all().map { it.mid })
        assertNull(audio.currentDirection)
        assertEquals(RtcDirection.RECV_ONLY, audio.direction)
        assertTrue(audio.isAudio && !video.isAudio)
        posts("-1 audio a recvonly 0 recvonly false false true other", "-2 video v recvonly 1 recvonly false false true")
        assertEquals(listOf("other"), audio.remoteStreams)
        assertEquals(emptyList(), video.remoteStreams)
        posts("-1 audio a recvonly 0 inactive false false false", "-2 video v recvonly 1 recvonly false false true")
        assertEquals(listOf("+[a] -[]", "+[v] -[]", "+[] -[a]"), news)
    }

    @Test
    fun aLineThatEndedIsGoneAndOneTheWebViewHasNotYetIsNot() {
        val mic = track("mic")
        val sender = lines.addTrack(mic, emptyList())
        mic.release()
        posts("1 audio a sendrecv 0 sendrecv true false true them")
        val fresh = lines.add(RtcTrack.VIDEO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
        // it's still in the description, and then it isn't
        posts("1 audio a stopped 0  false true false")
        assertTrue(sender.transceiver.isStopped)
        assertEquals(RtcDirection.STOPPED, sender.transceiver.direction)
        assertNull(sender.track)
        assertTrue(mic.isEnded && sender.transceiver.remoteTrack.isEnded)
        assertEquals(listOf(sender.transceiver, fresh), lines.all())
        posts()
        assertEquals(listOf(fresh), lines.all())
        assertFalse(fresh.isStopped)
        assertEquals(listOf("+[${sender.transceiver.remoteTrack.id}] -[]", "+[] -[${sender.transceiver.remoteTrack.id}]", "+[] -[]"), news)
    }

    @Test
    fun aLineThatVanishesWhileItReceivesHasEnded() {
        posts("-1 audio a recvonly 0 recvonly false false true them")
        val line = lines.all().single()
        posts()
        assertTrue(line.isStopped && line.remoteTrack.isEnded)
        assertEquals(emptyList(), lines.all())
        assertEquals("+[] -[a]", news.last())
    }

    @Test
    fun aTrackThatWentIntoAnotherLineTakesItsSenderAlong() {
        // the other side's line is there, but the app hasn't heard of it when it adds its track
        val sender = lines.addTrack(track("mic"), listOf("me"))
        val expected = sender.transceiver
        ran()
        lines.onPosted("sender", 1, "-1 false")
        assertEquals(listOf("at(3).settled(1)"), ran())
        val line = lines.all().single()
        assertNotSame(expected, line)
        assertEquals(-1, line.key)
        assertSame(sender, line.sender)
        assertSame(line, sender.transceiver)
        assertEquals("mic", sender.track?.id)
        assertTrue(lines.setTrack(sender, null))
        assertEquals(listOf("at(3).setTrack(-1, null)"), ran())
    }

    @Test
    fun aTrackThatWentIntoAnotherLineLeavesTheFirstOneIfThatIsThere() {
        posts("-1 audio a recvonly 0  false false true them")
        val (known) = lines.all()
        val sender = lines.addTrack(track("mic"), emptyList())
        assertSame(known, sender.transceiver)
        // the web view made another one, as that had been used
        lines.onPosted("sender", -1, "-2 true")
        val (first, second) = lines.all()
        assertSame(known, first)
        assertSame(sender, second.sender)
        assertEquals(RtcDirection.SEND_RECV, second.direction)
        assertNotSame(sender, first.sender)
        assertNull(first.sender.track)
        assertEquals(RtcDirection.RECV_ONLY, first.direction)
        // nobody knows such a line, or not any more
        lines.onPosted("sender", 9, "-3 true")
        assertEquals(2, lines.all().size)
    }

    @Test
    fun aLineIsStoppedAtOnceOrWithTheNextDescription() {
        val now = lines.addTrack(track("now"), emptyList()).transceiver
        val later = lines.addTrack(track("later"), emptyList()).transceiver
        ran()
        lines.stop(now, true)
        lines.stop(later, false)
        lines.stop(now, true)
        assertEquals(listOf("at(3).stopLine(1)", "at(3).stopLine(2)"), ran())
        assertTrue(now.isStopped)
        assertFalse(later.isStopped)
        assertFalse(lines.setDirection(now, RtcDirection.SEND_RECV))
        assertFalse(lines.setTrack(now.sender, null))
        assertFalse(lines.prefer(now, emptyList()))
        assertFalse(lines.setParameters(now.sender, listOf(encoding(null)), null))
        assertFalse(lines.setDirection(later, RtcDirection.STOPPED))
        assertTrue(lines.setDirection(later, RtcDirection.INACTIVE))
        assertEquals(listOf("at(3).setDirection(2, 'inactive')"), ran())
    }

    @Test
    fun tonesAreSentWhileTheyCanBeAndOnlyThoseThereAre() {
        val sender = lines.addTrack(track("mic"), emptyList())
        assertFalse(lines.sendTones(sender, "1", 100, 50))
        posts("1 audio a sendrecv 0 sendrecv true false false")
        assertTrue(lines.takesTones(sender))
        ran()
        for (tones in listOf("1x", "E", " ")) assertFalse(lines.sendTones(sender, tones, 100, 50), tones)
        assertFalse(lines.sendTones(sender, "1", 39, 50))
        assertFalse(lines.sendTones(sender, "1", 6001, 50))
        assertFalse(lines.sendTones(sender, "1", 100, 29))
        assertEquals(listOf(100, 50), listOf(sender.toneMs, sender.gapMs))
        assertTrue(lines.sendTones(sender, "09ADad*#,", 40, 30))
        assertEquals(listOf("at(3).sendTones(1, ${FactoryPage.quote("09ADad*#,")}, 40, 30)"), ran())
        assertEquals("09ADad*#,", sender.tones)
        lines.onPosted("tones", 1, "#,")
        assertEquals("#,", sender.tones)
        lines.onPosted("tones", 1, "")
        assertEquals("", sender.tones)
        lines.removeTrack(sender)
        assertFalse(lines.takesTones(sender))
    }

    @Test
    fun aConnectionThatEncryptsSendsNoTonesAndSaysWhyOnce() {
        val shut = RtcLines(engine, page, 5, encrypts = true, { null }) { _, _ -> }
        val sender = shut.addTrack(track("mic"), emptyList())
        // though a page said that it can
        shut.onPosted("lines", 0, "1 audio a sendrecv 0 sendrecv true false false")
        ran()
        problems.clear()
        repeat(2) {
            assertFalse(shut.sendTones(sender, "1", 100, 50))
            assertFalse(shut.takesTones(sender))
        }
        assertEquals("", sender.tones)
        assertEquals(emptyList(), ran())
        assertEquals(1, problems.size)
        assertTrue("dial tones" in problems.single(), problems.single())
    }

    @Test
    fun parametersAreKeptAsTheAppSetThemAndHaveToBeAsManyAsThereAre() {
        val sender = lines.addTrack(track("mic"), emptyList())
        ran()
        assertFalse(lines.setParameters(sender, emptyList(), null))
        assertFalse(lines.setParameters(sender, listOf(encoding(1), encoding(2)), null))
        assertEquals(emptyList(), ran())
        val wanted = listOf(encoding(9))
        assertTrue(lines.setParameters(sender, wanted, "balanced"))
        assertEquals(wanted, sender.encodings)
        assertEquals("balanced", sender.preference)
        assertTrue(lines.setParameters(sender, listOf(encoding(null)), null))
        assertEquals(
            listOf(
                "at(3).setParameters(1, { encodings: [{ active: true, maxBitrate: 9, maxFramerate: null }, ], " +
                    "degradationPreference: ${FactoryPage.quote("balanced")} }, 25)",
                "at(3).setParameters(1, { encodings: [{ active: true, maxBitrate: null, maxFramerate: null }, ], degradationPreference: null }, 25)",
            ),
            ran(),
        )
        lines.onPosted("parameters", 1, "Error: no")
        lines.onPosted("preferences", 1, "Error: none")
        assertEquals(
            listOf("The parameters of a sender weren't set: Error: no", "The codecs of a line weren't chosen: Error: none"),
            problems,
        )
        assertFalse(lines.onPosted("candidate", 0, ""))
    }

    @Test
    fun aLinePrefersCodecsAndASenderIsInOtherStreams() {
        val sender = lines.addTrack(track("mic"), listOf("one"))
        ran()
        assertTrue(lines.prefer(sender.transceiver, listOf(RtcCodec("audio/opus", 48_000, 2, "minptime=10"))))
        lines.setStreams(sender, listOf("two"))
        assertEquals(listOf("two"), sender.streams)
        assertEquals(
            listOf(
                "at(3).preferCodecs(1, [[${FactoryPage.quote("audio/opus")}, ${FactoryPage.quote("minptime=10")}], ])",
                "at(3).setStreams(1, [${FactoryPage.quote("two")}, ])",
            ),
            ran(),
        )
    }

    @Test
    fun whoeverWatchesALineHearsThatSomethingArrives() {
        posts("-1 audio a recvonly 0 recvonly false false true them")
        val line = lines.all().single()
        val heard = mutableListOf<Boolean>()
        lines.onPosted("arrives", -1, "first")
        ran()
        lines.watch(line, RtcTransceiver.Watcher { heard += it })
        assertEquals(listOf("at(3).watch(-1)"), ran())
        lines.onPosted("arrives", -1, "first")
        lines.onPosted("arrives", -1, "again")
        lines.watch(line, null)
        lines.onPosted("arrives", -1, "again")
        assertEquals(listOf(true, false), heard)
        assertEquals(emptyList(), ran())
    }

    @Test
    fun statsAreAskedOfTheLineATrackIsIn() {
        val sender = lines.addTrack(track("mic"), emptyList())
        ran()
        lines.askStats(5, sender)
        lines.askStats(6, sender.transceiver)
        assertTrue(lines.askStats(7, sender.track!!))
        assertTrue(lines.askStats(8, sender.transceiver.remoteTrack))
        assertFalse(lines.askStats(9, track("other")))
        assertEquals(listOf("5, 1, true", "6, 1, false", "7, 1, true", "8, 1, false").map { "at(3).tellLineStats($it)" }, ran())
    }

    @Test
    fun theOtherSidesTrackIsPlayedAsTheAppWantsAndASeenOneHasAName() {
        posts("-1 audio a recvonly 0 recvonly false false true", "-2 video v recvonly 1 recvonly false false true")
        val (audio, video) = lines.all()
        audio.remoteTrack.setVolume(0.5)
        assertEquals(listOf("at(3).hear(-1, true, 0.5)"), ran())
        assertEquals(listOf("3/-1", "3/-2"), listOf(audio.remoteTrack.feed, video.remoteTrack.feed))
    }

    @Test
    fun nothingHappensOnceTheConnectionIsOverAndSendersStillSayWhatTheyHad() {
        val mic = track("mic")
        val sender = lines.addTrack(mic, emptyList())
        mic.release()
        posts("1 audio a sendrecv 0 sendrecv true false true them")
        lines.end()
        lines.end()
        assertTrue(mic.isEnded && sender.transceiver.remoteTrack.isEnded)
        assertSame(mic, sender.track)
        ran()
        news.clear()
        posts()
        assertEquals(listOf(sender.transceiver), lines.all())
        assertEquals(emptyList(), news)
        assertFalse(lines.removeTrack(sender) || lines.setTrack(sender, null) || lines.takesTones(sender))
        assertFalse(lines.setParameters(sender, listOf(encoding(1)), null) || lines.setDirection(sender.transceiver, RtcDirection.INACTIVE))
        lines.setStreams(sender, listOf("late"))
        lines.stop(sender.transceiver, true)
        assertFailsWith<IllegalStateException> { lines.addTrack(track("late"), emptyList()) }
        assertFailsWith<IllegalStateException> { lines.add(RtcTrack.AUDIO, null, RtcDirection.SEND_RECV, emptyList(), emptyList()) }
        assertEquals(emptyList(), ran())
    }

    @Test
    fun parametersAreWhatTheAnswerHasForTheLine() {
        posts(
            "-1 audio a recvonly 0 recvonly false false true",
            "-2 video v recvonly 1 recvonly false false true",
            "-3 video w recvonly 7 recvonly false false true",
        )
        val (audio, video, other) = lines.all()
        assertEquals(emptyList(), audio.parameters().codecs)
        answer =
            RtcDescription(
                "answer",
                listOf(
                    "v=0",
                    "a=extmap-allow-mixed",
                    "m=audio 9 UDP/TLS/RTP/SAVPF 111 0 9",
                    "a=mid:0",
                    "a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level",
                    "a=rtpmap:0 PCMU/8000",
                    "a=rtpmap:111 opus/48000/2",
                    "a=fmtp:111 minptime=10;useinbandfec=1",
                    "m=video 9 UDP/TLS/RTP/SAVPF 97 96",
                    "a=mid:1",
                    "a=rtcp-rsize",
                    "a=extmap:14/sendonly urn:ietf:params:rtp-hdrext:toffset",
                    "a=extmap:3 urn:ietf:params:rtp-hdrext:encrypt urn:x 5",
                    "a=rtpmap:96 VP8/90000",
                    "a=rtpmap:97 rtx/90000",
                    "a=fmtp:97 apt=96",
                    "",
                ).joinToString("\r\n"),
            )
        val of = audio.parameters()
        // one that has no description by itself is left out
        assertEquals(listOf("audio/opus 48000 2 111 minptime=10;useinbandfec=1", "audio/PCMU 8000 1 0 "), of.codecs.map(::told))
        assertEquals(
            listOf("urn:ietf:params:rtp-hdrext:ssrc-audio-level 1 false"),
            of.extensions.map {
                "${it.uri} ${it.id} ${it.isEncrypted}"
            },
        )
        assertFalse(of.hasShortReports)
        val pictures = video.parameters()
        assertEquals(listOf("video/rtx 90000 0 97 apt=96", "video/VP8 90000 0 96 "), pictures.codecs.map(::told))
        assertEquals(
            listOf("urn:ietf:params:rtp-hdrext:toffset 14 false", "urn:x 3 true"),
            pictures.extensions.map {
                "${it.uri} ${it.id} ${it.isEncrypted}"
            },
        )
        assertTrue(pictures.hasShortReports)
        assertEquals(emptyList(), other.parameters().codecs)
    }

    /** What [it] says */
    private fun told(it: RtcCodec) = "${it.mimeType} ${it.clockRate} ${it.channels} ${it.payloadType} ${it.parameters}"

    /** What a cryptor needs to know */
    private val rules = RtcCryptorRules("salt".encodeToByteArray())

    /** Has the connection 3 encrypt, and makes a line in it */
    private fun sealed(): RtcTransceiver {
        engine.connect(encrypts = true)
        engine.cryptors().seal(page, 3)
        val it = lines.add(RtcTrack.VIDEO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        scripts.clear()
        return it
    }

    /** The cryptors that the page was told to forget since the last call */
    private fun dropped(): List<String> = ran().filter { it.startsWith("dropCryptor") }

    @Test
    fun aCryptorIsForgottenOnceItsLineHasAnotherOne() {
        val line = sealed()
        val sends = line.sender.encrypt(rules)
        val receives = line.decrypt(rules)
        assertEquals(emptyList(), dropped())
        val next = line.sender.encrypt(rules)
        assertEquals(listOf(true, false, false), listOf(sends, receives, next).map { it.isOver })
        assertEquals(listOf("dropCryptor(1)"), dropped())
    }

    @Test
    fun cryptorsAreForgottenWithTheirLineAndOthersAreNot() {
        val line = sealed()
        val other = lines.add(RtcTrack.VIDEO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        val all = listOf(line.sender.encrypt(rules), line.decrypt(rules), other.sender.encrypt(rules))
        scripts.clear()
        line.stop(now = true)
        assertEquals(listOf(true, true, false), all.map { it.isOver })
        assertEquals(setOf("dropCryptor(1)", "dropCryptor(2)"), dropped().toSet())
        lines.end()
        assertEquals(listOf("dropCryptor(3)"), dropped())
        assertTrue(all.all { it.isOver })
    }

    @Test
    fun aCryptorForWhatIsOverIsOverTooAndThePageGetsNoKey() {
        val line = sealed()
        val other = lines.add(RtcTrack.VIDEO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        line.stop(now = true)
        val ended = listOf(line.sender.encrypt(rules), line.decrypt(rules))
        lines.end()
        scripts.clear()
        for (it in ended + other.sender.encrypt(rules) + other.decrypt(rules)) {
            it.setKey(0, "a secret".encodeToByteArray())
            it.use(0)
            it.turn(true)
            it.setTrailer(byteArrayOf(1))
            assertTrue(it.isOver)
        }
        assertEquals(emptyList(), ran())
    }

    @Test
    fun aConnectionWithoutEncryptionTakesNoCryptor() {
        val line = lines.add(RtcTrack.VIDEO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        assertFailsWith<IllegalStateException> { line.sender.encrypt(rules) }
        // also beside one that has it
        engine.connect(encrypts = true)
        assertFailsWith<IllegalStateException> { line.sender.encrypt(rules) }
    }
}
