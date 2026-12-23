import LoopbackKit
import XCTest

/// The browsers' own tests of stats and settings (UpstreamStatsTests.kt), in iOS's real web view
final class UpstreamStatsWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamStatsTests()

    @MainActor
    func testARelayPolicyFindsNoCandidatesToOffer() async throws { try await upstream.aRelayPolicyFindsNoCandidatesToOffer() }

    @MainActor
    func testARelayPolicyFindsNoCandidatesToAnswer() async throws { try await upstream.aRelayPolicyFindsNoCandidatesToAnswer() }

    @MainActor
    func testStatsWorkOnNewAndClosedConnections() async throws { try await upstream.statsWorkOnNewAndClosedConnections() }

    @MainActor
    func testTellsTheRoundTripTime() async throws { try await upstream.tellsTheRoundTripTime() }

    @MainActor
    func testAChannelStartsWithNothing() async throws { try await upstream.aChannelStartsWithNothing() }

    @MainActor
    func testCountsTheBytesOfMessages() async throws { try await upstream.countsTheBytesOfMessages() }
}
