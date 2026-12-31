package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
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
 * A [VideoPage] in a WebView that's on no screen until a test puts it there, set up like tiny-webrtc's own except for what video needs:
 * its [address], and whether the page [maySee] the camera, which is null for an app that doesn't handle the question.
 */
@SuppressLint("SetJavaScriptEnabled")
class VideoWeb(private val context: Context, private val address: String? = null, private val maySee: Boolean? = null) {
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

    /** The WebViews the page opened, in that order; only used on the main thread */
    val views = mutableListOf<WebView>()

    /** Whether the app gives the pages this one opens no WebView */
    @Volatile var refusesViews = false

    /** The page's WebView; only used on the main thread, once [ask] has returned */
    lateinit var web: WebView

    init {
        main.post(::load)
    }

    /** Makes the page's WebView and loads the page in it */
    private fun load() {
        web =
            view().apply {
                webViewClient = Following()
                webChromeClient = Asked()
                addJavascriptInterface(this@VideoWeb, "Answers")
                loadDataWithBaseURL(address, VideoPage.html(), "text/html", "utf-8", null)
            }
    }

    /** A WebView with what they all need */
    private fun view(): WebView = WebView(context.applicationContext).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        setBackgroundColor(0)
    }

    /** What the page's [script] gives, or what its promise does: a [JSONObject], a string or another simple value */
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

    /** What the page's [script] gives, which has to be an object */
    suspend fun askObject(script: String): JSONObject = ask(script) as JSONObject

    /** What the page's [script] gives, which has to be a string */
    suspend fun askText(script: String): String = ask(script) as String

    /** Ends the page and what it opened */
    fun close() {
        main.post {
            views.forEach { it.destroy() }
            web.destroy()
        }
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

    /** Follows a page's loading and its end. Android can end the process that the last test's WebView left empty when this page already uses it, so that one is loaded again. */
    private inner class Following : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun onPageFinished(view: WebView, url: String?) {
            if (view === web) loaded.complete(Unit)
        }

        // unhandled, it ends the app and all tests after this one
        @TargetApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view !== web) return true
            if (!loaded.isCompleted) {
                view.destroy()
                main.post(::load)
            } else {
                waiting.keys.forEach { fail(it, "The page's process ended") }
            }
            return true
        }
    }

    /** Answers the page's question for the camera with [maySee], and makes the web views it opens */
    private inner class Asked : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) {
            if (maySee == null) return super.onPermissionRequest(request)
            request.resources.forEach { requests[it] = request.origin.toString() }
            // once a page has asked for the camera of an app that may not use it, it never gets an answer again, nor does any other page
            val granted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (maySee && granted) request.grant(request.resources) else request.deny()
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (refusesViews) return false
            val opened = view().apply { webViewClient = Following() }
            views += opened
            (resultMsg.obj as WebView.WebViewTransport).webView = opened
            resultMsg.sendToTarget()
            return true
        }
    }
}
