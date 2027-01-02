package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.Visualizer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.morethansolitaire.tinywebrtc.devices.allow
import org.morethansolitaire.tinywebrtc.devices.isEmulator
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import kotlin.math.PI
import kotlin.math.sin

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
    fun keepsSendingThroughManyCryptors() {
        assumeWebView(109, "can't encrypt")
        // only a real phone's hardware encoder runs out of output buffers; an emulator's software one never stalls, so it would pass with or without the fix
        assumeTrue("It needs a real phone's encoder", !isEmulator)
        runBlocking { tests.keepsSendingThroughManyCryptors() }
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
    fun whatIsMutedStaysSilentWhateverIsHidden() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.whatIsMutedStaysSilentWhateverIsHidden() }
    }

    @Test
    fun playsNothingPlainOfAHiddenLine() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.playsNothingPlainOfAHiddenLine() }
    }

    @Test
    fun endsWithARefusedLine() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.endsWithARefusedLine() }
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
            val hear = {
                check(output.getMeasurementPeakRms(now) == Visualizer.SUCCESS && output.getWaveForm(wave) == Visualizer.SUCCESS) {
                    "The output can't be measured"
                }
                // the rate is in a thousandth of a hertz
                EngineTests.Heard.of(wave, output.samplingRate / 1_000, now.mPeak / 100)
            }
            runBlocking { tests.playsNothingPlainAloud(hear) }
            // the pitch that must not be heard, for all of the time, for 5 ms of each 50, and together with the other one
            for ((name, hertz) in mapOf<String, (Int) -> List<Int>>(
                "alone" to { listOf(1_700) },
                "a piece" to { listOf(if (it % 2_400 < 240) 1_700 else 2_300) },
                "both" to { listOf(1_700, 2_300) },
            )) {
                val heard = whilePlaying(hertz, hear)
                println("A tone of 1700 Hz, $name, is heard as $heard")
                check(heard.any { it.hasOther }) { "The tone wouldn't be noticed, $name: $heard" }
            }
            val gaps = whilePlaying({ if (it % 2_400 < 240) emptyList() else listOf(2_300) }, hear)
            println("A tone with gaps is heard as $gaps")
            check(gaps.any { it.tones.isNotEmpty() } && gaps.none { it.hasOther }) { "A gap would be taken for a tone: $gaps" }
        } finally {
            output.release()
        }
    }

    /** What [hear] gives each 10 ms while the device plays a second of tones with the pitches, in hertz, that [hertz] has for each of its 48,000 samples */
    private fun whilePlaying(hertz: (Int) -> List<Int>, hear: () -> EngineTests.Heard): List<EngineTests.Heard> {
        val sound = ShortArray(48_000) { at -> (hertz(at).sumOf { sin(2 * PI * it * at / 48_000) } * 8_000).toInt().toShort() }
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48_000)
        val track = AudioTrack.Builder()
            .setAudioFormat(format.setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(2 * sound.size)
            .build()
        try {
            track.write(sound, 0, sound.size)
            track.play()
            return List(120) {
                Thread.sleep(10)
                hear()
            }.filter { it.loud > -90 }
        } finally {
            track.release()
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
    fun asksForAnOfferWhenAStoppedLineWaits() {
        assumeWebView(109, "can't encrypt")
        runBlocking { tests.asksForAnOfferWhenAStoppedLineWaits() }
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
