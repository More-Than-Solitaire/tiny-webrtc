import LoopbackKit
import XCTest

/// The camera (SendVideoTests.kt), in iOS's real web view. A simulator has WebKit's made-up one, and has to be told before that the app may
/// use it, as in ci.yml.
final class SendVideoWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendVideoTests()

    @MainActor
    func testOpensTheCamera() async throws { try await tests.opensTheCamera() }

    @MainActor
    func testSendsTheCamera() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device, in someone's room")
        #endif
        try await tests.sendsTheCamera()
    }
}
