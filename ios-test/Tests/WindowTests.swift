import LoopbackKit
import WebKit
import XCTest

/// Connections go on when a window of the app goes away, as iOS suspends a page that's in none
final class WindowTests: XCTestCase {
    /// A window in front is the key window, such as that of a video on the whole screen
    @MainActor
    func testOutlivesAWindowInFront() async throws {
        try await outlives { $0.makeKeyAndVisible() }
    }

    /// The page is in the window at the back, which an app can replace
    @MainActor
    func testOutlivesTheWindowItIsIn() async throws {
        try await outlives {
            $0.windowLevel = .normal - 1
            $0.isHidden = false
            XCTAssertEqual(self.window(), $0)
        }
    }

    /// Connects to a page while there's another window, which `show` shows, and fails unless the library's page goes on after that's gone
    @MainActor
    private func outlives(_ show: (UIWindow) -> Void) async throws {
        let app = window(), page = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        app.insertSubview(page, at: 0)
        defer { page.removeFromSuperview() }
        var other: UIWindow? = UIWindow(windowScene: try XCTUnwrap(app.windowScene))
        show(try XCTUnwrap(other))

        let peer = BrowserPeer()
        defer { peer.close() }
        let offer = try await peer.offer()
        let answer = try await page.callAsyncJavaScript(LoopbackTests.page, arguments: ["offer": offer], in: nil, contentWorld: .page)
        try await peer.open(answer: try XCTUnwrap(answer as? String))

        other?.isHidden = true
        other = nil
        try await Task.sleep(nanoseconds: 1_000_000_000)
        let ours = app.subviews.compactMap { $0 as? WKWebView }.filter { $0 !== page }
        XCTAssertEqual(ours.count, 1, "The library's page isn't in the app's window")
        for web in ours {
            let seen = try await web.evaluateJavaScript("document.visibilityState")
            XCTAssertEqual(seen as? String, "visible")
        }
        let reply = try await peer.ask(text: "hello")
        XCTAssertEqual(reply, "HELLO")
    }
}
