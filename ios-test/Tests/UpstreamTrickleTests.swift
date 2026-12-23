import LoopbackKit
import XCTest

/// The browsers' own tests of ICE candidates (UpstreamTrickleTests.kt), in iOS's real web view
final class UpstreamTrickleWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamTrickleTests()

    @MainActor
    func testCandidatesOfOneSideAreEnough() async throws { try await upstream.candidatesOfOneSideAreEnough() }

    @MainActor
    func testCandidatesSayWhereTheyBelong() async throws { try await upstream.candidatesSayWhereTheyBelong() }

    @MainActor
    func testTakesTheEndOfTheCandidates() async throws { try await upstream.takesTheEndOfTheCandidates() }

    @MainActor
    func testTakesCandidatesThatSayLess() async throws { try await upstream.takesCandidatesThatSayLess() }

    @MainActor
    func testRefusesBadCandidates() async throws { try await upstream.refusesBadCandidates() }

    @MainActor
    func testRefusesCandidatesAfterClosing() async throws { try await upstream.refusesCandidatesAfterClosing() }
}
