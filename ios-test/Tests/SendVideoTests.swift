import LoopbackKit
import XCTest

/// The camera (SendVideoTests.kt), in iOS's real web view. A simulator has WebKit's made-up one, and has to be told before that the app may
/// use it, as in ci.yml.
final class SendVideoWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendVideoTests()

    @MainActor
    func testOpensTheCamera() async throws { try await tests.opensTheCamera() }

    @MainActor
    func testRefusesACameraNobodyTakes() async throws { try await tests.refusesACameraNobodyTakes() }

    @MainActor
    func testSendsTheCamera() async throws {
        try skipOnADevice()
        try await tests.sendsTheCamera()
    }

    @MainActor
    func testIsSeenInALineOfItsOwn() async throws {
        try skipOnADevice()
        try await inWebPage { try await tests.isSeenInALineOfItsOwn(page: $0) }
    }

    @MainActor
    func testStopsACameraNobodyTakes() async throws {
        try skipOnADevice()
        try await tests.stopsACameraNobodyTakes()
    }

    /// Skips the test on a real iPhone, as it's in someone's room
    private func skipOnADevice() throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
    }
}
