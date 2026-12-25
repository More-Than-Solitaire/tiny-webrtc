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
        weak var isThere = other
        other?.makeKeyAndVisible()
        let peer = BrowserPeer()
        defer { peer.close() }
        let offer = try await peer.offer()

        other?.isHidden = true
        other = nil
        try await until("the window is gone") { isThere == nil }
        try await goesOn(peer, offer, in: app)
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
        let offer = try? await peer.offer()
        let started = isThere.map { pages(in: $0).count }
        for window in all { window.windowScene = scene }
        XCTAssertEqual(started, 1, "The library's page isn't in the only window")

        other?.isHidden = true
        other = nil
        try await until("the window is gone") { isThere == nil }
        try await goesOn(peer, try XCTUnwrap(offer), in: app)
    }

    /// An app can connect before it shows its first window
    @MainActor
    func testWaitsForAWindow() async throws {
        let app = try await appWindow(), scene = try XCTUnwrap(app.windowScene), all = scene.windows
        for window in all { window.windowScene = nil }
        let isAlone = scene.windows.isEmpty
        let peer = BrowserPeer()
        defer { peer.close() }
        // the page loads for this
        let offer = try? await peer.offer()
        let before = pages(in: app).count
        app.isHidden = true
        for window in all { window.windowScene = scene }
        app.makeKeyAndVisible()
        XCTAssertTrue(isAlone, "There was a window")
        XCTAssertEqual(before, 0)
        try await goesOn(peer, try XCTUnwrap(offer), in: app)
    }

    /// Fails unless the page of `peer`, which made `offer`, gets into the window `app`, connects to another page and carries messages
    @MainActor
    private func goesOn(_ peer: BrowserPeer, _ offer: String, in app: UIWindow) async throws {
        try await until("the library's page is in the app's window") { self.pages(in: app).count == 1 }
        for web in pages(in: app) {
            let seen = try await web.evaluateJavaScript("document.visibilityState")
            XCTAssertEqual(seen as? String, "visible")
        }
        let page = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        app.insertSubview(page, at: 0)
        defer { page.removeFromSuperview() }
        let answer = try await page.callAsyncJavaScript(LoopbackTests.page, arguments: ["offer": offer], in: nil, contentWorld: .page)
        try await peer.open(answer: try XCTUnwrap(answer as? String))
        let reply = try await peer.ask(text: "hello")
        XCTAssertEqual(reply, "HELLO")
    }

    /// Returns once `holds`, and fails after 15 s
    @MainActor
    private func until(_ what: String, _ holds: () -> Bool) async throws {
        for _ in 0..<150 where !holds() { try await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertTrue(holds(), "It took too long until \(what)")
    }

    /// The app's window, once the pages of earlier tests are gone, which stay for a while after `close`
    @MainActor
    private func appWindow() async throws -> UIWindow {
        let app = window()
        try await until("the pages of earlier tests are gone") { self.pages(in: app).isEmpty }
        return app
    }

    /// The web views that are right in `window`
    @MainActor
    private func pages(in window: UIWindow) -> [WKWebView] { window.subviews.compactMap { $0 as? WKWebView } }
}
