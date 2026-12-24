package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** What audio takes in the device's WebView, in a page nobody sees. tiny-webrtc has none yet: ROADMAP.md says what this is for. */
class AudioTest {
    /** The app the pages are in */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The pages to close after the test */
    private val pages = mutableListOf<AudioWeb>()

    @Before
    fun skipOldWebViews() = assumeTrue(
        "Chrome ${webViewVersion()} knows no unified plan by itself, or can stay silent",
        webViewVersion() >= 80,
    )

    @After
    fun closePages() = pages.forEach { it.close() }

    @Test
    fun playsWithoutATap() = runBlocking {
        val (sender, listener) = page() to page()
        connect(sender, AudioPage.TONE, listener, AudioPage.LISTEN)
        assertHears(listener)
    }

    @Test
    fun staysSilentIfAudioNeedsATap() = runBlocking {
        val (sender, listener) = page() to page(needsATap = true)
        connect(sender, AudioPage.TONE, listener, AudioPage.LISTEN)
        val heard = listener.askObject("hear(1000)")
        assertTrue("$heard", heard.getString("playing").startsWith("NotAllowedError") && heard.getDouble("volume") == 0.0)
    }

    @Test
    fun playsBothWaysAtOnce() = runBlocking {
        val (offering, answering) = page() to page()
        connect(offering, AudioPage.TONE, answering, AudioPage.TONE)
        assertHears(offering)
        assertHears(answering)
    }

    @Test
    fun startsWithoutANewOffer() = runBlocking {
        val (offering, answering) = page() to page()
        connect(offering, AudioPage.LATER, answering, AudioPage.LATER)
        offering.ask("startTone()")
        assertHears(answering)
        answering.ask("startTone()")
        assertHears(offering)
    }

    @Test
    fun theLibraryAnswersAnOfferWithAudio() = runBlocking {
        val page = page()
        val peer = TinyWebRtc(context).connect()
        try {
            val offer = page.askText("offer('${AudioPage.TONE}')")
            val answer = within("the answer") { peer.acceptOffer(offer) }
            page.ask("accept(${JSONObject.quote(answer)})")
            page.ask("say('hello')")
            assertEquals("hello", peer.nextText())
        } finally {
            peer.close()
        }
    }

    @Test
    fun anAddressBlocksAsMuch() = runBlocking {
        val rules = setOf("connect-src", "frame-src", "img-src", "script-src-elem")
        listOf(null, AudioPage.ADDRESS).forEach { address ->
            val broken = page(address).ask("blocks('https://example.com/')") as JSONArray
            assertEquals("At $address", rules, (0 until broken.length()).map { broken.getString(it) }.toSet())
        }
    }

    @Test
    fun theMicrophoneNeedsAnAddressAndTheAppsConsent() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        assertEquals("no mediaDevices", page(mayListen = true).ask("microphone()"))
        assertEquals("NotAllowedError", page(AudioPage.ADDRESS, mayListen = false).askText("microphone()").substringBefore(':'))
        val page = page(AudioPage.ADDRESS, mayListen = true)
        assertEquals("live, then ended", page.ask("microphone()"))
        assertEquals(mapOf("android.webkit.resource.AUDIO_CAPTURE" to AudioPage.ADDRESS), page.requests.toMap())
    }

    /** A new page, which closes after the test */
    private fun page(address: String? = null, needsATap: Boolean = false, mayListen: Boolean? = null): AudioWeb =
        AudioWeb(context, address, needsATap, mayListen).also { pages += it }

    /** Connects two pages; [offers] and [answers] are what each does with audio */
    private suspend fun connect(offering: AudioWeb, offers: String, answering: AudioWeb, answers: String) {
        val offer = offering.askText("offer('$offers')")
        val answer = answering.askText("answer(${JSONObject.quote(offer)}, '$answers')")
        offering.ask("accept(${JSONObject.quote(answer)})")
        offering.ask("opened()")
        answering.ask("opened()")
    }

    /** Fails unless [page] plays the tone, for which a slow emulator gets a few tries */
    private suspend fun assertHears(page: AudioWeb) {
        var heard = JSONObject()
        repeat(10) {
            heard = page.askObject("hear(1000)")
            if (heard.getString("playing") == "yes" && !heard.getBoolean("paused") && heard.getDouble("volume") > 0.003) return
        }
        throw AssertionError("It doesn't play the tone: $heard")
    }
}
