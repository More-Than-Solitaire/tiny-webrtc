package org.morethansolitaire.tinywebrtc

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicReference

/** WebRTC with the device's WebView; any [context] does, since only its application is kept */
public fun TinyWebRtc(context: Context): TinyWebRtc {
    val app = context.applicationContext
    return PageWebRtc(app.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)) { WebViewScriptPage(app) }
}

/** A page of this library's for the engine, which has its own scripts; any [context] does, since only its application is kept */
internal fun newScriptPage(context: Context): ScriptPage = WebViewScriptPage(context.applicationContext)

/**
 * The pages from when they load until they end; only used on the main thread. Nothing else holds a WebView that's on no screen, so without this, a
 * connection that the app keeps no reference to would stop at some point, without a word.
 */
private val loaded = mutableSetOf<WebViewScriptPage>()

/**
 * Destroys this WebView, whose process ended, a second later, on the main thread. Chrome 69 still cleans up after the process then, and if its WebViews go
 * at once, it takes the whole app down in one of six or so cases (see ROADMAP.md). It holds its memory until then, though that may be what's short.
 */
internal fun WebView.destroyAfterItsProcess() {
    Handler(Looper.getMainLooper()).postDelayed(::destroy, 1_000)
}

/** A [ScriptPage] in a WebView that's on no screen. Everything happens on the main thread, which a WebView needs. */
private class WebViewScriptPage(private val app: Context) :
    ScriptPage,
    VideoWindow.Opener {
    override val context: Context get() = app
    override val warnings = Warnings()

    /** The main thread, which keeps the calls in order */
    private val main = Handler(Looper.getMainLooper())

    /** The WebView while there's one; only used on the main thread */
    private var web: WebView? = null

    /** Ends [web]; one object, so that a new time can replace the one before */
    private val remove =
        Runnable {
            web?.destroy()
            web = null
            loaded -= this
            loaded.forEach { it.web?.evaluateJavascript(PeerPage.PLAY_AGAIN, null) }
            endWindows()
            recordings?.stop()
            recordings = null
            presence?.stop()
            presence = null
        }

    /** The pages this one opened, or will; only used on the main thread */
    private val windows = mutableListOf<VideoWindow>()

    /** Those of [windows] that aren't open yet, with the script that opens each; the page is at the first; only used on the main thread */
    private val opening = ArrayDeque<Pair<VideoWindow, String>>()

    /** What tells when the app leaves the screen, while there's a page that may use the camera */
    private var presence: Presence? = null

    /** What tells when Android silences the microphone, while there's a page that may use it; null in Android 9 and before, which don't say */
    private var recordings: Recordings? = null

    /** Whether [close] was called; only used on the main thread */
    private var closed = false

    override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
        // Android can end the process that the app's last WebView left empty when this one already uses it
        main.post { load(html, setup, listener, orElse = { load(html, setup, listener, orElse = null) }) }
    }

    /** Loads the page now, unless it's closed. If the system ends it before it said anything, [orElse] runs, or it's gone if that's null. */
    private fun load(html: String, setup: PageSetup, listener: ScriptPageListener, orElse: (() -> Unit)?) {
        if (closed) return
        val poster = Poster(listener)
        try {
            web =
                newWebView(setup.plays).apply {
                    settings.setSupportMultipleWindows(setup.opens)
                    settings.javaScriptCanOpenWindowsAutomatically = setup.opens
                    webViewClient = Client(listener, poster, orElse)
                    addJavascriptInterface(poster, PeerPage.BRIDGE_NAME)
                    if (setup.microphone || setup.camera || setup.opens) webChromeClient = Doorkeeper(setup)
                    if (setup.camera && presence == null) presence = Presence()
                    loadDataWithBaseURL(setup.address, html, "text/html", "utf-8", null)
                }
            loaded += this
        } catch (ex: RuntimeException) {
            // the device has none, or it's switched off or being updated right now
            listener.onGone("Couldn't make a WebView: $ex")
        }
    }

    /** A WebView in [context] that loads nothing from anywhere; the only scripts in it are this library's own. One that [plays] does so without a tap. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(plays: Boolean, context: Context = app) = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.mediaPlaybackRequiresUserGesture = !plays
    }

    override fun open(window: VideoWindow, script: String) {
        windows.removeAll { it.isClosed }
        if (web == null) return
        windows += window
        opening += window to script
        if (opening.size == 1) openFirst()
    }

    /**
     * Has the page open the first of [opening]. One at a time, as Android drops a page that's opened while another still waits for its
     * WebView, and tells nobody: the ones after it would be in each other's views.
     */
    private fun openFirst() {
        while (opening.firstOrNull()?.first?.isClosed == true) opening.removeFirst()
        val (_, script) = opening.firstOrNull() ?: return
        web?.evaluateJavascript(script) { isOpening -> if (isOpening != "true") fillFirst() }
    }

    /** Has the page fill the one it opened, once that has its WebView or got none, and goes on with the next of [opening] */
    private fun fillFirst() {
        web?.evaluateJavascript(VideoScript.FILL, null)
        opening.removeFirstOrNull()
        openFirst()
    }

    /** Ends the pages this one opened, which show nothing without it; [isProcessGone] is for [VideoWindow.close] */
    private fun endWindows(isProcessGone: Boolean = false) {
        windows.forEach { it.close(isProcessGone) }
        windows.clear()
        opening.clear()
    }

    override fun refusal(device: Device): String? {
        val permissions =
            when (device) {
                // without the second, the WebView finds no microphone
                Device.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.MODIFY_AUDIO_SETTINGS)

                Device.CAMERA -> listOf(Manifest.permission.CAMERA)
            }
        val missing = permissions.firstOrNull { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        return missing?.let { "The app doesn't have the permission $it" }
    }

    override fun run(script: String) {
        main.post { web?.evaluateJavascript(script, null) }
    }

    override fun playSilent() {
        main.post { loaded.forEach { it.web?.evaluateJavascript(PeerPage.PLAY_SILENT, null) } }
    }

    override fun close(afterMs: Long) {
        main.post {
            closed = true
            main.removeCallbacks(remove)
            main.postDelayed(remove, afterMs)
        }
    }

    /** What the page's script posts with; called on the WebView's own thread */
    private class Poster(private val listener: ScriptPageListener) {
        /** Whether what the page says counts, or null while it hasn't said anything */
        private val counts = AtomicReference<Boolean?>(null)

        /** Hands [text] to the connection */
        @JavascriptInterface
        fun post(text: String) {
            if (counts.compareAndSet(null, true) || counts.get() == true) listener.onPosted(text)
        }

        /** Whether the page hasn't said anything, and if so, has nothing count that still comes from it */
        fun giveUp(): Boolean = counts.compareAndSet(null, false)
    }

    /**
     * Lets the page open what [setup] has and the pages of [opening], and nothing else; a device only if the app itself may right now, as a camera it
     * may not would never open again
     */
    private inner class Doorkeeper(private val setup: PageSetup) : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // its view may be gone already
            val window = opening.firstOrNull()?.first?.takeUnless { it.isClosed }
            val opened = window?.let { newWebView(plays = true, it.context ?: app).apply { webViewClient = WindowClient(it) } }
            if (opened != null) {
                (resultMsg.obj as WebView.WebViewTransport).webView = opened
                resultMsg.sendToTarget()
            }
            // after the message, which gives the page its WebView
            main.post {
                opened?.let(window::opened)
                fillFirst()
            }
            return opened != null
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val allowed =
                listOfNotNull(
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE.takeIf { setup.microphone && refusal(Device.MICROPHONE) == null },
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE.takeIf { setup.camera && refusal(Device.CAMERA) == null },
                )
            if (!allowed.containsAll(request.resources.asList())) return request.deny()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources) {
                val following = recordings ?: Recordings(app.getSystemService(AudioManager::class.java))
                following.opens()
                recordings = following
            }
            request.grant(request.resources)
        }
    }

    /**
     * Has the page close its camera while the app isn't on screen, as Android takes it away then. It goes by the app's activities: Android's
     * own news that the app is hidden doesn't come to one with a foreground service.
     */
    private inner class Presence : Application.ActivityLifecycleCallbacks {
        /** The app's activities on screen, as far as they told since this was made */
        private val visible = mutableSetOf<Activity>()

        /** Closes the camera; one object, so that it can be taken back */
        private val leave = Runnable { web?.evaluateJavascript(VideoScript.PAUSE_CAMERA, null) }

        init {
            (app as? Application)?.registerActivityLifecycleCallbacks(this)
        }

        /** Tells the page nothing more */
        fun stop() {
            (app as? Application)?.unregisterActivityLifecycleCallbacks(this)
            main.removeCallbacks(leave)
        }

        /** Takes note that [activity] is on screen */
        private fun shows(activity: Activity) {
            visible += activity
            main.removeCallbacks(leave)
            web?.evaluateJavascript(VideoScript.RESUME_CAMERA, null)
        }

        override fun onActivityStarted(activity: Activity) = shows(activity)

        // one that was there before this
        override fun onActivityResumed(activity: Activity) = shows(activity)

        override fun onActivityStopped(activity: Activity) {
            visible -= activity
            // one that's made again as the screen was turned starts a moment later; otherwise the camera mustn't go on
            if (visible.isEmpty()) main.postDelayed(leave, if (activity.isChangingConfigurations) LEAVE_MS else 0)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Tells the page whether Android silences its microphone, from Android 10 on, which is the first that says */
    @TargetApi(Build.VERSION_CODES.Q)
    private inner class Recordings(private val audio: AudioManager) : AudioManager.AudioRecordingCallback() {
        /** Which of them is the page's */
        private val own = OwnRecording()

        /** What the page was told last */
        private var silenced = false

        init {
            audio.registerAudioRecordingCallback(this, main)
        }

        /** The page is about to open the microphone */
        fun opens() = own.opens(SystemClock.elapsedRealtime(), audio.activeRecordingConfigurations.map { it.clientAudioSessionId }.toSet())

        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val now = own.isSilenced(SystemClock.elapsedRealtime(), configs.associate { it.clientAudioSessionId to it.isClientSilenced })
            if (now != silenced) web?.evaluateJavascript(PeerPage.silence(now), null)
            silenced = now
        }

        /** Tells the page nothing more */
        fun stop() = audio.unregisterAudioRecordingCallback(this)
    }

    /** Keeps the page where it is, and the app alive when the system ends the WebView's process */
    private inner class Client(private val listener: ScriptPageListener, private val poster: Poster, private val orElse: (() -> Unit)?) :
        WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        // unhandled, it ends the app too
        @TargetApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            view.destroyAfterItsProcess()
            if (web === view) web = null
            endWindows(isProcessGone = true)
            if (orElse != null && poster.giveUp()) {
                main.post(orElse)
                return true
            }
            listener.onGone(if (detail.didCrash()) "The WebView crashed" else "The system ended the WebView")
            return true
        }
    }

    /** Keeps the page of [window] where it is. It shares the process of this one, whose [Client] tells the app when that ends. */
    private class WindowClient(private val window: VideoWindow) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        // unhandled, it ends the app too
        @TargetApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            window.close(isProcessGone = true)
            return true
        }
    }

    private companion object {
        /** How long an activity that's made again can be off the screen before the app counts as gone, in ms */
        const val LEAVE_MS = 700L
    }
}
