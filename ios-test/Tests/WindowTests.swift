import LoopbackKit
import WebKit
import XCTest

/// Connections go on when a window of the app goes away or only comes later, as iOS suspends a page that's in none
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

    /// An app can connect before it shows its first window
    @MainActor
    func testWaitsForAWindow() async throws {
        let app = window(), scene = try XCTUnwrap(app.windowScene), all = scene.windows
        for window in all { window.windowScene = nil }
        let isAlone = scene.windows.isEmpty
        let peer = BrowserPeer()
        defer { peer.close() }
        try await Task.sleep(nanoseconds: 1_000_000_000)
        app.isHidden = true
        for window in all { window.windowScene = scene }
        let before = pages(in: app).count
        app.makeKeyAndVisible()
        XCTAssertTrue(isAlone, "There was a window")
        XCTAssertEqual(before, 0)
        try await goesOn(peer, in: app) {}
    }

    /// Connects while there's another window, which `show` shows, and fails unless the library's page goes on after that's gone
    @MainActor
    private func outlives(_ show: (UIWindow) -> Void) async throws {
        let app = window()
        var other: UIWindow? = UIWindow(windowScene: try XCTUnwrap(app.windowScene))
        show(try XCTUnwrap(other))
        let peer = BrowserPeer()
        defer { peer.close() }
        try await goesOn(peer, in: app) {
            other?.isHidden = true
            other = nil
        }
    }

    /// Connects `peer` to a page, calls `change`, and fails unless the page of `peer` is in the window `app` then, and still carries messages
    @MainActor
    private func goesOn(_ peer: BrowserPeer, in app: UIWindow, after change: () -> Void) async throws {
        let page = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        app.insertSubview(page, at: 0)
        defer { page.removeFromSuperview() }
        let offer = try await peer.offer()
        let answer = try await page.callAsyncJavaScript(LoopbackTests.page, arguments: ["offer": offer], in: nil, contentWorld: .page)
        try await peer.open(answer: try XCTUnwrap(answer as? String))

        change()
        try await Task.sleep(nanoseconds: 1_000_000_000)
        let ours = pages(in: app).filter { $0 !== page }
        XCTAssertEqual(ours.count, 1, "The library's page isn't in the app's window")
        for web in ours {
            let seen = try await web.evaluateJavaScript("document.visibilityState")
            XCTAssertEqual(seen as? String, "visible")
        }
        let reply = try await peer.ask(text: "hello")
        XCTAssertEqual(reply, "HELLO")
    }

    /// The web views that are right in `window`
    @MainActor
    private func pages(in window: UIWindow) -> [WKWebView] { window.subviews.compactMap { $0 as? WKWebView } }
}
