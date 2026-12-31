package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import org.json.JSONTokener
import org.junit.Assume.assumeTrue
import org.morethansolitaire.tinywebrtc.destroyAfterItsProcess
import org.morethansolitaire.tinywebrtc.devices.isEmulator

/** Runs [block] with an empty page in a WebView, which can make sound without a tap */
@SuppressLint("SetJavaScriptEnabled")
internal fun inWebPage(block: suspend (WebPage) -> Unit) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    // the web view's own post waits until it's in a window
    val main = Handler(Looper.getMainLooper())
    // completes when the system ends the page, which would end the app if nobody took note
    var gone = CompletableDeferred<Unit>()
    var loaded = CompletableDeferred<Unit>()
    lateinit var web: WebView
    val make = {
        gone = CompletableDeferred()
        loaded = CompletableDeferred()
        val end = gone
        val start = loaded
        web =
            WebView(instrumentation.targetContext).apply {
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                webViewClient =
                    object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
                            end.complete(Unit).let { true }

                        override fun onPageFinished(view: WebView, url: String) {
                            start.complete(Unit)
                        }
                    }
                // Chrome 83 and 91 end a page without an address as soon as it makes a connection
                loadUrl("about:blank")
            }
    }
    instrumentation.runOnMainSync { make() }
    val page =
        object : WebPage {
            override suspend fun run(script: String): String {
                select {
                    loaded.onAwait {}
                    gone.onAwait { error("The system ended the page") }
                }
                val result = CompletableDeferred<String>()
                main.post { web.evaluateJavascript(script) { result.complete(JSONTokener(it).nextValue().toString()) } }
                return select {
                    result.onAwait { it }
                    gone.onAwait { error("The system ended the page") }
                }
            }
        }
    // the process that the last test left empty can end when this page already uses it
    if (runBlocking { runCatching { page.run("1") } }.isFailure) {
        instrumentation.runOnMainSync {
            // at once, Chrome 69 may take the app down
            web.destroyAfterItsProcess()
            make()
        }
    }
    try {
        runBlocking { block(page) }
    } finally {
        instrumentation.runOnMainSync { if (gone.isCompleted) web.destroyAfterItsProcess() else web.destroy() }
    }
}

/** The number of the Chrome the device's WebView is, or 0 before Android 8, which doesn't say */
internal fun webViewVersion(): Int {
    val name = if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName else null
    return name?.substringBefore('.')?.toIntOrNull() ?: 0
}

/**
 * Whether the device's web view is known to play plain sound that a first answer doesn't name, if nothing keeps it from that. 109 and 124 do, and 159 doesn't; nobody measured those in between, and WebRTC's source doesn't tell
 * them apart.
 */
internal fun playsAnswers(): Boolean = webViewVersion() <= 124

/** Whether the device's web view may decode what comes in a line that the app stopped before the answer, with the volume 0: measured in Chrome 133, 139, 142 and 144, and not in 128, 131, 136 and 159 */
internal fun decodesStoppedLines(): Boolean = webViewVersion() in 133..144

/** Skips the test in web views before Chrome [version], as on Android 9 without updates, because one like that [does] something else */
internal fun assumeWebView(version: Int, does: String) = assumeTrue("Chrome ${webViewVersion()} $does", webViewVersion() >= version)

/** Skips the test in Chrome 91, which Android 12 has without updates, because it [does] something else */
internal fun assumeNotChrome91(does: String) = assumeTrue("Chrome 91 $does", webViewVersion() != 91)

/** Skips the test on a real device, whose microphone, camera and screen are somebody's, so that no test opens them, not even for a moment */
internal fun assumeEmulator() = assumeTrue("It's a real device", isEmulator)

/** Skips what's left of the test on the emulator of Android 9: that program ends when an app takes pictures with its camera, and with it the test run */
internal fun assumeCamera() = assumeTrue("The emulator itself would end", Build.VERSION.SDK_INT >= 29 || Build.HARDWARE != "ranchu")
