import LoopbackKit
import WebKit
import XCTest

extension XCTestCase {
    /// Runs `block` with an empty page, which can make sound without a tap, in a web view that's in the app's window, as iOS pauses it otherwise
    @MainActor
    func inWebPage(_ block: (LoopbackKit.WebPage) async throws -> Void) async throws {
        let configuration = WKWebViewConfiguration()
        configuration.mediaTypesRequiringUserActionForPlayback = []
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = try XCTUnwrap(scenes.first?.windows.first)
        window.insertSubview(web, at: 0)
        defer { web.removeFromSuperview() }
        try await block(IosLoopbackKt.iosWebPage(web: web))
    }
}
