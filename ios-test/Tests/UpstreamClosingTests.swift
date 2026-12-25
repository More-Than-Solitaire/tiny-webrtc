import LoopbackKit
import XCTest

/// WebRTC's and the browsers' own tests of closing in the middle of something (UpstreamClosingTests.kt), in iOS's real web view
final class UpstreamClosingWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamClosingTests()

    @MainActor
    func testClosingEndsEveryStep() async throws { try await upstream.closingEndsEveryStep() }

    @MainActor
    func testCanCloseAfterEachStep() async throws { try await upstream.canCloseAfterEachStep() }

    @MainActor
    func testCanCloseInsideACollector() async throws { try await upstream.canCloseInsideACollector() }

    @MainActor
    func testCanCloseAChannelInsideItsCollector() async throws { try await upstream.canCloseAChannelInsideItsCollector() }

    @MainActor
    func testNobodyHasToHoldAChannel() async throws { try await upstream.nobodyHasToHoldAChannel() }

    @MainActor
    func testBufferedAmountCountsBytes() async throws { try await upstream.bufferedAmountCountsBytes() }

    @MainActor
    func testDeliversAFullBufferWithAnId() async throws { try await upstream.deliversAFullBufferWithAnId() }
}
