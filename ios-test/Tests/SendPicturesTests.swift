import LoopbackKit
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
    func testGivesWayToTheCameraAndTakesItBack() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await tests.givesWayToTheCameraAndTakesItBack(page: $0) }
    }
}
