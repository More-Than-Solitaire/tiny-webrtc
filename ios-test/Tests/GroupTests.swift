import LoopbackKit
import XCTest

/// Several people in one connection (GroupTests.kt), in iOS's real web view
@MainActor
final class GroupWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosGroupTests()
    /// Where the nine videos go
    private var places: [UIView] = []

    override func tearDown() async throws {
        for place in places { place.removeFromSuperview() }
    }

    func testFollowsWhoComesAndGoes() async throws {
        try await inWebPage { try await tests.followsWhoComesAndGoes(page: $0) }
    }

    func testShowsNobodyUnderAnothersName() async throws {
        let stage = stage()
        try await inWebPage { try await tests.showsNobodyUnderAnothersName(page: $0, stage: stage) }
    }

    func testTakesAWholeCall() async throws {
        let stage = stage()
        try await inWebPage { try await tests.takesAWholeCall(page: $0, stage: stage, people: 9) }
    }

    /// The app's window with a place for each video, in three rows
    private func stage() -> Stage {
        places = (0..<9).map { index -> UIView in
            let left = 10 + index % 3 * 110
            let top = 100 + index / 3 * 90
            return UIView(frame: CGRect(x: CGFloat(left), y: CGFloat(top), width: 100, height: 75))
        }
        let window = window(), frames = places.map(\.frame)
        return IosLoopbackKt.iosStage(window: window, frames: places) { index in self.seen(window, frames[index.intValue]) }
    }
}
