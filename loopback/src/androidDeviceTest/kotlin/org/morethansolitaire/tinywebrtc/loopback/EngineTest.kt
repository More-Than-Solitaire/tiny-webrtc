package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.media.audiofx.Visualizer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.morethansolitaire.tinywebrtc.devices.allow
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine

/** [EngineTests] in the device's WebView */
@OptIn(EngineApi::class)
class EngineTest {
    /** The device's screen, for what depends on whether the app is on it */
    @get:Rule
    val screens = Screens()

    /** The tests, with the engine under test */
    private val tests = EngineTests { RtcEngine(InstrumentationRegistry.getInstrumentation().targetContext, it) }

    @Test
    fun channelsCarryMessages() = runBlocking { tests.channelsCarryMessages() }

    @Test
    fun statesTheLargestMessageItTakes() = runBlocking {
        tests.statesTheLargestMessageItTakes(
            tears = webViewVersion() < 100,
            sendsMore =
            webViewVersion() >= 80,
        )
    }

    @Test
    fun stepsAreDoneInTheirOrder() = runBlocking { tests.stepsAreDoneInTheirOrder() }

    @Test
    fun soundGoesBothWays() = runBlocking { tests.soundGoesBothWays() }

    @Test
    fun offeredLinesHaveStreams() = runBlocking { tests.offeredLinesHaveStreams() }

    @Test
    fun countsTheFramesOfTheOtherSide() = runBlocking { tests.countsTheFramesOfTheOtherSide() }

    @Test
    fun theFirstLineCanEnd() = runBlocking { tests.theFirstLineCanEnd() }

    @Test
    fun aLineCanEndBeforeTheAnswer() = runBlocking { tests.aLineCanEndBeforeTheAnswer() }

    @Test
    fun linesEndRightAfterSomethingWasSet() = runBlocking { tests.linesEndRightAfterSomethingWasSet() }

    @Test
    fun aLineThatEndsOpensNothing() = runBlocking { tests.aLineThatEndsOpensNothing() }

    @Test
    fun tellsWhatArrivesAgain() = runBlocking { tests.tellsWhatArrivesAgain() }

    @Test
    fun aTrackThatIsTurnedOffIsBlack() = runBlocking { tests.aTrackThatIsTurnedOffIsBlack() }

    @Test
    fun soundIsGivenAsSamples() = runBlocking { tests.soundIsGivenAsSamples() }

    @Test
    fun theMicrophonesSoundCanBeChanged() = runBlocking { tests.theMicrophonesSoundCanBeChanged() }

    @Test
    fun sendsOnlyWhatIsEncrypted() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.sendsOnlyWhatIsEncrypted() }
    }

    @Test
    fun sendsNoTonesPastWhatEncrypts() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.sendsNoTonesPastWhatEncrypts() }
    }

    @Test
    fun sendsNothingWhereItCantEncrypt() {
        assumeTrue("Chrome ${webViewVersion()} can encrypt", webViewVersion() < 109)
        runBlocking { tests.sendsNothingWhereItCantEncrypt() }
    }

    @Test
    fun soundWithoutItsKeyIsNoLackOfOutputs() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.soundWithoutItsKeyIsNoLackOfOutputs() }
    }

    @Test
    fun encryptsFromWithinCalls() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.encryptsFromWithinCalls() }
    }

    @Test
    fun playsNothingPlainInAnOffer() = playsNothingPlain(EngineTests.Way.OFFER)

    @Test
    fun playsNothingPlainInAnAnswer() = playsNothingPlain(EngineTests.Way.ANSWER)

    @Test
    fun playsNothingPlainInALaterOffer() = playsNothingPlain(EngineTests.Way.LATER)

    @Test
    fun playsNothingPlainOnceAnOfferCouldNotBeTakenBack() = playsNothingPlain(EngineTests.Way.TAKEN_BACK)

    @Test
    fun playsNothingPlainOnceBothSidesOffered() = playsNothingPlain(EngineTests.Way.TAKES_BACK)

    @Test
    fun playsNothingPlainInALineThatIsUsedAgain() = playsNothingPlain(EngineTests.Way.AGAIN)

    @Test
    fun playsNothingPlainInALineThatIsTakenUpAgain() = playsNothingPlain(EngineTests.Way.BACK)

    @Test
    fun playsNothingPlainOnceTheAppStoppedLines() = playsNothingPlain(EngineTests.Way.STOPPED)

    @Test
    fun playsNothingPlainInALineOfThisSideThatAnOfferTakes() = playsNothingPlain(EngineTests.Way.TAKEN)

    @Test
    fun playsNothingPlainOfAnAnswerWithoutSources() = playsNothingPlain(EngineTests.Way.NAMELESS)

    @Test
    fun playsNothingPlainOfLinesThatAreReceivedLater() = playsNothingPlain(EngineTests.Way.LATE)

    @Test
    fun playsSeveralLinesWithSeveralStreams() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.playsSeveralLinesWithSeveralStreams() }
    }

    @Test
    fun playsNothingPlainBeforeAnAnswer() = playsNothingPlain(EngineTests.Way.EARLY)

    @Test
    fun playsNothingPlainWhileAnotherLineChangesInTheAnswer() = playsNothingPlain(EngineTests.Way.BESIDE)

    @Test
    fun playsNothingPlainWhileItsSourcesChange() = playsNothingPlain(EngineTests.Way.CHANGES)

    @Test
    fun playsWhatComesEarly() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.playsWhatComesEarly() }
    }

    @Test
    fun soundWithoutMidsIsHeard() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.soundWithoutMidsIsHeard() }
    }

    @Test
    fun soundOutlivesPictures() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.soundOutlivesPictures() }
    }

    @Test
    fun whatIsMutedStaysSilent() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.whatIsMutedStaysSilent() }
    }

    @Test
    fun anotherSourceIsHeard() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.anotherSourceIsHeard() }
    }

    @Test
    fun waitsNoLongerInTheBackground() {
        assumeWebView(109, "can't encrypt")
        screens.activity()
        runBlocking { tests.waitsNoLongerInTheBackground(leave = { screens.leave() }) }
    }

    @Test
    fun playsNothingPlainOfLinesStoppedEarly() {
        assumeWebView(109, "can't encrypt")
        val all = EngineTests.Early.entries.filter { it.isByApp }
        runBlocking {
            for (it in all) {
                tests.playsNothingPlainOfLinesStoppedEarly(
                    it,
                    isStrict = playsAnswers(),
                    decodesStopped = decodesStoppedLines(),
                    decodesUntilAgreed = false,
                )
            }
        }
    }

    /** The tone that a page makes up is played aloud here if something is wrong, and always to see that this would notice */
    @Test
    fun playsNothingPlainAloud() {
        assumeWebView(109, "can't encrypt")
        assumeEmulator()
        allow(Manifest.permission.RECORD_AUDIO)
        // of all that the device plays, in a hundredth of a dB
        val output = Visualizer(0)
        try {
            output.enabled = false
            output.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            output.captureSize = Visualizer.getCaptureSizeRange()[1]
            output.enabled = true
            val now = Visualizer.MeasurementPeakRms()
            val wave = ByteArray(output.captureSize)
            runBlocking {
                tests.playsNothingPlainAloud {
                    check(output.getMeasurementPeakRms(now) == Visualizer.SUCCESS && output.getWaveForm(wave) == Visualizer.SUCCESS) {
                        "The output can't be measured"
                    }
                    // a tone rises above the middle once in each of its waves, also if it's only in a part of this; the rate is in a thousandth of a hertz
                    val rises = (1 until wave.size).filter { wave[it - 1] >= 0 && wave[it] < 0 }
                    val hertz = if (rises.size <
                        5
                    ) {
                        0L
                    } else {
                        (rises.size - 1) * (output.samplingRate / 1_000L) / (rises.last() - rises.first())
                    }
                    now.mPeak / 100 to hertz.toInt()
                }
            }
        } finally {
            output.release()
        }
    }

    private fun playsNothingPlain(way: EngineTests.Way) {
        assumeWebView(109, "can't encrypt")
        // where the web view doesn't play the sound of this side's lines by itself, there's nothing to compare with
        val isOwn =
            way in
                setOf(
                    EngineTests.Way.ANSWER,
                    EngineTests.Way.TAKEN,
                    EngineTests.Way.EARLY,
                    EngineTests.Way.BESIDE,
                    EngineTests.Way.NAMELESS,
                    EngineTests.Way.LATE,
                )
        runBlocking { tests.playsNothingPlain(way, isStrict = !isOwn || playsAnswers()) }
    }

    @Test
    fun sendsNothingPlainAsACallGoesOn() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.sendsNothingPlainAsACallGoesOn() }
    }

    @Test
    fun encryptsEverySize() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.encryptsEverySize() }
    }

    @Test
    fun showsNothingOfWhatIsEncrypted() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.showsNothingOfWhatIsEncrypted() }
    }
}
