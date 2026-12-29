package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.Runnable
import org.morethansolitaire.tinywebrtc.engine.EngineThread
import org.morethansolitaire.tinywebrtc.engine.FactoryPage
import org.morethansolitaire.tinywebrtc.engine.OwnPicture
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcCryptorRules
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests of what the connections of an engine share, with the test posting as a page's script does, and running what's for the app's threads */
class EngineTest {
    /** Whatever happened since the last [run], in order; scripts with the number of their page before them */
    private val events = mutableListOf<String>()

    /** A thread that runs only when [run] is called */
    private inner class FakeThread(private val name: String) : EngineThread {
        /** What waits for it */
        val waiting = mutableListOf<Runnable>()

        override fun post(block: Runnable): Boolean = waiting.add(block)

        override fun call(block: Runnable) = block.run()

        override fun postDelayed(block: Runnable, delayMs: Long) = Unit

        override fun cancel(block: Runnable) = Unit

        override fun end() {
            waiting += Runnable { events += "$name ended" }
        }
    }

    /** Where the app hears of everything */
    private val thread = FakeThread("thread")

    /** Where the app's own pictures are made ready */
    private val painter = FakeThread("painter")

    /** A page whose script is the test, the [number]th of its engine */
    private inner class FakePage(private val number: Int) : ScriptPage {
        /** What [load] was given */
        private lateinit var listener: ScriptPageListener

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.listener = listener
            listener.onPosted("ready")
        }

        /** Has it post [text], about what's shared by all connections */
        fun posts(text: String) = listener.onPosted("0 $text")

        /** Has the system end it */
        fun dies() = listener.onGone("It died")

        override fun refusal(device: Device): String? = null

        override fun run(script: String) {
            events += "$number: $script"
        }

        override fun close(afterMs: Long) {
            events += "$number closed"
        }
    }

    /** All pages there were */
    private val pages = mutableListOf<FakePage>()

    /** The engine under test */
    private val engine =
        RtcEngine(
            { FakePage(pages.size + 1).also { pages += it } },
            thread,
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) {
                    events += "microphone $isOpen"
                }

                override fun onMicrophoneRefused(reason: String) {
                    events += "microphone refused"
                }

                override fun onMicrophoneLost(reason: String) {
                    events += "microphone lost: $reason"
                }

                override fun onCodecs() {
                    events += "codecs"
                }

                override fun onProblem(text: String, isError: Boolean) {
                    events += "problem: $text"
                }
            },
        )

    /** Hears of a camera */
    private inner class Camera(private val name: String) : RtcVideoSource.CameraListener {
        override fun onOpen(start: Int) {
            events += "$name open $start"
        }

        override fun onFrames(start: Int) {
            events += "$name has frames $start"
        }

        override fun onRefused(start: Int, reason: String) {
            events += "$name refused $start: $reason"
        }

        override fun onLost(start: Int, reason: String) {
            events += "$name lost $start: $reason"
        }

        override fun onClosed() {
            events += "$name closed"
        }
    }

    /** A picture that the app calls [name] */
    private inner class Picture(private val name: String) : OwnPicture {
        override val rotation = 90

        override fun jpeg(): String {
            events += "$name encoded"
            return name
        }

        override fun release() {
            events += "$name released"
        }
    }

    /** Runs what waits for both threads, and returns what happened since the last time */
    private fun run(): List<String> {
        while (true) (thread.waiting.removeFirstOrNull() ?: painter.waiting.removeFirstOrNull() ?: break).run()
        return events.toList().also { events.clear() }
    }

    /** Opens the page, and forgets what that ran */
    private fun open(): FactoryPage = engine.page().also { run() }

    @Test
    fun aTrackIsOverOnceTheAppAndItsLastSenderGaveItUp() {
        val page = open()
        val track = engine.microphone("mic", echoCancellation = false)
        assertEquals(emptyList(), run())
        assertTrue(track.hold(page) && track.hold(page))
        assertEquals(listOf("1: newTrack(1, { echoCancellation: false, noiseSuppression: true, autoGainControl: true }, true)"), run())
        track.release()
        track.letGo()
        assertFalse(track.isEnded)
        track.letGo()
        assertTrue(track.isEnded)
        assertEquals(listOf("1: endTrack(1)"), run())
        assertFalse(track.hold(page))
    }

    @Test
    fun aTrackNobodySendsIsOverAtOnce() {
        val track = engine.microphone("mic")
        track.release()
        assertTrue(track.isEnded)
        assertEquals(emptyList(), run())
    }

    @Test
    fun theNextPageGetsTheAppsTracksAsTheyAre() {
        val track = engine.microphone("mic")
        engine.mute(microphone = true, playing = false)
        val before = track.page()
        assertFalse(track.enable(true))
        assertTrue(track.enable(false))
        assertEquals(
            listOf(
                "1: muteMicrophone(true); mutePlaying(false)",
                "1: newTrack(1, $USUAL, true)",
                "1: turnTrack(1, true)",
                "1: turnTrack(1, false)",
            ),
            run(),
        )
        pages[0].dies()
        run()
        assertNotSame(before, track.page())
        assertEquals(listOf("2: muteMicrophone(true); mutePlaying(false)", "2: newTrack(1, $USUAL, false)"), run())
    }

    @Test
    fun theOtherSidesTrackIsPlayedAsTheAppWantsIt() {
        val page = open()
        val track = RtcTrack.ofOtherSide(engine, RtcTrack.AUDIO, "theirs", { isOn, volume -> events += "hear $isOn $volume" }, "1/-1", page)
        track.setVolume(0.5)
        track.enable(false)
        assertFalse(track.hold(page), "A web view can't send it on")
        track.end()
        track.setVolume(1.0)
        assertEquals(listOf("hear true 0.5", "hear false 0.5"), run())
    }

    /** Has a track, or the microphone, tell [name] of its sound */
    private fun ear(name: String) = RtcTrack.SampleListener { data, rate, number -> events += "$name $number: ${data.toList()} at $rate" }

    @Test
    fun soundIsGivenWhileSomebodyListensAndTheScriptsForItComeWithTheFirst() {
        open()
        val (one, two) = listOf(engine.microphone("one"), engine.microphone("two"))
        val (a, b, c) = listOf("a", "b", "c").map(::ear)
        val scripts = "1: ${PageScripts.HEARING}\n${PageScripts.OUTPUTS}\n${PageScripts.TAPS}"
        one.addSampleListener(a)
        one.addSampleListener(b)
        engine.addMicrophoneListener(c)
        val (first, any) = listOf("0/1", "0/0").map(FactoryPage::quote)
        assertEquals(listOf("1: newTrack(1, $USUAL, true)", scripts, "1: listen($first)", "1: listen($any)"), run())
        pages[0].posts("samples 0\n0/1 0 48000 AQID")
        pages[0].posts("samples 0\n0/0 7 44100 BA==")
        pages[0].posts("samples 0\n0/2 0 48000 AQID")
        pages[0].posts("warn 0\nsamples\nNo output is left")
        assertEquals(listOf("a 0: [1, 2, 3] at 48000", "b 0: [1, 2, 3] at 48000", "c 7: [4] at 44100", "problem: No output is left"), run())
        one.removeSampleListener(a)
        one.removeSampleListener(a)
        two.removeSampleListener(a)
        assertEquals(emptyList(), run())
        one.removeSampleListener(b)
        one.removeSampleListener(b)
        assertEquals(listOf("1: unlisten($first)"), run())
        // what was on its way
        pages[0].posts("samples 0\n0/1 1 48000 AQID")
        assertEquals(emptyList(), run())
        engine.removeMicrophoneListener(c)
        assertEquals(listOf("1: unlisten($any)"), run())
    }

    @Test
    fun whoeverIsRemovedWhileOthersHearABlockDoesntGetIt() {
        open()
        val track = engine.microphone("mic")
        val late = ear("late")
        track.addSampleListener { _, _, number ->
            events += "first $number"
            track.removeSampleListener(late)
        }
        track.addSampleListener(late)
        run()
        pages[0].posts("samples 0\n0/1 0 48000 AQID")
        assertEquals(listOf("first 0"), run())
    }

    @Test
    fun soundGoesOnInTheNextPageAndEndsWithItsTrack() {
        open()
        val track = engine.microphone("mic")
        track.addSampleListener(ear("a"))
        engine.addMicrophoneListener(ear("any"))
        run()
        pages[0].dies()
        run()
        track.page()
        val scripts = "2: ${PageScripts.HEARING}\n${PageScripts.OUTPUTS}\n${PageScripts.TAPS}"
        val (first, any) = listOf("0/1", "0/0").map(FactoryPage::quote)
        assertEquals(
            listOf(
                "2: muteMicrophone(false); mutePlaying(false)",
                scripts,
                "2: listen($any)",
                "2: newTrack(1, $USUAL, true)",
                "2: listen($first)",
            ),
            run(),
        )
        pages[1].posts("unheard 0\n0/0 Error: no worklet here")
        assertEquals(listOf("problem: A track gives no samples: Error: no worklet here"), run())
        track.end()
        track.addSampleListener(ear("late"))
        assertEquals(listOf("2: unlisten($first)", "2: endTrack(1)"), run())
    }

    @Test
    fun onlyWhatTheAppMadeOfTheMicrophoneGoesBackToThePage() {
        var failure: Throwable? = null
        val changer =
            RtcEngine.SoundChanger { data, rate ->
                events += "got ${data.toList().take(3)} of ${data.size} at $rate"
                data[0] = 9
                failure?.let { throw it }
            }
        engine.changeMicrophone(changer, painter)
        assertFailsWith<IllegalStateException> { engine.changeMicrophone(changer, painter) }
        engine.page()
        // before anything that could open one
        assertEquals(
            listOf(
                "1: muteMicrophone(false); mutePlaying(false)",
                "1: beforeMicrophone = sentOf = null",
                "1: ${PageScripts.OUTPUTS}\n${PageScripts.VOICE}",
            ),
            run().filter {
                "HTML" !in
                    it
            },
        )
        pages[0].posts("voice 0\n1 5 8000 AQID")
        assertEquals(listOf("got [1, 2, 3] of 3 at 8000", "1: giveVoice(1, 5, ${FactoryPage.quote("CQID")})"), run())
        // muted, so it's silence, which the app hears too
        pages[0].posts("voice 0\n1 6 100 ")
        assertEquals(listOf("got [0, 0, 0] of 4 at 100", "1: giveVoice(1, 6, ${FactoryPage.quote("CQAAAA==")})"), run())
        failure = IllegalStateException("no model")
        for (number in 7..8) pages[0].posts("voice 0\n1 $number 8000 AQID")
        val problem = "problem: The app's code to change the microphone's sound failed, so silence is sent meanwhile: $failure"
        val nothing = FactoryPage.quote("")
        assertEquals(
            listOf(
                "got [1, 2, 3] of 3 at 8000",
                problem,
                "1: giveVoice(1, 7, $nothing)",
                "got [1, 2, 3] of 3 at 8000",
                "1: giveVoice(1, 8, $nothing)",
            ),
            run(),
        )
        pages[0].posts("voiceless 0\nNo output")
        assertEquals(listOf("problem: No output"), run())
        // the next page has it as well
        pages[0].dies()
        run()
        engine.page()
        assertEquals("2: beforeMicrophone = sentOf = null", run()[1])
        pages[1].dies()
        engine.close()
        assertTrue("painter ended" in run())
    }

    @Test
    fun theMicrophoneCantBeChangedOnceThereIsAPage() {
        open()
        assertFailsWith<IllegalStateException> { engine.changeMicrophone({ _, _ -> }, painter) }
    }

    @Test
    fun framesAreCountedWhileSomebodyListens() {
        open()
        val source = engine.source()
        val track = engine.video("cam", source)
        val one = RtcTrack.FrameListener { count, width, height -> events += "one: $count of $width x $height" }
        val two = RtcTrack.FrameListener { count, _, _ -> events += "two: $count" }
        track.addFrameListener(one)
        track.addFrameListener(two)
        assertEquals(
            listOf("1: newSource(1); limitSource(1, 0, 0, 0); hintSource(1, false)", "1: newVideo(1, 1, true)", "1: countFrames(\"0/1\")"),
            run(),
        )
        pages[0].posts("frames 0\n0/1 3 640 480")
        assertEquals(listOf("one: 3 of 640 x 480", "two: 3"), run())
        track.removeFrameListener(one)
        track.removeFrameListener(two)
        pages[0].posts("frames 0\n0/1 1 640 480")
        assertEquals(listOf("1: stopCounting(\"0/1\")"), run())
    }

    @Test
    fun viewersFollowATrackIntoTheNextPage() {
        open()
        val track = engine.video("cam", engine.source())
        val viewer =
            object : RtcTrack.Viewer {
                override fun show(track: RtcTrack, page: FactoryPage) {
                    events += "shows ${track.feed} of page ${pages.indexOfFirst { it === page.page } + 1}"
                }

                override fun leave(track: RtcTrack) {
                    events += "leaves ${track.feed}"
                }

                override fun onEnd(track: RtcTrack) {
                    events += "ends ${track.feed}"
                }
            }
        track.addViewer(viewer)
        pages[0].dies()
        run()
        track.page()
        track.removeViewer(viewer)
        assertEquals(listOf("shows 0/1 of page 2", "leaves 0/1"), run().filter { it.startsWith("shows") || it.startsWith("leaves") })
        track.addViewer(viewer)
        track.end()
        // too late, which it hears at once
        track.addViewer(viewer)
        assertEquals(
            listOf("shows 0/1 of page 2", "ends 0/1", "ends 0/1"),
            run().filter {
                it.startsWith("shows") || it.startsWith("ends")
            },
        )
    }

    @Test
    fun aCameraThatIsChangedOrStoppedTellsOnlyWhatCounts() {
        open()
        val source = engine.source()
        assertEquals(1, source.start("0", isFront = false, 640, 480, 30, Camera("back")))
        assertTrue(source.isFilming)
        assertEquals(2, source.start("1", isFront = true, 640, 480, 30, Camera("front")))
        assertEquals(
            listOf(
                "1: newSource(1); limitSource(1, 0, 0, 0); hintSource(1, false)",
                "1: startCamera(1, { start: 1, id: \"0\", facing: 'environment', width: 640, height: 480, frameRate: 30 })",
                "1: startCamera(1, { start: 2, id: \"1\", facing: 'user', width: 640, height: 480, frameRate: 30 })",
            ),
            run(),
        )
        // the page said it before it knew of the second
        pages[0].posts("cameraOpen 1\n1")
        pages[0].posts("cameraOpen 1\n2")
        pages[0].posts("cameraFrames 1\n2")
        assertEquals(listOf("front open 2", "front has frames 2"), run())
        source.stop()
        assertFalse(source.isFilming)
        pages[0].posts("cameraClosed 1\n2")
        assertEquals(listOf("1: stopCamera(1, 2)", "front closed"), run())
    }

    @Test
    fun aCameraThatDoesNotOpenIsOffAndInTheLog() {
        open()
        val source = engine.source()
        source.start("0", isFront = false, 640, 480, 30, Camera("back"))
        run()
        pages[0].posts("cameraRefused 1\n1 NotReadableError: It's in use")
        val reason = "The camera couldn't be opened: NotReadableError: It's in use"
        assertEquals(listOf("problem: $reason", "back refused 1: $reason"), run())
        assertFalse(source.isFilming)
    }

    @Test
    fun aLostPageTakesItsCamerasAlong() {
        open()
        val filming = engine.source()
        val stopping = engine.source()
        filming.start("0", isFront = false, 640, 480, 30, Camera("one"))
        stopping.start("1", isFront = false, 640, 480, 30, Camera("two"))
        stopping.stop()
        run()
        pages[0].dies()
        assertEquals(listOf("one lost 1: It died", "two lost 1: It died", "two closed"), run())
        assertFalse(filming.isFilming)
    }

    @Test
    fun ofTheAppsPicturesOneIsReadyAndTheLastOneIsKept() {
        open()
        val source = engine.source()
        val track = engine.video("own", source)
        track.page()
        run()
        assertFalse(source.isDrawing)
        assertTrue(source.draw(Picture("a"), painter))
        assertEquals(listOf("a encoded", "a released", "1: drawFrame(1, 90, 'a')"), run())
        for (it in listOf("b", "c")) source.draw(Picture(it), painter)
        // b is replaced before anybody made it ready, and c is ready while the page still draws a
        assertEquals(listOf("b released", "c encoded", "c released"), run())
        assertTrue(track.hasOwnFrames)
        pages[0].posts("drawn 1\n")
        assertEquals(listOf("1: drawFrame(1, 90, 'c')"), run())
    }

    @Test
    fun nothingOfTheAppsPicturesIsLeftOnceTheyStop() {
        open()
        val source = engine.source()
        source.draw(Picture("a"), painter)
        run()
        source.draw(Picture("b"), painter)
        source.draws(false)
        assertFalse(source.draw(Picture("c"), painter), "One that's late would show a screen again")
        assertFalse(source.isDrawing)
        pages[0].posts("drawn 1\n")
        assertEquals(listOf("1: stopDrawing(1)", "b released", "c released"), run())
        source.draws(true)
        assertTrue(source.draw(Picture("d"), painter))
        assertEquals("1: drawFrame(1, 90, 'd')", run().last())
    }

    @Test
    fun aSourceHasACameraOrTheAppsPictures() {
        open()
        val source = engine.source()
        source.draw(Picture("a"), painter)
        run()
        source.start("0", isFront = false, 640, 480, 30, Camera("back"))
        assertEquals("1: stopDrawing(1)", run().first())
        assertFailsWith<IllegalStateException> { source.draw(Picture("b"), painter) }
        assertEquals(listOf("b released"), run())
        source.stop()
        assertTrue(source.draw(Picture("c"), painter), "The app never said that its pictures stopped")
    }

    @Test
    fun aPictureForALostPageGoesToTheNext() {
        open()
        val source = engine.source()
        val track = engine.video("own", source)
        source.draw(Picture("a"), painter)
        run()
        source.draw(Picture("b"), painter)
        run()
        pages[0].dies()
        assertEquals(
            listOf(
                "2: muteMicrophone(false); mutePlaying(false)",
                "2: newSource(1); limitSource(1, 0, 0, 0); hintSource(1, false)",
                "2: newVideo(${track.number}, 1, true)",
                "2: drawFrame(1, 90, 'b')",
            ),
            run(),
        )
    }

    @Test
    fun theMicrophoneOfALostPageIsLostAndClosed() {
        open()
        pages[0].posts("recording 0\ntrue")
        assertEquals(listOf("microphone true"), run())
        pages[0].dies()
        assertEquals(listOf("microphone lost: It died", "microphone false"), run())
        engine.page()
        pages[1].posts("refused 0\nNotAllowedError")
        assertEquals(listOf("problem: The microphone couldn't be opened: NotAllowedError", "microphone refused"), run().takeLast(2))
    }

    @Test
    fun codecsAreAskedForOnceAndOfTheNextPageIfTheFirstOneDies() {
        val codecs = engine.codecs
        codecs.ask()
        codecs.ask()
        assertTrue(codecs.isAsked)
        assertEquals(listOf("1: muteMicrophone(false); mutePlaying(false)", "1: tellCodecs()"), run())
        pages[0].dies()
        assertEquals(listOf("codecs"), run())
        assertFalse(codecs.isAsked || codecs.isKnown)
        codecs.ask()
        pages[1].posts(
            "codecs 0\ntrue\nsend-audio codec 48000 2 audio/opus minptime=10;useinbandfec=1\nsend-audio extension urn:level\n" +
                "receive-video codec 90000 0 video/VP8 ",
        )
        assertEquals("codecs", run().last())
        assertTrue(codecs.isKnown && codecs.canPrefer)
        val audio = assertNotNull(codecs.of(sends = true, isAudio = true))
        assertEquals(
            listOf("audio/opus 48000 2 minptime=10;useinbandfec=1"),
            audio.codecs.map {
                "${it.mimeType} ${it.clockRate} ${it.channels} ${it.parameters}"
            },
        )
        assertEquals(listOf("urn:level"), audio.extensions.toList())
        val video = assertNotNull(codecs.of(sends = false, isAudio = false))
        assertEquals(listOf("video/VP8 90000 0 "), video.codecs.map { "${it.mimeType} ${it.clockRate} ${it.channels} ${it.parameters}" })
        assertEquals(0, codecs.of(sends = true, isAudio = false)?.codecs?.size)
        codecs.ask()
        assertEquals(emptyList(), run())
    }

    /** Connects, encrypted or not, and begins that at once, as an app can; returns what the page was told since the last [run], without what's muted */
    private fun begins(encrypts: Boolean): List<String> {
        engine.connect(encrypts).start(RtcConfig(), rollsBack = false, object : RtcConnection.Events {})
        return run().filter { "mute" !in it }.map {
            if ("function addCryptor" in
                it
            ) {
                "${it[0]}: what encrypts"
            } else {
                it.substringBefore(", ")
            }
        }
    }

    @Test
    fun aConnectionThatEncryptsIsShutBeforeItBegins() {
        assertEquals(listOf("1: what encrypts", "1: sealed.add(1)", "1: begin(1"), begins(encrypts = true))
        assertEquals(listOf("1: sealed.add(2)", "1: begin(2"), begins(encrypts = true))
    }

    @Test
    fun eachConnectionIsWhatItWasMadeAs() {
        assertEquals(listOf("1: begin(1"), begins(encrypts = false))
        assertEquals(listOf("1: what encrypts", "1: sealed.add(2)", "1: begin(2"), begins(encrypts = true))
        assertEquals(listOf("1: begin(3"), begins(encrypts = false))
    }

    @Test
    fun inTheNextPageTheyAreShutTooAndTheNumbersOfTheLastCountForNothing() {
        begins(encrypts = true)
        pages.last().dies()
        run()
        // it has the number of the one that encrypted
        assertEquals(listOf("2: what encrypts", "2: begin(1"), begins(encrypts = false))
        assertEquals(listOf("2: sealed.add(2)", "2: begin(2"), begins(encrypts = true))
        val rules = RtcCryptorRules(byteArrayOf(1))
        assertFailsWith<IllegalStateException> { engine.cryptors().add(engine.page(), 1, 1, sends = true, rules) }
        engine.cryptors().add(engine.page(), 2, 1, sends = true, rules)
    }

    @Test
    fun whereItCantEncryptThatIsSaid() {
        val there =
            RtcEngine({ FakePage(pages.size + 1).also { pages += it } }, thread, object : RtcEngine.Events {}, cannotEncrypt = "Not here")
        assertEquals("Not here", assertFailsWith<UnsupportedOperationException> { there.connect(encrypts = true) }.message)
        there.connect()
        assertFalse(run().any { "sealed.add" in it })
    }

    @Test
    fun aClosedEngineOpensNothingMore() {
        val track = engine.video("own", engine.source())
        engine.close()
        engine.close()
        assertEquals(listOf("thread ended"), run())
        assertNull(engine.pageOrNull())
        assertFailsWith<IllegalStateException> { track.page() }
        assertEquals(0, pages.size)
    }

    @Test
    fun whatAPlatformNeedsComesFirstInEachPage() {
        val there =
            RtcEngine({
                FakePage(pages.size + 1).also { pages += it }
            }, thread, object : RtcEngine.Events {}, platformScript = "first of all")
        there.mute(microphone = true, playing = false)
        repeat(2) {
            there.connect()
            assertEquals("${pages.size}: first of all", run().first())
            pages.last().dies()
            run()
        }
        assertEquals(2, pages.size)
    }

    @Test
    fun aPlatformWithoutCamerasSaysSo() {
        val source = RtcEngine({ FakePage(0) }, thread, object : RtcEngine.Events {}, "None here").source()
        assertEquals(
            "None here",
            assertFailsWith<UnsupportedOperationException> {
                source.start("1", true, 640, 480, 30, Camera("none"))
            }.message,
        )
        assertFalse(source.isFilming)
        assertEquals(emptyList(), run())
    }

    @Test
    fun whoAsksForASizeHearsOfItUntilTheyDoNotWantTo() {
        val page = engine.connect().page
        val heard = ArrayList<String>()
        val (one, two) = List(2) { n -> engine.hearSize { width, height -> heard += "$n: $width x $height" } }
        assertTrue(one != two)
        page.onPosted("ready")
        for (number in listOf(one, two, 30)) page.onPosted("0 shown $number\n640 480")
        run()
        engine.stopHearing(one)
        page.onPosted("0 shown $one\n320 240")
        run()
        assertEquals(listOf("0: 640 x 480", "1: 640 x 480"), heard)
    }

    /** Which an app's own code can hold up, by asking for the pixels of a picture that isn't there yet */
    @Test
    fun thatAViewHasAPictureDoesNotWaitForTheEnginesThread() {
        val page = engine.connect().page
        val heard = ArrayList<String>()
        val listener =
            object : RtcEngine.SizeListener {
                override fun onSize(width: Int, height: Int) {
                    heard += "$width x $height"
                }

                override fun onShown() {
                    heard += "shown"
                }
            }
        val number = engine.hearSize(listener)
        page.onPosted("ready")
        page.onPosted("0 shown $number\n640 480")
        page.onPosted("0 shown ${number + 1}\n640 480")
        assertEquals(listOf("shown"), heard)
        run()
        assertEquals(listOf("shown", "640 x 480"), heard)
    }

    private companion object {
        /** What a microphone is asked for if the app says nothing */
        const val USUAL = "{ echoCancellation: true, noiseSuppression: true, autoGainControl: true }"
    }
}
