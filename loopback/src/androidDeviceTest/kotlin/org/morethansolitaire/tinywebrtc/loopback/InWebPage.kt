package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Runs [block] with an empty page in a WebView, which can make sound without a tap */
@SuppressLint("SetJavaScriptEnabled")
internal fun inWebPage(block: suspend (WebPage) -> Unit) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    // the web view's own post waits until it's in a window
    val main = Handler(Looper.getMainLooper())
    lateinit var web: WebView
    instrumentation.runOnMainSync {
        web =
            WebView(instrumentation.targetContext).apply {
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
            }
    }
    val page =
        object : WebPage {
            override suspend fun run(script: String): String = suspendCancellableCoroutine { result ->
                main.post { web.evaluateJavascript(script) { result.resume(JSONTokener(it).nextValue().toString()) } }
            }
        }
    try {
        runBlocking { block(page) }
    } finally {
        instrumentation.runOnMainSync { web.destroy() }
    }
}
