package org.morethansolitaire.tinywebrtc

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.accessibilityElementsHidden
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/** WebRTC with iOS's WKWebView */
public fun TinyWebRtc(): TinyWebRtc = PageWebRtc(isSupported = true) { WKWebViewScriptPage() }

/** A [ScriptPage] in a web view nobody sees. Everything happens on the main queue, which a web view needs and which keeps calls in order. */
@OptIn(ExperimentalForeignApi::class)
private class WKWebViewScriptPage : ScriptPage {
    /** The web view while there's one; only used on the main queue */
    private var web: WKWebView? = null

    /** Follows [web], which only holds it weakly as its delegate; null before [load] and after [close]. Only used on the main queue. */
    private var delegate: Delegate? = null

    /** Whether [close] was called; only used on the main queue */
    private var closed = false

    override fun load(html: String, listener: ScriptPageListener) = onMain {
        if (closed) return@onMain
        val delegate = Delegate(listener) { remove() }
        val configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
        configuration.userContentController.addScriptMessageHandler(delegate, name = PeerPage.BRIDGE_NAME)
        val web = WKWebView(frame = CGRectMake(0.0, 0.0, 1.0, 1.0), configuration = configuration)
        web.navigationDelegate = delegate
        web.userInteractionEnabled = false
        web.accessibilityElementsHidden = true
        // iOS suspends the scripts of a web view that's in no window, so it goes behind everything
        window()?.insertSubview(web, atIndex = 0)
        this.delegate = delegate
        this.web = web
        web.loadHTMLString(html, baseURL = null)
    }

    /** The window on screen, or null if the app has none */
    private fun window(): UIWindow? {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        val scene = scenes.firstOrNull { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull()
        val windows = scene?.windows.orEmpty().filterIsInstance<UIWindow>()
        return windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull()
    }

    override fun run(script: String) = onMain {
        web?.evaluateJavaScript(script, completionHandler = null)
    }

    override fun close() = onMain {
        if (closed) return@onMain
        closed = true
        dispatch_after(
            dispatch_time(DISPATCH_TIME_NOW, ScriptPage.CLOSE_DELAY_MS * NSEC_PER_MSEC.toLong()),
            dispatch_get_main_queue(),
        ) { remove() }
    }

    /** Ends the web view */
    private fun remove() {
        // its configuration holds the delegate until then, a cycle that neither Kotlin's nor Objective-C's memory management sees
        web?.configuration?.userContentController?.removeAllScriptMessageHandlers()
        web?.navigationDelegate = null
        web?.removeFromSuperview()
        web = null
        delegate = null
    }

    /** Runs [block] on the main queue */
    private fun onMain(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

    /** Hands what the page posts to [listener], keeps it where it is, and calls [onEnded] when the system ends its process */
    private class Delegate(private val listener: ScriptPageListener, private val onEnded: () -> Unit) :
        NSObject(),
        WKScriptMessageHandlerProtocol,
        WKNavigationDelegateProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
            (didReceiveScriptMessage.body as? String)?.let(listener::onPosted)
        }

        /** Only the page itself loads, which has no address of its own */
        override fun webView(
            webView: WKWebView,
            decidePolicyForNavigationAction: WKNavigationAction,
            decisionHandler: (WKNavigationActionPolicy) -> Unit,
        ) {
            val url: NSURL? = decidePolicyForNavigationAction.request.URL
            decisionHandler(
                if (url?.absoluteString == "about:blank") {
                    WKNavigationActionPolicy.WKNavigationActionPolicyAllow
                } else {
                    WKNavigationActionPolicy.WKNavigationActionPolicyCancel
                },
            )
        }

        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
            onEnded()
            listener.onGone("The system ended the web view")
        }
    }
}
