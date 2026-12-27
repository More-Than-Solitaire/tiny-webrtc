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
import org.junit.Test
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.createOffer

/** What becomes of the library, and the app, when the process of its pages really crashes */
@OptIn(EngineApi::class)
class RealCrashTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Crashes the process that all web views of this app share, with one of the test's own, and returns once that's told */
    private suspend fun crash() {
        val told = CompletableDeferred<Boolean>()
        Handler(Looper.getMainLooper()).post {
            WebView(context).apply {
                webViewClient =
                    object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            view.destroy()
                            told.complete(detail.didCrash())
                            return true
                        }
                    }
                loadUrl("chrome://crash")
            }
        }
        println("CRASHED: ${withTimeout(60_000) { told.await() }}")
    }

    @Test
    fun aConnectionFailsAndTheAppLives() = runBlocking {
        val webRtc = TinyWebRtc(context)
        val (one, two) = List(2) { webRtc.connect() }
        // a page that said nothing yet would load again instead
        one.createOffer()
        two.createOffer()
        crash()
        for (it in listOf(one, two)) {
            withTimeout(60_000) { it.state.first { state -> state == PeerConnectionState.CLOSED } }
            println("TOLD: ${it.state.value} ${it.failure}")
            it.close()
        }
    }

    @Test
    fun theEnginesConnectionsFailAndTheAppLives() = runBlocking {
        val states = List(2) { MutableStateFlow("new") }
        val engines = List(2) { RtcEngine(context, object : RtcEngine.Events {}).also { engine -> engine.encrypts() } }
        val all = engines.mapIndexed { i, it ->
            it.connect().apply {
                start(
                    RtcConfig(),
                    rollsBack = false,
                    object : RtcConnection.Events {
                        override fun onState(state: String) {
                            states[i].value = state
                        }
                    },
                )
            }
        }
        all[0].createOffer()
        all[1].createOffer()
        crash()
        withTimeout(60_000) { for (it in states) it.first { state -> state != "new" } }
        assertEquals(listOf("failed", "failed"), states.map { it.value })
        for (it in all) it.release()
        for (it in engines) it.close()
    }
}
