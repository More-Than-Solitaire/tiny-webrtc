import LoopbackKit
import XCTest

/// The other side's track of an engine, whose pictures the page makes, in the views of an app
@MainActor
final class EngineVideoTests: XCTestCase {
    /// The track
    private var video: EngineVideo!
    /// The views to remove after the test
    private var views: [UIView] = []
    /// Where a video goes
    private let place = CGRect(x: 20, y: 100, width: 160, height: 120)

    override func setUp() async throws { video = EngineVideo() }

    override func tearDown() async throws {
        for view in views { view.removeFromSuperview() }
        video.close()
    }

    func testShowsATrackWhereverItsViewsAre() async throws {
        let view = try await shown(at: place)
        try await assertShows(window(), place, "rgbw", about: { self.video.about(view: view) })
        let size = try await video.size(view: view, width: 160)
        XCTAssertEqual(size, "160 120")
        // a second one of the same track
        let below = place.offsetBy(dx: 0, dy: 150)
        let other = try await shown(at: below)
        try await assertShows(window(), below, "rgbw", about: { self.video.about(view: other) })
        try await video.draw(width: 320, height: 240, turn: 1)
        try await assertShows(window(), below, "gbwr", about: { self.video.about(view: other) })
        let larger = try await video.size(view: other, width: 320)
        XCTAssertEqual(larger, "320 240")
        view.removeFromSuperview()
        XCTAssertTrue(view.subviews.isEmpty)
        window().addSubview(view)
        try await assertShows(window(), place, "gbwr", about: { self.video.about(view: view) })
        video.clear(view: other)
        XCTAssertTrue(other.subviews.isEmpty)
    }

    func testKeepsThePicturesShape() async throws {
        // twice as wide as the picture, which leaves a quarter free on either side
        let wide = CGRect(x: 20, y: 100, width: 240, height: 90)
        let view = try await shown(at: wide)
        view.backgroundColor = .gray
        try await assertShows(window(), CGRect(x: 80, y: 100, width: 120, height: 90), "rgbw", about: { self.video.about(view: view) })
        try await assertShows(window(), wide, "????", about: { self.video.about(view: view) })
        video.fill(view: view)
        try await assertShows(window(), wide, "rgbw", about: { self.video.about(view: view) })
    }

    func testShowsATrackInCompose() async throws {
        // a controller's view has to be in the view of the controller it's in
        let screen = UIWindow(windowScene: window().windowScene!), root = UIViewController(), controller = try await video.compose()
        screen.rootViewController = root
        screen.isHidden = false
        defer { screen.isHidden = true }
        root.addChild(controller)
        controller.view.frame = place
        root.view.addSubview(controller.view)
        controller.didMove(toParent: root)
        try await assertShows(screen, place, "rgbw")
    }

    func testLetsGoOfAViewThatIsGone() async throws {
        let gone = try await shownAndRemoved()
        for _ in 0..<100 where gone.view != nil {
            video.collectGarbage()
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertNil(gone.view)
    }

    /// A view that showed the track and that nobody has any more, unless the library does
    private func shownAndRemoved() async throws -> Weak {
        let view = try await shown(at: place)
        try await assertShows(window(), place, "rgbw", about: { self.video.about(view: view) })
        view.removeFromSuperview()
        views.removeAll()
        return Weak(view)
    }

    /// A view with the track in the app's window
    private func shown(at frame: CGRect) async throws -> UIView {
        let view = try await video.view()
        view.frame = frame
        views.append(view)
        window().addSubview(view)
        return view
    }
}
