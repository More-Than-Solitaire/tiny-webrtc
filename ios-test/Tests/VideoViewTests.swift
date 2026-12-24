import LoopbackKit
import XCTest

/// A view that's gone once nothing else holds it
private final class Weak {
    weak var view: UIView?

    init(_ view: UIView) { self.view = view }
}

/// The other side's video, which a web page sends, in the views of an app
@MainActor
final class VideoViewTests: XCTestCase {
    /// The page on the other side, whose picture is 160 by 120
    private var page: VideoWeb!
    /// The connections to close after the test
    private var peers: [VideoPeer] = []
    /// The views to remove after the test
    private var views: [UIView] = []
    /// Where a video goes
    private let place = CGRect(x: 20, y: 100, width: 160, height: 120)

    override func setUp() async throws {
        page = VideoWeb(decision: .deny)
        window().insertSubview(page.web, at: 0)
        await page.load(nil)
        try await page.ask("picture('p', 0, 160, 120, 15)")
    }

    override func tearDown() async throws {
        for view in views { view.removeFromSuperview() }
        for peer in peers { peer.close() }
        page.close()
    }

    func testShowsTheOtherSidesVideoWhereverItsViewsAre() async throws {
        let peer = try await answering()
        let size = try await peer.size()
        XCTAssertEqual(size, "160 120")
        let view = try await shown(peer, at: place)
        try await assertShows(window(), place, "rgbw")
        // a second one of the same video
        let below = place.offsetBy(dx: 0, dy: 150)
        let other = try await shown(peer, at: below)
        try await assertShows(window(), below, "rgbw")
        view.removeFromSuperview()
        XCTAssertTrue(view.subviews.isEmpty)
        try await assertShows(window(), below, "rgbw")
        let second = UIWindow(windowScene: window().windowScene!)
        second.isHidden = false
        defer { second.isHidden = true }
        second.addSubview(view)
        try await assertShows(second, place, "rgbw")
        try await page.ask("say(0)")
        let text = try await peer.text()
        XCTAssertEqual(text, "0")
        peer.clear(view: other)
        XCTAssertTrue(other.subviews.isEmpty)
        XCTAssertTrue(peer.isOpen)
    }

    func testKeepsThePicturesShape() async throws {
        let peer = try await answering()
        // twice as wide as the picture, which leaves a quarter free on either side
        let wide = CGRect(x: 20, y: 100, width: 240, height: 90)
        let view = try await shown(peer, at: wide)
        view.backgroundColor = .gray
        try await assertShows(window(), CGRect(x: 80, y: 100, width: 120, height: 90), "rgbw")
        try await assertShows(window(), wide, "????")
        peer.fill(view: view)
        try await assertShows(window(), wide, "rgbw")
        view.frame = place
        try await assertShows(window(), place, "rgbw")
    }

    func testShowsAVideoInCompose() async throws {
        let peer = try await answering()
        // a controller's view has to be in the view of the controller it's in
        let screen = UIWindow(windowScene: window().windowScene!), root = UIViewController(), controller = peer.compose()
        screen.rootViewController = root
        screen.isHidden = false
        defer { screen.isHidden = true }
        root.addChild(controller)
        controller.view.frame = place
        root.view.addSubview(controller.view)
        controller.didMove(toParent: root)
        try await assertShows(screen, place, "rgbw")
    }

    func testGetsVideoAsTheSideThatOffers() async throws {
        let peer = VideoPeer(wants: true)
        peers.append(peer)
        let offer = try await peer.offer()
        let answer = try await page.ask("answer(sdp, ['p'])", ["sdp": offer]) as! String
        try await peer.accept(answer: answer)
        let size = try await peer.size()
        XCTAssertEqual(size, "160 120")
    }

    func testSaysWhenPicturesStopAndEnd() async throws {
        let peer = try await answering()
        _ = try await peer.size()
        try await page.ask("stop('p')")
        try await peer.waitUntilStopped()
        XCTAssertTrue(peer.hasVideo)
        _ = try await shown(peer, at: place)
        peer.close()
        try await peer.waitUntilGone()
    }

    func testLetsGoOfAViewThatIsGone() async throws {
        let peer = try await answering()
        let gone = try await shownAndRemoved(peer)
        for _ in 0..<100 where gone.view != nil {
            peer.collectGarbage()
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertNil(gone.view)
        XCTAssertTrue(peer.isOpen && peer.hasVideo)
    }

    func testLeavesOutH265() async throws {
        let theirs = try await page.ask("offer(['p'])") as! String
        XCTAssertTrue(theirs.contains("H265/90000"), "This web view has no H.265 to leave out")
        for wantsAnswer in [false, true] {
            let peer = VideoPeer(wants: true)
            peers.append(peer)
            let own = try await (wantsAnswer ? peer.answer(offer: theirs) : peer.offer())
            XCTAssertTrue(own.contains("H264/90000") && own.contains("VP8/90000"))
            XCTAssertFalse(own.contains("H265/90000"))
        }
    }

    func testTakesNoVideoItDidNotAskFor() async throws {
        let peer = try await answering(wants: false)
        try await page.ask("say(0)")
        let text = try await peer.text()
        XCTAssertEqual(text, "0")
        XCTAssertFalse(peer.hasVideo)
        let direction = try await page.ask("pc.getTransceivers()[0].currentDirection") as? String
        XCTAssertEqual(direction, "inactive")
    }

    /// An open connection that answered the page, which sends its picture
    private func answering(wants: Bool = true) async throws -> VideoPeer {
        let peer = VideoPeer(wants: wants)
        peers.append(peer)
        let offer = try await page.ask("offer(['p'])") as! String
        let answer = try await peer.answer(offer: offer)
        try await page.ask("accept(sdp)", ["sdp": answer])
        try await page.ask("opened()")
        return peer
    }

    /// A view that showed the video of `peer`, once it's gone; nothing here holds it any more
    private func shownAndRemoved(_ peer: VideoPeer) async throws -> Weak {
        let view = try await shown(peer, at: place)
        try await assertShows(window(), place, "rgbw")
        view.removeFromSuperview()
        views.removeAll()
        return Weak(view)
    }

    /// A view with the video of `peer` in the app's window
    private func shown(_ peer: VideoPeer, at frame: CGRect) async throws -> UIView {
        let view = try await peer.view()
        view.frame = frame
        views.append(view)
        window().addSubview(view)
        return view
    }
}
