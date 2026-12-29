import LoopbackKit
import XCTest

/// Closing right after sending on bad networks (ClosingTests.kt), in iOS's real web view
final class ClosingWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosClosingTests()

    @MainActor
    func testASlowLineGetsEverything() async throws { try await tests.aSlowLineGetsEverything() }

    @MainActor
    func testABlockedLineIsTold() async throws { try await tests.aBlockedLineIsTold() }

    @MainActor
    func testLostPacketsAreNoFailure() async throws { try await tests.lostPacketsAreNoFailure() }
}
