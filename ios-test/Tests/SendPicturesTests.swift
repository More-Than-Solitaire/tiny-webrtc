import LoopbackKit
import WebKit
import XCTest

/// The app's own pictures (SendPicturesTests.kt), in iOS's real web view
final class SendPicturesWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendPicturesTests()

    @MainActor
    func testSendsPicturesOfAnySize() async throws {
        try await inWebPage { try await tests.sendsPicturesOfAnySize(page: $0) }
    }

    @MainActor
    func testRefusesWhatIsNoPicture() async throws {
        try await inWebPage { try await tests.refusesWhatIsNoPicture(page: $0) }
    }

    @MainActor
    func testEndsWithTheConnection() async throws {
        try await inWebPage { try await tests.endsWithTheConnection(page: $0) }
    }

    @MainActor
    func testEndsBeforeTheLastMessage() async throws {
        try await inWebPage { try await tests.endsBeforeTheLastMessage(page: $0) }
    }

    @MainActor
    func testIsRefusedIfNobodyLooks() async throws {
        try await inWebPage { try await tests.isRefusedIfNobodyLooks(page: $0) }
    }

    @MainActor
    func testLeavesNoPictureBehind() async throws {
        try await inWebPage { try await tests.leavesNoPictureBehind(page: $0) }
    }

    @MainActor
    func testLeavesNoPictureBehindOnABadNetwork() async throws {
        try await inWebPage { try await IosLoopbackKt.iosLeavesNoPictureBehindOnABadNetwork(page: $0) }
    }

    /// The library's page is taken out of its window, as iOS then takes the camera from it as it does in the background
    @MainActor
    func testLeavesNobodyBehind() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { page in
            let window = self.window(), others = window.subviews
            var taken: [UIView] = []
            try await IosLoopbackKt.iosLeavesNobodyBehind(
                page: page,
                leave: {
                    taken = window.subviews.filter { $0 is WKWebView && !others.contains($0) }
                    taken.forEach { $0.removeFromSuperview() }
                },
                comeBack: { taken.forEach { window.insertSubview($0, at: 0) } })
        }
    }

    @MainActor
    func testGivesWayToTheCameraAndTakesItBack() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await tests.givesWayToTheCameraAndTakesItBack(page: $0) }
    }
}
