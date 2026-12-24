package org.morethansolitaire.tinywebrtc.loopback

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * An [AudioPage] in a WebView on no screen, set up like tiny-webrtc's own except for what a test tries: its [address], whether audio
 * [needsATap], and whether the page [mayListen] to the microphone, which is null for an app that doesn't handle the question.
 */
@SuppressLint("SetJavaScriptEnabled")
class AudioWeb(
    context: Context,
    private val address: String? = null,
    private val needsATap: Boolean = false,
    private val mayListen: Boolean? = null,
) {
    /** The main thread, which a WebView needs */
    private val main = Handler(Looper.getMainLooper())

    /** What the page still has to answer */
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Any?>>()

    /** The number of the last question to the page */
    private val asked = AtomicInteger()

    /** Completes once the page is there */
    private val loaded = CompletableDeferred<Unit>()

    /** What the page asked its app to allow, and for which address */
    val requests = ConcurrentHashMap<String, String>()

    /** The WebView; only used on the main thread */
    private lateinit var web: WebView

    init {
        main.post {
            web =
                WebView(context.applicationContext).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    settings.mediaPlaybackRequiresUserGesture = needsATap
                    webViewClient =
                        object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

                            override fun onPageFinished(view: WebView, url: String?) {
                                loaded.complete(Unit)
                            }
                        }
                    if (mayListen != null) webChromeClient = Asked()
                    addJavascriptInterface(this@AudioWeb, "Answers")
                    loadDataWithBaseURL(address, AudioPage.html(), "text/html", "utf-8", null)
                }
        }
    }

    /** What the page's promise [script] gives: a [JSONObject], a string or another simple value; throws what it's rejected with */
    suspend fun ask(script: String): Any? {
        loaded.await()
        val number = asked.incrementAndGet()
        val answer = CompletableDeferred<Any?>()
        waiting[number] = answer
        val whole =
            "Promise.resolve().then(() => $script).then((it) => Answers.answer($number, JSON.stringify(it === undefined ? null : it)), " +
                "(e) => Answers.fail($number, String(e)))"
        main.post { web.evaluateJavascript(whole, null) }
        return within("the answer to ${script.take(60)}") { answer.await() }
    }

    /** What the page's promise [script] gives, which has to be an object */
    suspend fun askObject(script: String): JSONObject = ask(script) as JSONObject

    /** What the page's promise [script] gives, which has to be a string */
    suspend fun askText(script: String): String = ask(script) as String

    /** Ends the page */
    fun close() {
        main.post { web.destroy() }
    }

    /** The page's answer to question [number], as JSON */
    @JavascriptInterface
    fun answer(number: Int, json: String) {
        waiting.remove(number)?.complete(JSONTokener(json).nextValue())
    }

    /** The page couldn't answer question [number], because of [reason] */
    @JavascriptInterface
    fun fail(number: Int, reason: String) {
        waiting.remove(number)?.completeExceptionally(IllegalStateException(reason))
    }

    /** Answers the page's question for the microphone with [mayListen] */
    private inner class Asked : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) {
            request.resources.forEach { requests[it] = request.origin.toString() }
            if (mayListen == true) request.grant(request.resources) else request.deny()
        }
    }
}
