package org.morethansolitaire.tinywebrtc

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowDidBecomeVisibleNotification
import platform.UIKit.UIWindowScene
import platform.UIKit.accessibilityElementsHidden
import platform.WebKit.WKAudiovisualMediaTypeNone
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKMediaCaptureType
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKPermissionDecision
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKSecurityOrigin
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.WebKit.WKWindowFeatures
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/** WebRTC with iOS's WKWebView */
public fun TinyWebRtc(): TinyWebRtc = PageWebRtc(isSupported = true, TINY_CANNOT_ENCRYPT) { WKWebViewScriptPage() }

/** Whether this iOS hands over messages of more than 64 KB whole, which it does since it has another SCTP */
private val getsWhole: Boolean get() = isIosAtLeast(16, 4)

/** Whether this iOS is [major].[minor] or later */
@OptIn(ExperimentalForeignApi::class)
internal fun isIosAtLeast(major: Long, minor: Long): Boolean = NSProcessInfo.processInfo.operatingSystemVersion.useContents {
    majorVersion > major || (majorVersion == major && minorVersion >= minor)
}

/** A page of this library's for the engine, which has its own scripts */
internal fun newScriptPage(): ScriptPage = WKWebViewScriptPage()

/** Why [TinyWebRtc]'s connections don't encrypt audio and video on iOS, or null once they may; the engine has its own, as its scripts are others */
private val TINY_CANNOT_ENCRYPT: String? =
    "TinyWebRtc's encryption of audio and video hasn't been tried on a real iPhone, so it isn't there on iOS yet"

/** What the page posts copies of pictures to, see copies.js */
private const val COPIES = "copies"

/** How long another page has to say that it was paused, or to begin, before one goes on, in ms */
private const val TURN_MS = 500L

/** Whose turn it is to be heard; only used on the main queue */
private val turns =
    SoundTurns<WKWebViewScriptPage>(later = { block ->
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, TURN_MS * NSEC_PER_MSEC.toLong()), dispatch_get_main_queue(), block)
    }) { it.run("goOn()") }

/** A [ScriptPage] in a web view nobody sees. Everything happens on the main queue, which a web view needs and which keeps calls in order. */
@OptIn(ExperimentalForeignApi::class)
private class WKWebViewScriptPage :
    ScriptPage,
    VideoWindow.Opener {
    override val copiesPictures get() = true
    override val warnings = Warnings()

    override fun more(config: PeerConfig) = PeerPage.forWebKit(config)

    /** Who gets copies of pictures, by number; only used on the main queue */
    private val copies = mutableMapOf<Int, (String) -> Unit>()

    /** The number of the last one of them */
    private val copyNumbers = MutableStateFlow(0)

    /** The web view while there's one; only used on the main queue */
    private var web: HiddenWebView? = null

    /** Follows [web], which only holds it weakly as its delegate; null before [load] and after [close]. Only used on the main queue. */
    private var delegate: Delegate? = null

    /** What follows the windows that appear, while [web] is in none; null otherwise. Only used on the main queue. */
    private var waiting: NSObjectProtocol? = null

    /** The pages this one opened, or will; only used on the main queue */
    private val windows = mutableListOf<VideoWindow>()

    /** Those of [windows] that aren't open yet, in the order the page opens them; only used on the main queue */
    private val opening = ArrayDeque<VideoWindow>()

    /** How often [close] was called; only used on the main queue */
    private var closes = 0

    override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) = onMain {
        if (closes > 0) return@onMain
        val delegate =
            Delegate(listener, setup, ::openWindow, { copy ->
                copies[copy.substringBefore(' ').toInt()]?.invoke(copy.substringAfter(' '))
            }, { turns.tell(this, it) }) { remove() }
        val configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
        configuration.userContentController.addScriptMessageHandler(delegate, name = PeerPage.BRIDGE_NAME)
        // before any of the page's own, see `keepsWhole` in channels.js
        val tellsWhole =
            WKUserScript(
                "window.getsWhole = $getsWhole",
                WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                forMainFrameOnly = true,
            )
        configuration.userContentController.addUserScript(tellsWhole)
        if (setup.plays) {
            configuration.mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
            configuration.userContentController.addScriptMessageHandler(delegate, name = SoundTurns.SHARES_NAME)
            val shares =
                WKUserScript(
                    PageScripts.SHARES,
                    WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                    forMainFrameOnly = true,
                )
            configuration.userContentController.addUserScript(shares)
        }
        // without the second, an iPhone shows a video on the whole screen; the pages this one opens have the same settings
        if (setup.opens) {
            configuration.userContentController.addScriptMessageHandler(delegate, name = COPIES)
            configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
            configuration.allowsInlineMediaPlayback = true
        }
        val web = HiddenWebView(configuration)
        web.navigationDelegate = delegate
        web.UIDelegate = delegate
        web.userInteractionEnabled = false
        web.accessibilityElementsHidden = true
        this.delegate = delegate
        this.web = web
        web.onLeft = { onMain { stayInWindow() } }
        stayInWindow()
        web.loadHTMLString(html, baseURL = setup.address?.let { NSURL(string = it) })
    }

    /** Puts [web] behind everything in the app's window unless it's in one, once there is one: iOS suspends the scripts of a web view that isn't */
    private fun stayInWindow() {
        val web = web ?: return
        if (web.window == null) window()?.insertSubview(web, atIndex = 0)
        if (web.window != null) return stopWaiting()
        if (waiting != null) return
        waiting =
            NSNotificationCenter.defaultCenter.addObserverForName(UIWindowDidBecomeVisibleNotification, `object` = null, queue = null) {
                onMain { stayInWindow() }
            }
    }

    /** Doesn't follow the windows that appear any more */
    private fun stopWaiting() {
        waiting?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        waiting = null
    }

    /** The app's window, or null if it has none */
    private fun window(): UIWindow? {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        val scene = scenes.firstOrNull { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull()
        val windows = scene?.windows.orEmpty().filterIsInstance<UIWindow>()
        // The first one the app made. The key window may only be there for a while, such as that of a video on the whole screen, and takes the page with it.
        return windows.firstOrNull { !it.hidden } ?: windows.firstOrNull()
    }

    // The App Store would ask every app for a reason to use the camera if this looked for the user's consent. The page is told of that anyway.
    override fun refusal(device: Device): String? {
        val key =
            when (device) {
                Device.MICROPHONE -> "NSMicrophoneUsageDescription"
                Device.CAMERA -> "NSCameraUsageDescription"
            }
        return if (NSBundle.mainBundle.objectForInfoDictionaryKey(key) == null) "The app's Info.plist has no $key" else null
    }

    override fun open(window: VideoWindow, script: String) {
        windows.removeAll { it.isClosed }
        val web = web ?: return
        windows += window
        opening += window
        web.evaluateJavaScript(script, completionHandler = null)
    }

    /** A web view with this [configuration] for the next of [opening], or null if there's none or its view is gone */
    private fun openWindow(configuration: WKWebViewConfiguration): WKWebView? {
        val window = opening.removeFirstOrNull()?.takeUnless { it.isClosed }
        val opened = window?.let { WKWebView(frame = CGRectMake(0.0, 0.0, 1.0, 1.0), configuration = configuration) }
        // once this returned it, which gives the page its web view
        onMain {
            opened?.let(window::opened)
            // also for a page that gets none, so that the page's list and this one stay the same
            web?.evaluateJavaScript(VideoScript.FILL, completionHandler = null)
        }
        return opened
    }

    override fun copyPictures(name: String, onPicture: (String) -> Unit): Int {
        val number = copyNumbers.updateAndGet { it + 1 }
        onMain { copies[number] = onPicture }
        run("${PageScripts.COPIES}\ncopies.start($number, '$name')")
        return number
    }

    override fun stopCopying(number: Int) {
        onMain { copies -= number }
        run("copies.stop($number)")
    }

    override fun run(script: String) = onMain {
        web?.evaluateJavaScript(script, completionHandler = null)
    }

    override fun close(afterMs: Long) = onMain {
        val number = ++closes
        dispatch_after(
            dispatch_time(DISPATCH_TIME_NOW, afterMs * NSEC_PER_MSEC.toLong()),
            dispatch_get_main_queue(),
        ) { if (number == closes) remove() }
    }

    /** Ends the web view */
    private fun remove() {
        // its configuration holds the delegate until then, a cycle that neither Kotlin's nor Objective-C's memory management sees
        web?.configuration?.userContentController?.removeAllScriptMessageHandlers()
        web?.navigationDelegate = null
        web?.UIDelegate = null
        web?.onLeft = null
        stopWaiting()
        web?.removeFromSuperview()
        web = null
        delegate = null
        turns.tell(this, SoundTurns.PLAYS_NOTHING)
        // they show nothing without this one
        windows.forEach { it.close() }
        windows.clear()
        opening.clear()
    }

    /** Runs [block] on the main queue */
    private fun onMain(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

    /** A web view with this [configuration] and one point in size, which says when it's in no window any more */
    private class HiddenWebView(configuration: WKWebViewConfiguration) :
        WKWebView(frame = CGRectMake(0.0, 0.0, 1.0, 1.0), configuration = configuration) {
        /** Called when the window it was in is gone, or it was taken out; null for nothing. It has to be null in the end, or this is never freed. */
        var onLeft: (() -> Unit)? = null

        override fun didMoveToWindow() {
            super.didMoveToWindow()
            if (window == null) onLeft?.invoke()
        }
    }

    /**
     * Hands what the page posts to [listener], and its copies of pictures to [onCopy], and what it does with the sound to [onShare], keeps it where it is, gives those it opens a
     * web view with [open], and calls [onEnded] when the system ends its process
     */
    private class Delegate(
        private val listener: ScriptPageListener,
        private val setup: PageSetup,
        private val open: (WKWebViewConfiguration) -> WKWebView?,
        private val onCopy: (String) -> Unit,
        private val onShare: (String) -> Unit,
        private val onEnded: () -> Unit,
    ) : NSObject(),
        WKScriptMessageHandlerProtocol,
        WKNavigationDelegateProtocol,
        WKUIDelegateProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
            val post =
                when (didReceiveScriptMessage.name) {
                    COPIES -> onCopy
                    SoundTurns.SHARES_NAME -> onShare
                    else -> listener::onPosted
                }
            (didReceiveScriptMessage.body as? String)?.let(post)
        }

        /** Only the page itself loads */
        override fun webView(
            webView: WKWebView,
            decidePolicyForNavigationAction: WKNavigationAction,
            decisionHandler: (WKNavigationActionPolicy) -> Unit,
        ) {
            val url: NSURL? = decidePolicyForNavigationAction.request.URL
            decisionHandler(
                if (url?.absoluteString == (setup.address ?: "about:blank")) {
                    WKNavigationActionPolicy.WKNavigationActionPolicyAllow
                } else {
                    WKNavigationActionPolicy.WKNavigationActionPolicyCancel
                },
            )
        }

        /** The page may open the devices it was made for, and nothing else */
        override fun webView(
            webView: WKWebView,
            requestMediaCapturePermissionForOrigin: WKSecurityOrigin,
            initiatedByFrame: WKFrameInfo,
            type: WKMediaCaptureType,
            decisionHandler: (WKPermissionDecision) -> Unit,
        ) {
            val isAllowed =
                when (type) {
                    WKMediaCaptureType.WKMediaCaptureTypeMicrophone -> setup.microphone
                    WKMediaCaptureType.WKMediaCaptureTypeCamera -> setup.camera
                    else -> setup.microphone && setup.camera
                }
            decisionHandler(
                if (isAllowed) {
                    WKPermissionDecision.WKPermissionDecisionGrant
                } else {
                    WKPermissionDecision.WKPermissionDecisionDeny
                },
            )
        }

        override fun webView(
            webView: WKWebView,
            createWebViewWithConfiguration: WKWebViewConfiguration,
            forNavigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures,
        ): WKWebView? = open(createWebViewWithConfiguration)

        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
            onEnded()
            listener.onGone("The system ended the web view")
        }
    }
}
