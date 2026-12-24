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
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** WebRTC with the device's WebView; any [context] does, since only its application is kept */
public fun TinyWebRtc(context: Context): TinyWebRtc {
    val app = context.applicationContext
    return PageWebRtc(app.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)) { WebViewScriptPage(app) }
}

/** A [ScriptPage] in a WebView that's on no screen. Everything happens on the main thread, which a WebView needs. */
private class WebViewScriptPage(private val app: Context) :
    ScriptPage,
    VideoWindow.Opener {
    /** The main thread, which keeps the calls in order */
    private val main = Handler(Looper.getMainLooper())

    /** The WebView while there's one; only used on the main thread */
    private var web: WebView? = null

    /** Ends [web]; one object, so that a new time can replace the one before */
    private val remove =
        Runnable {
            web?.destroy()
            web = null
            endWindows()
            recordings?.stop()
            recordings = null
            presence?.stop()
            presence = null
        }

    /** The pages this one opened, or will; only used on the main thread */
    private val windows = mutableListOf<VideoWindow>()

    /** Those of [windows] that aren't open yet, in the order the page opens them; only used on the main thread */
    private val opening = ArrayDeque<VideoWindow>()

    /** What tells when the app leaves the screen, while there's a page that may use the camera */
    private var presence: Presence? = null

    /** What tells when Android silences the microphone, while there's a page that may use it; null in Android 9 and before, which don't say */
    private var recordings: Recordings? = null

    /** Whether [close] was called; only used on the main thread */
    private var closed = false

    override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
        main.post {
            if (closed) return@post
            try {
                web =
                    newWebView(setup.plays).apply {
                        settings.setSupportMultipleWindows(setup.opens)
                        settings.javaScriptCanOpenWindowsAutomatically = setup.opens
                        webViewClient = Client(listener)
                        addJavascriptInterface(Poster(listener), PeerPage.BRIDGE_NAME)
                        if (setup.devices.isNotEmpty() || setup.opens) webChromeClient = Doorkeeper(setup.devices)
                        if (Device.CAMERA in setup.devices) presence = Presence()
                        loadDataWithBaseURL(setup.address, html, "text/html", "utf-8", null)
                    }
            } catch (ex: RuntimeException) {
                // the device has none, or it's switched off or being updated right now
                listener.onGone("Couldn't make a WebView: $ex")
            }
        }
    }

    /** A WebView that loads nothing from anywhere; the only scripts in it are this library's own. One that [plays] does so without a tap. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(plays: Boolean) = WebView(app).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.mediaPlaybackRequiresUserGesture = !plays
    }

    override fun open(window: VideoWindow, script: String) {
        windows.removeAll { it.isClosed }
        val web = web ?: return
        windows += window
        opening += window
        web.evaluateJavascript(script, null)
    }

    /** Ends the pages this one opened, which show nothing without it */
    private fun endWindows() {
        windows.forEach { it.close() }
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

    override fun close(afterMs: Long) {
        main.post {
            closed = true
            main.removeCallbacks(remove)
            main.postDelayed(remove, afterMs)
        }
    }

    /** What the page's script posts with; called on the WebView's own thread */
    private class Poster(private val listener: ScriptPageListener) {
        /** Hands [text] to the connection */
        @JavascriptInterface
        fun post(text: String) = listener.onPosted(text)
    }

    /**
     * Lets the page open [devices] and the pages of [opening], and nothing else; a device only if the app itself may right now, as a camera it
     * may not would never open again
     */
    private inner class Doorkeeper(private val devices: Set<Device>) : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // its view may be gone already
            val window = opening.removeFirstOrNull()?.takeUnless { it.isClosed }
            val opened = window?.let { newWebView(plays = true).apply { webViewClient = WindowClient(it) } }
            if (opened != null) {
                (resultMsg.obj as WebView.WebViewTransport).webView = opened
                resultMsg.sendToTarget()
            }
            // after the message, which gives the page its WebView
            main.post {
                opened?.let(window::opened)
                // also for a page that gets none, so that the page's list and this one stay the same
                web?.evaluateJavascript(VideoScript.FILL, null)
            }
            return opened != null
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val allowed =
                devices.filter { refusal(it) == null }.map {
                    when (it) {
                        Device.MICROPHONE -> PermissionRequest.RESOURCE_AUDIO_CAPTURE
                        Device.CAMERA -> PermissionRequest.RESOURCE_VIDEO_CAPTURE
                    }
                }
            if (!allowed.containsAll(request.resources.asList())) return request.deny()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources) {
                val before = recordings
                before?.stop()
                recordings = Recordings(app.getSystemService(AudioManager::class.java), before?.own.orEmpty())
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
            // one that's made again as the screen was turned starts a moment later
            if (visible.isEmpty()) main.postDelayed(leave, LEAVE_MS)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /**
     * Tells the page whether Android silences its microphone. It has to be made just before the page opens that, with the ids of what it
     * records already, if anything.
     */
    @TargetApi(Build.VERSION_CODES.Q)
    private inner class Recordings(private val audio: AudioManager, before: Set<Int>) : AudioManager.AudioRecordingCallback() {
        /** The recordings of other apps, which are those there were before; Android doesn't say whose they are */
        private val others = audio.activeRecordingConfigurations.map { it.clientAudioSessionId }.toSet() - before

        /** The ids of the page's own recordings, as of the last change */
        var own = before
            private set

        /** What the page was told last */
        private var silenced = false

        init {
            audio.registerAudioRecordingCallback(this, main)
        }

        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val page = configs.filter { it.clientAudioSessionId !in others }
            own = page.map { it.clientAudioSessionId }.toSet()
            val now = page.isNotEmpty() && page.all { it.isClientSilenced }
            if (now != silenced) web?.evaluateJavascript(PeerPage.silence(now), null)
            silenced = now
        }

        /** Tells the page nothing more */
        fun stop() {
            audio.unregisterAudioRecordingCallback(this)
            if (silenced) web?.evaluateJavascript(PeerPage.silence(false), null)
        }
    }

    /** Keeps the page where it is, and the app alive when the system ends the WebView's process */
    private inner class Client(private val listener: ScriptPageListener) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        // unhandled, it ends the app too
        @TargetApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            view.destroy()
            if (web === view) web = null
            endWindows()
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
            window.close()
            return true
        }
    }

    private companion object {
        /** How long none of the app's activities is on screen before the app counts as gone, in ms; Android takes the camera after seconds */
        const val LEAVE_MS = 700L
    }
}
