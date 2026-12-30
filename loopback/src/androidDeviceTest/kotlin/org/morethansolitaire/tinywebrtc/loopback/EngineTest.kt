package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.media.audiofx.Visualizer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.morethansolitaire.tinywebrtc.devices.allow
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine

/** [EngineTests] in the device's WebView */
@OptIn(EngineApi::class)
class EngineTest {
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
    fun countsTheFramesOfTheOtherSide() = runBlocking { tests.countsTheFramesOfTheOtherSide() }

    @Test
    fun theFirstLineCanEnd() = runBlocking { tests.theFirstLineCanEnd() }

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
            output.enabled = true
            val now = Visualizer.MeasurementPeakRms()
            runBlocking {
                tests.playsNothingPlainAloud {
                    check(output.getMeasurementPeakRms(now) == Visualizer.SUCCESS) { "The output can't be measured" }
                    now.mPeak / 100
                }
            }
        } finally {
            output.release()
        }
    }

    private fun playsNothingPlain(way: EngineTests.Way) {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.playsNothingPlain(way) }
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
