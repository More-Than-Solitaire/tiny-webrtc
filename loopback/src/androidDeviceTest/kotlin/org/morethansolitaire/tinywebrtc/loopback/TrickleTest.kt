package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONTokener
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.coroutines.resume

/** [TrickleTests] in the device's WebView */
class TrickleTest {
    /** The tests, with the library under test */
    private val tests = TrickleTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun bothSidesTrickle() = runBlocking { tests.bothSidesTrickle() }

    @Test
    fun onlyTheOfferingSideTrickles() = runBlocking { tests.onlyTheOfferingSideTrickles() }

    @Test
    fun onlyTheAnsweringSideTrickles() = runBlocking { tests.onlyTheAnsweringSideTrickles() }

    @Test
    fun candidatesCanComeFirst() = runBlocking { tests.candidatesCanComeFirst() }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun aWebPageCanTrickle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // the web view's own post waits until it's in a window
        val main = Handler(Looper.getMainLooper())
        lateinit var web: WebView
        instrumentation.runOnMainSync { web = WebView(instrumentation.targetContext).apply { settings.javaScriptEnabled = true } }
        val page =
            object : WebPage {
                override suspend fun run(script: String): String = suspendCancellableCoroutine { result ->
                    main.post { web.evaluateJavascript(script) { result.resume(JSONTokener(it).nextValue().toString()) } }
                }
            }
        try {
            runBlocking { tests.aWebPageCanTrickle(page) }
        } finally {
            instrumentation.runOnMainSync { web.destroy() }
        }
    }

    @Test
    fun closingEndsTheCandidates() = runBlocking { tests.closingEndsTheCandidates() }
}
