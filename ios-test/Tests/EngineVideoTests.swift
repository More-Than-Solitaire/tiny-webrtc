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

    func testGivesATracksPictures() async throws {
        let first = try await video.pictures(count: 20) { _ in }
        XCTAssertEqual(Set(first), ["160x120 rgbw raw"])
        try await video.draw(width: 240, height: 320, turn: 1)
        try await waits(for: "240x320 gbwr raw")
        // nobody sees what the app turned off, and it comes back
        try await video.enable(isOn: false)
        try await Task.sleep(nanoseconds: 1_500_000_000)
        let begun = expectation(description: "a picture of a track that's off")
        begun.isInverted = true
        begun.assertForOverFulfill = false
        let video = video!
        let off = Task { @MainActor in try await video.pictures(count: 3) { if !$0.contains("----") { begun.fulfill() } } }
        await fulfillment(of: [begun], timeout: 4)
        off.cancel()
        try await video.enable(isOn: true)
        try await waits(for: "240x320 gbwr raw")
    }

    func testATracksPicturesEndWithIt() async throws {
        let begun = expectation(description: "pictures")
        begun.assertForOverFulfill = false
        let video = video!
        let all = Task { @MainActor in try await video.pictures(count: 100_000) { _ in begun.fulfill() } }
        await fulfillment(of: [begun], timeout: 60)
        video.close()
        let count = try await all.value.count
        XCTAssertGreaterThan(count, 0)
    }

    /// Returns once the track gives such a picture
    private func waits(for picture: String) async throws {
        var last: String?
        for _ in 0..<60 where last != picture {
            last = try await video.pictures(count: 1) { _ in }.first
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertEqual(last, picture)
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
