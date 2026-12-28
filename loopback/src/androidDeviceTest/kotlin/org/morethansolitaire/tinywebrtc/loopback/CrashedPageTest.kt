package org.morethansolitaire.tinywebrtc.loopback

import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.createOffer
import kotlin.time.Duration.Companion.seconds

/**
 * What a connection makes of it when the process of its page really crashes. An app with a web view that doesn't handle that ends too, and this test with it. [EndedPageTest] has the moments that
 * a real crash can't hit.
 */
@OptIn(EngineApi::class)
class CrashedPageTest {
    /** Where the library gets its web views from */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The web view that crashes, held until it has: Android can clean up one that nobody holds, and then nobody hears of its crash */
    private var crashing: WebView? = null

    /** Crashes the process that all web views of an app share, by one of the test's own, and returns once that one heard of it */
    private suspend fun crash() {
        val didCrash = CompletableDeferred<Boolean>()
        Handler(Looper.getMainLooper()).post {
            WebView(context).apply {
                crashing = this
                webViewClient =
                    object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            view.destroy()
                            crashing = null
                            didCrash.complete(detail.didCrash())
                            return true
                        }
                    }
                loadUrl("chrome://crash")
            }
        }
        assertTrue("It ended in another way", withTimeout(LIMIT) { didCrash.await() })
    }

    @Test
    fun connectionsFailAndTheAppGoesOn() = runBlocking {
        val webRtc = TinyWebRtc(context)
        val peers = List(2) { webRtc.connect() }
        // a page that said nothing yet would load again instead
        for (it in peers) it.createOffer()
        crash()
        for (it in peers) {
            withTimeout(LIMIT) { it.state.first { state -> state == PeerConnectionState.CLOSED } }
            assertEquals("The WebView crashed", it.failure?.message)
        }
        // the next one gets a new process
        webRtc.connect().run {
            withTimeout(LIMIT) { createOffer() }
            close()
        }
    }

    @Test
    fun theEnginesConnectionsFailAndTheAppGoesOn() = runBlocking {
        val engines = List(2) { RtcEngine(context, object : RtcEngine.Events {}) }
        val states = engines.map { MutableStateFlow("new") }
        val connections =
            engines.mapIndexed { i, engine ->
                engine.connect().also {
                    val events =
                        object : RtcConnection.Events {
                            override fun onState(state: String) {
                                states[i].value = state
                            }
                        }
                    it.start(RtcConfig(), rollsBack = false, events)
                    it.createOffer()
                }
            }
        crash()
        for (it in states) withTimeout(LIMIT) { it.first { state -> state == "failed" } }
        for (it in connections) it.release()
        // the same engine makes a new page
        engines[0].connect().run {
            start(RtcConfig(), rollsBack = false, object : RtcConnection.Events {})
            withTimeout(LIMIT) { createOffer() }
            release()
        }
        for (it in engines) it.close()
    }

    private companion object {
        /** How long a step may take; a crash takes some 3 s on a phone */
        val LIMIT = 60.seconds
    }
}
