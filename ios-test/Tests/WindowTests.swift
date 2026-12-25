import LoopbackKit
import WebKit
import XCTest

/// Connections go on when a window of the app goes away or only comes later, as iOS suspends a page that's in none
final class WindowTests: XCTestCase {
    /// A window in front is the key window, such as that of a video on the whole screen
    @MainActor
    func testOutlivesAWindowInFront() async throws {
        let app = try await appWindow(), scene = try XCTUnwrap(app.windowScene)
        var other: UIWindow? = UIWindow(windowScene: scene)
        other?.makeKeyAndVisible()
        let peer = BrowserPeer()
        defer { peer.close() }
        try await goesOn(peer, in: app) {
            other?.isHidden = true
            other = nil
        }
    }

    /// An app can replace its window
    @MainActor
    func testOutlivesTheWindowItIsIn() async throws {
        let app = try await appWindow(), scene = try XCTUnwrap(app.windowScene), all = scene.windows
        for window in all { window.windowScene = nil }
        var other: UIWindow? = UIWindow(windowScene: scene)
        weak var isThere = other
        other?.isHidden = false
        let peer = BrowserPeer()
        defer { peer.close() }
        try await Task.sleep(nanoseconds: 1_000_000_000)
        let started = other.map { pages(in: $0).count }
        for window in all { window.windowScene = scene }
        XCTAssertEqual(started, 1, "The library's page isn't in the only window")
        try await goesOn(peer, in: app) {
            other?.isHidden = true
            other = nil
        }
        XCTAssertNil(isThere, "The window isn't gone")
    }

    /// An app can connect before it shows its first window
    @MainActor
    func testWaitsForAWindow() async throws {
        let app = try await appWindow(), scene = try XCTUnwrap(app.windowScene), all = scene.windows
        for window in all { window.windowScene = nil }
        let isAlone = scene.windows.isEmpty
        let peer = BrowserPeer()
        defer { peer.close() }
        try await Task.sleep(nanoseconds: 1_000_000_000)
        let before = pages(in: app).count
        app.isHidden = true
        for window in all { window.windowScene = scene }
        app.makeKeyAndVisible()
        XCTAssertTrue(isAlone, "There was a window")
        XCTAssertEqual(before, 0)
        try await goesOn(peer, in: app) {}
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

    /// The app's window, once the pages of earlier tests are gone, which stay for a while after `close`
    @MainActor
    private func appWindow() async throws -> UIWindow {
        let app = window()
        for _ in 0..<150 where !pages(in: app).isEmpty { try await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertTrue(pages(in: app).isEmpty, "Pages of earlier tests are still there")
        return app
    }

    /// The web views that are right in `window`
    @MainActor
    private func pages(in window: UIWindow) -> [WKWebView] { window.subviews.compactMap { $0 as? WKWebView } }
}
