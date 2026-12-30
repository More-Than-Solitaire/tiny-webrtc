package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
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
