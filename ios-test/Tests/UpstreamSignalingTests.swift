import LoopbackKit
import XCTest

/// WebRTC's and the browsers' own tests of odd offers, answers and candidates (UpstreamSignalingTests.kt), in iOS's real web view
final class UpstreamSignalingWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamSignalingTests()

    @MainActor
    func testCandidatesCanComeTwice() async throws { try await upstream.candidatesCanComeTwice() }

    @MainActor
    func testRefusesBadIceNames() async throws { try await upstream.refusesBadIceNames() }

    @MainActor
    func testGoesOnAfterABadOffer() async throws { try await upstream.goesOnAfterABadOffer() }

    @MainActor
    func testGoesOnAfterABadAnswer() async throws { try await upstream.goesOnAfterABadAnswer() }

    @MainActor
    func testTwoRestartsNeedOneOffer() async throws { try await upstream.twoRestartsNeedOneOffer() }

    @MainActor
    func testARestartIsNotSeen() async throws { try await upstream.aRestartIsNotSeen() }

    @MainActor
    func testRefusesAnAnswerNobodyAskedFor() async throws { try await upstream.refusesAnAnswerNobodyAskedFor() }

    @MainActor
    func testTheSameOfferCanComeTwice() async throws { try await upstream.theSameOfferCanComeTwice() }

    @MainActor
    func testRefusesItsOwnOffer() async throws { try await upstream.refusesItsOwnOffer() }

    @MainActor
    func testBothFirstOffersAreRefused() async throws { try await upstream.bothFirstOffersAreRefused() }

    @MainActor
    func testTheOtherSideCanBeIceLite() async throws { try await upstream.theOtherSideCanBeIceLite() }

    @MainActor
    func testLinesNeedNoMid() async throws { try await upstream.linesNeedNoMid() }

    @MainActor
    func testTurnsDownWhatNobodyKnows() async throws { try await upstream.turnsDownWhatNobodyKnows() }

    @MainActor
    func testAnswersFirefox() async throws { try await upstream.answersFirefox() }

    @MainActor
    func testCandidatesNobodyCanReachDoNoHarm() async throws { try await upstream.candidatesNobodyCanReachDoNoHarm() }

    @MainActor
    func testTheStatesComeInOrder() async throws { try await upstream.theStatesComeInOrder() }

    @MainActor
    func testAnOfferHasOnlyNewCandidates() async throws { try await upstream.anOfferHasOnlyNewCandidates() }

    @MainActor
    func testANewChannelIsInTheStats() async throws { try await upstream.aNewChannelIsInTheStats() }

    @MainActor
    func testOffersCanMeetAnyTime() async throws { try await upstream.offersCanMeetAnyTime() }
}
