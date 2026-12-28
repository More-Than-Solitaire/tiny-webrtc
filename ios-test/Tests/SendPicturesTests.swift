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
    func testSendsLargePictures() async throws {
        try await inWebPage { try await tests.sendsLargePictures(page: $0) }
    }

    @MainActor
    func testGoesOnWithALargeCamera() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await tests.goesOnWithALargeCamera(page: $0) }
    }

    @MainActor
    func testSendsWhatIsTooLargeForH264() async throws {
        try await inWebPage { try await tests.sendsWhatIsTooLargeForH264(page: $0) }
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

    /// Without leaving the app, as a test can't do that here
    @MainActor
    func testLeavesNobodyBehind() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await IosLoopbackKt.iosLeavesNobodyBehind(page: $0) }
    }

    @MainActor
    func testGivesWayToTheCameraAndTakesItBack() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await tests.givesWayToTheCameraAndTakesItBack(page: $0) }
    }
}
