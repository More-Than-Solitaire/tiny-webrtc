package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
    fun aWebPageCanTrickle() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val web = withContext(Dispatchers.Main) { WebView(context).apply { settings.javaScriptEnabled = true } }
        val page =
            object : WebPage {
                override suspend fun run(script: String): String = withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { result ->
                        web.evaluateJavascript(script) { result.resume(JSONTokener(it).nextValue().toString()) }
                    }
                }
            }
        try {
            tests.aWebPageCanTrickle(page)
        } finally {
            withContext(Dispatchers.Main) { web.destroy() }
        }
    }

    @Test
    fun closingEndsTheCandidates() = runBlocking { tests.closingEndsTheCandidates() }
}
