package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONTokener
import org.junit.Assume.assumeTrue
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

/** The number of the Chrome the device's WebView is, or 0 before Android 8, which doesn't say */
internal fun webViewVersion(): Int {
    val name = if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName else null
    return name?.substringBefore('.')?.toIntOrNull() ?: 0
}

/** Skips the test in web views before Chrome [version], as on Android 9 without updates, because one like that [does] something else */
internal fun assumeWebView(version: Int, does: String) = assumeTrue("Chrome ${webViewVersion()} $does", webViewVersion() >= version)

/** Skips what's left of the test on the emulator of Android 9: that program ends when an app takes pictures with its camera, and with it the test run */
internal fun assumeCamera() = assumeTrue("The emulator itself would end", Build.VERSION.SDK_INT >= 29 || Build.HARDWARE != "ranchu")
