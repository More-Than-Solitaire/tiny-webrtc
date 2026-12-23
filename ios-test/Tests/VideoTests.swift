import LoopbackKit
import WebKit
import XCTest

/// A VideoPage in a web view behind everything in the app's window, set up like tiny-webrtc's own except for what video needs
@MainActor
final class VideoWeb: NSObject, WKUIDelegate, WKNavigationDelegate {
    let web: WKWebView
    /// What the app answers when the page wants the camera
    let decision: WKPermissionDecision
    /// The web views the page opened, in that order
    var views: [WKWebView] = []
    private var loaded: CheckedContinuation<Void, Never>?

    init(decision: WKPermissionDecision) {
        self.decision = decision
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.allowsInlineMediaPlayback = true
        // so that the page can open a web view for each video
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        // WebKit's own made-up camera, for which iOS asks nobody; a simulator has no other
        configuration.preferences.setValue(true, forKey: "mockCaptureDevicesEnabled")
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        super.init()
        web.uiDelegate = self
        web.navigationDelegate = self
    }

    func load(_ address: String?) async {
        await withCheckedContinuation { continuation in
            loaded = continuation
            web.loadHTMLString(VideoPage.shared.html(), baseURL: address.flatMap { URL(string: $0) })
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        loaded?.resume()
        loaded = nil
    }

    func webView(
        _ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo,
        type: WKMediaCaptureType, decisionHandler: @escaping (WKPermissionDecision) -> Void
    ) { decisionHandler(decision) }

    func webView(
        _ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures
    ) -> WKWebView? {
        let view = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: configuration)
        views.append(view)
        return view
    }

    /// What the page's `script` gives, or what its promise does; throws if it fails or takes half a minute
    @discardableResult
    func ask(_ script: String, _ arguments: [String: Any] = [:]) async throws -> Any? {
        try await withCheckedThrowingContinuation { continuation in
            var waiting = true
            func end(_ result: Result<Any?, Error>) {
                if waiting { continuation.resume(with: result) }
                waiting = false
            }
            web.callAsyncJavaScript("return " + script, arguments: arguments, in: nil, in: .page) { end($0.map { Optional($0) }) }
            DispatchQueue.main.asyncAfter(deadline: .now() + 30) { end(.failure(Failure(message: "Waited for the answer to \(script.prefix(60))"))) }
        }
    }

    func close() {
        web.removeFromSuperview()
        for view in views { view.removeFromSuperview() }
    }
}

/// Why a test failed
struct Failure: Error, CustomStringConvertible {
    let message: String
    var description: String { message }
}

/// What video takes in iOS's web view. tiny-webrtc has none yet: ROADMAP.md says what this is for.
@MainActor
final class VideoTests: XCTestCase {
    /// The pages to close after the test
    private var pages: [VideoWeb] = []
    /// Where a video goes
    private let place = CGRect(x: 20, y: 100, width: 160, height: 120)

    override func tearDown() async throws {
        for page in pages { page.close() }
        pages = []
    }

    func testMovesBetweenWindowsWithoutLosingAMessage() async throws {
        let sender = await page(), viewer = await page()
        try await sender.ask("picture('p', 0, 320, 240, 15)")
        try await connect(sender, ["p"], viewer)
        try await viewer.ask("show('remote0')")
        let talk = Task { @MainActor in
            var number = 0
            while !Task.isCancelled {
                try await sender.ask("say(\(number))")
                number += 1
                try await Task.sleep(nanoseconds: 20_000_000)
            }
        }
        defer { talk.cancel() }
        let first = window(), second = UIWindow(windowScene: first.windowScene!)
        second.isHidden = false
        defer { second.isHidden = true }
        for window in [first, second] {
            viewer.web.frame = place
            window.addSubview(viewer.web)
            try await assertShows(window, place, "rgbw")
            viewer.web.isHidden = true
            try await assertDecodes(viewer)
            viewer.web.isHidden = false
            viewer.web.frame = CGRect(x: 0, y: 0, width: 1, height: 1)
            first.insertSubview(viewer.web, at: 0)
            try await assertDecodes(viewer)
        }
        let heard = try await viewer.ask("heard()") as! [String: Any]
        XCTAssertGreaterThan(heard["count"] as! Int, 50)
        XCTAssertEqual(heard["missing"] as? Int, 0)
        XCTAssertEqual(heard["links"] as? String, "connecting,connected")
    }

    func testShowsEachVideoInAViewOfItsOwn() async throws {
        let sender = await page(), viewer = await page()
        for i in 0...1 { try await sender.ask("picture('p\(i)', \(i), 320, 240, 15)") }
        try await connect(sender, ["p0", "p1"], viewer)
        let places = [place, place.offsetBy(dx: 0, dy: 150)]
        for i in 0...1 {
            try await viewer.ask("openView('v\(i)')")
            viewer.views[i].frame = places[i]
            window().addSubview(viewer.views[i])
            let playing = try await viewer.ask("show('remote\(i)', 'v\(i)')") as? String
            XCTAssertEqual(playing, "playing")
        }
        try await assertShows(window(), places[0], "rgbw")
        try await assertShows(window(), places[1], "gbwr")
        // ending one leaves the other and the connection alone
        viewer.views.remove(at: 0).removeFromSuperview()
        try await assertDecodes(viewer)
        try await assertShows(window(), places[1], "gbwr")
        let link = try await viewer.ask("pc.connectionState") as? String
        XCTAssertEqual(link, "connected")
    }

    func testStartsWithoutANewOffer() async throws {
        let sides = [await page(), await page()]
        let offer = try await sides[0].ask("offerLater()") as! String
        let answer = try await sides[1].ask("answerLater(sdp)", ["sdp": offer]) as! String
        try await sides[0].ask("accept(sdp)", ["sdp": answer])
        for side in sides {
            try await side.ask("opened()")
            try await side.ask("picture('p', 0, 320, 240, 15)")
        }
        try await sides[0].ask("start('p')")
        try await assertDecodes(sides[1])
        try await sides[1].ask("start('p')")
        try await assertDecodes(sides[0])
    }

    func testSendsTheCameraBehindEverything() async throws {
        let without = try await page().ask("camera('c')") as? String
        XCTAssertEqual(without, "no mediaDevices")
        let refused = try await page(VideoPage.shared.ADDRESS, .deny).ask("camera('c')") as? String
        XCTAssertEqual(refused, "NotAllowedError")
        let sender = await page(VideoPage.shared.ADDRESS), viewer = await page()
        let camera = try await sender.ask("camera('c')") as? String
        XCTAssertEqual(camera, "live")
        try await connect(sender, ["c"], viewer)
        try await assertDecodes(viewer)
        // WebKit only sends the camera of a page that's in a window, and goes on once it's back
        sender.web.removeFromSuperview()
        try await wait(for: "live, muted", of: sender)
        window().insertSubview(sender.web, at: 0)
        try await wait(for: "live", of: sender)
        try await assertDecodes(viewer)
    }

    func testSendsPicturesTheAppMakes() async throws {
        let sender = await page(), viewer = await page()
        try await sender.ask("screenOf('s', 180, 320)")
        try await connect(sender, ["s"], viewer)
        try await viewer.ask("show('remote0')")
        let size = CGSize(width: 180, height: 320)
        let picture = UIGraphicsImageRenderer(size: size).image { context in
            for (i, color) in [UIColor.red, .green, .blue, .white].enumerated() {
                color.setFill()
                context.fill(CGRect(x: i % 2 * 90, y: i / 2 * 160, width: 90, height: 160))
            }
        }
        let base64 = picture.jpegData(compressionQuality: 0.7)!.base64EncodedString()
        var corners: String?
        for _ in 0..<200 where corners != "rgbw" {
            try await sender.ask("image(it)", ["it": base64])
            corners = (try await viewer.ask("look('remote0')") as? [String: Any])?["corners"] as? String
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertEqual(corners, "rgbw")
    }

    /// A new page, which closes after the test
    private func page(_ address: String? = nil, _ decision: WKPermissionDecision = .grant) async -> VideoWeb {
        let page = VideoWeb(decision: decision)
        pages.append(page)
        window().insertSubview(page.web, at: 0)
        await page.load(address)
        return page
    }

    /// The app's window
    private func window() -> UIWindow {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first!.windows.first!
    }

    /// Connects two pages, the first of which sends the pictures `names`
    private func connect(_ sender: VideoWeb, _ names: [String], _ viewer: VideoWeb) async throws {
        let offer = try await sender.ask("offer(names)", ["names": names]) as! String
        let answer = try await viewer.ask("answer(sdp, [])", ["sdp": offer]) as! String
        try await sender.ask("accept(sdp)", ["sdp": answer])
        try await sender.ask("opened()")
        try await viewer.ask("opened()")
    }

    /// Returns once the camera of `page` is in this `state`
    private func wait(for state: String, of page: VideoWeb) async throws {
        var last: String?
        for _ in 0..<100 where last != state {
            last = try await page.ask("state('c')") as? String
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertEqual(last, state)
    }

    /// Fails unless more video is decoded in `page`
    private func assertDecodes(_ page: VideoWeb) async throws {
        func decoded() async throws -> Int { (try await page.ask("frames()") as! [String: Any])["decoded"] as! Int }
        let before = try await decoded()
        for _ in 0..<100 {
            if try await decoded() > before + 5 { return }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTFail("No more video is decoded after \(before) frames")
    }

    /// Fails unless `window` gets to show a picture with these `corners` at `place`
    private func assertShows(_ window: UIWindow, _ place: CGRect, _ corners: String) async throws {
        var seen = ""
        for _ in 0..<50 {
            seen = self.seen(window, place)
            if seen == corners { return }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        XCTFail("The window shows \(seen) instead of \(corners)")
    }

    /// The colors at the corners of `place` in `window`, as in VideoPage.CORNERS
    private func seen(_ window: UIWindow, _ place: CGRect) -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }.cgImage!
        var bytes = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let context = CGContext(
            data: &bytes, width: image.width, height: image.height, bitsPerComponent: 8, bytesPerRow: image.width * 4,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return [(0.2, 0.25), (0.8, 0.25), (0.2, 0.75), (0.8, 0.75)].map { x, y in
            let at = (Int(place.minY + place.height * y) * image.width + Int(place.minX + place.width * x)) * 4
            switch (bytes[at] > 150, bytes[at + 1] > 150, bytes[at + 2] > 150) {
            case (true, true, true): return "w"
            case (true, false, false): return "r"
            case (false, true, false): return "g"
            case (false, false, true): return "b"
            default: return "?"
            }
        }.joined()
    }
}
