import LoopbackKit
import OSLog
import XCTest

/// The app's own pictures (SendPicturesTests.kt), in iOS's real web view
final class SendPicturesWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendPicturesTests()

    /// Fails if the library writes a warning into the log while `block` runs, such as that no picture comes out of an encoder
    @MainActor
    private func withoutWarnings(_ block: () async throws -> Void) async throws {
        let start = Date()
        try await block()
        // without this one, the log can't be read, and nothing in it would mean nothing
        NSLog("tiny-webrtc: That was all")
        let store = try OSLogStore(scope: .currentProcessIdentifier)
        let all = try store.getEntries(at: store.position(date: start)).filter { $0.date >= start }.map(\.composedMessage)
        let warnings = all.filter { $0.contains("tiny-webrtc: ") }
        XCTAssertEqual(warnings, ["tiny-webrtc: That was all"])
    }

    @MainActor
    func testSendsPicturesOfAnySize() async throws {
        try await inWebPage { try await tests.sendsPicturesOfAnySize(page: $0) }
    }

    @MainActor
    func testSendsLargePictures() async throws {
        try await withoutWarnings { try await inWebPage { try await tests.sendsLargePictures(page: $0) } }
    }

    @MainActor
    func testGoesOnWithALargeCamera() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await withoutWarnings { try await inWebPage { try await tests.goesOnWithALargeCamera(page: $0) } }
    }

    @MainActor
    func testSendsWhatIsTooLargeForH264() async throws {
        try await inWebPage { try await tests.sendsWhatIsTooLargeForH264(page: $0) }
    }

    @MainActor
    func testSendsNoH265() async throws {
        try await inWebPage { try await tests.sendsNoH265(page: $0) }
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
