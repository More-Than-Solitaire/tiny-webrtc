import LoopbackKit
import XCTest

/// Candidates handed over one by one (TrickleTests.kt), in iOS's real web view
final class TrickleWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosTrickleTests()

    @MainActor
    func testBothSidesTrickle() async throws { try await tests.bothSidesTrickle() }

    @MainActor
    func testOnlyTheOfferingSideTrickles() async throws { try await tests.onlyTheOfferingSideTrickles() }

    @MainActor
    func testOnlyTheAnsweringSideTrickles() async throws { try await tests.onlyTheAnsweringSideTrickles() }

    @MainActor
    func testCandidatesCanComeFirst() async throws { try await tests.candidatesCanComeFirst() }

    @MainActor
    func testAWebPageCanTrickle() async throws {
        try await inWebPage { try await tests.aWebPageCanTrickle(page: $0) }
    }

    @MainActor
    func testClosingEndsTheCandidates() async throws { try await tests.closingEndsTheCandidates() }
}
