import LoopbackKit
import WebKit

/// An AudioPage in a web view nobody sees, set up like tiny-webrtc's own except for what a test tries
@MainActor
final class AudioWeb: NSObject, WKUIDelegate, WKNavigationDelegate {
    /// What the page asked its app to allow, and for which address
    private(set) var requests: [String] = []

    /// The web view
    private let web: WKWebView

    /// What the app answers when the page wants the microphone
    private let decision: WKPermissionDecision

    /// Goes on once the page is there
    private var loaded: CheckedContinuation<Void, Never>?

    /// [needsATap] is whether audio does, and [decision] what the app answers when the page wants the microphone
    init(needsATap: Bool = false, decision: WKPermissionDecision = .deny) {
        self.decision = decision
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.mediaTypesRequiringUserActionForPlayback = needsATap ? .all : []
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        super.init()
        web.uiDelegate = self
        web.navigationDelegate = self
        web.isUserInteractionEnabled = false
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        scenes.first?.windows.first?.insertSubview(web, at: 0)
    }

    /// Loads the page at [address], or without one, and returns once it's there
    func load(_ address: String?) async {
        await withCheckedContinuation { continuation in
            loaded = continuation
            web.loadHTMLString(AudioPage.shared.html(), baseURL: address.flatMap { URL(string: $0) })
        }
    }

    /// What the page's promise [script] gives, with [arguments] as its variables; throws what it's rejected with
    func ask(_ script: String, _ arguments: [String: Any] = [:]) async throws -> Any? {
        try await web.callAsyncJavaScript("return " + script, arguments: arguments, in: nil, contentWorld: .page)
    }

    /// Ends the page
    func close() { web.removeFromSuperview() }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        loaded?.resume()
        loaded = nil
    }

    func webView(
        _ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo,
        type: WKMediaCaptureType, decisionHandler: @escaping (WKPermissionDecision) -> Void
    ) {
        requests.append("\(type == .microphone ? "microphone" : "more") for \(origin.protocol)://\(origin.host)")
        decisionHandler(decision)
    }
}
