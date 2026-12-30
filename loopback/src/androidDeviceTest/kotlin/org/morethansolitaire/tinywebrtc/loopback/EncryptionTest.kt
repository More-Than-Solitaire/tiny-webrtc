package org.morethansolitaire.tinywebrtc.loopback

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.frames
import kotlin.io.encoding.Base64

/** [EncryptionTests] in the device's WebView */
class EncryptionTest {
    /** For each test, as a page that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(240)

    /** The tests, with the library under test */
    private val tests = EncryptionTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    /** Runs [test] in a web view that can encrypt, and fails if anything in the log has a secret in it */
    private fun encrypting(test: suspend () -> Unit) {
        assumeWebView(FIRST, "can't encrypt")
        runBlocking { test() }
        val log = ProcessBuilder("logcat", "-d", "--pid=${Process.myPid()}").start().inputStream.bufferedReader().readText()
        check(log.isNotEmpty()) { "There's no log to look at" }
        for (secret in listOf(ListeningServer.SECRET, ListeningServer.NEXT_SECRET)) {
            check(secret !in log && Base64.encode(secret.encodeToByteArray()) !in log) { "The log has a secret in it" }
        }
    }

    @Test
    fun sendsNothingThatIsNotEncrypted() = encrypting { tests.sendsNothingThatIsNotEncrypted() }

    @Test
    fun sendsNothingItCannotEncrypt() = encrypting {
        assumeTrue("Chrome ${webViewVersion()} offers no AV1", tests.sendsNothingItCannotEncrypt())
    }

    @Test
    fun whatFollowsThePicturesIsEncryptedToo() = encrypting { tests.whatFollowsThePicturesIsEncryptedToo() }

    @Test
    fun showsBlackAfterEncryptedPictures() = encrypting {
        tests.showsBlackAfterEncryptedPictures { video -> video.frames.map { Picture(it).toString() }.first() }
    }

    @Test
    fun sendsNothingPlainWhileLinesMove() = encrypting { tests.sendsNothingPlainWhileLinesMove() }

    @Test
    fun sendsNothingPlainWhileLinesMoveUnderIt() = encrypting { tests.sendsNothingPlainWhileLinesMoveUnderIt() }

    @Test
    fun decodesNothingPlainWhileLinesMove() = encrypting { tests.decodesNothingPlainWhileLinesMove() }

    @Test
    fun sendsNothingPlainWhileTheWorkerIsBusy() = encrypting { tests.sendsNothingPlainWhileTheWorkerIsBusy() }

    @Test
    fun withoutWaitingOnlyTheWebViewHelps() = encrypting { tests.withoutWaitingOnlyTheWebViewHelps(isStrict = true) }

    @Test
    fun isNotFooledByAnotherCodecsNumber() = encrypting {
        println("Encrypted with another codec's number: ${tests.isNotFooledByAnotherCodecsNumber()}")
    }

    @Test
    fun decodesNothingPlainFromSourcesAnOfferDoesNotName() = encrypting {
        tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered = true, isSilentFirst = false, isStrict = true)
    }

    @Test
    fun decodesNothingPlainFromSourcesOfASilentLine() = encrypting {
        tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered = true, isSilentFirst = true, isStrict = true)
    }

    @Test
    fun decodesNothingPlainFromSourcesAnAnswerDoesNotName() = encrypting {
        tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered = false, isSilentFirst = false, isStrict = playsAnswers())
    }

    @Test
    fun decodesNothingPlainOfLinesTakenUpAgain() = encrypting { tests.decodesNothingPlainOfLinesTakenUpAgain(isStrict = true) }

    @Test
    fun playsNothingPlainBesideWhatIsEncrypted() = encrypting { tests.playsNothingPlainBesideWhatIsEncrypted() }

    @Test
    fun refusesLinesThatSeemToBeOthers() = encrypting { tests.refusesLinesThatSeemToBeOthers() }

    @Test
    fun aServerHearsWhatIsNotEncrypted() = encrypting { tests.aServerHearsWhatIsNotEncrypted() }

    @Test
    fun withoutTheGuardOnlyTheWebViewHelps() = encrypting { tests.withoutTheGuardOnlyTheWebViewHelps(isStrict = true) }

    @Test
    fun waitsForTheKey() = encrypting { tests.waitsForTheKey() }

    @Test
    fun soundWithoutItsKeyIsNoLackOfOutputs() = encrypting {
        // says whether it's needed in this web view
        println(
            "Without it, a missing key is taken for a missing output: ${tests.soundWithoutItsKeyIsNoLackOfOutputs(
                tests::withoutWhatComesThrough,
            )}",
        )
        assertFalse(tests.soundWithoutItsKeyIsNoLackOfOutputs())
    }

    @Test
    fun playsOnlyWhatIsEncrypted() = encrypting { tests.playsOnlyWhatIsEncrypted() }

    @Test
    fun understandsItselfWithEveryCodec() = encrypting {
        val tried = tests.understandsItselfWithEveryCodec(listOf("VP8", "VP9", "H264"))
        println("Encrypted with $tried")
        check("VP8" in tried && "VP9" in tried) { "It only has $tried" }
    }

    @Test
    fun failsWhereTheWebViewCannotEncrypt() {
        assumeTrue("Chrome ${webViewVersion()} can encrypt", webViewVersion() in 1..<FIRST)
        runBlocking { tests.failsWhereTheWebViewCannotEncrypt() }
    }

    private companion object {
        /** The first Chrome the library encrypts in */
        const val FIRST = 109
    }
}
