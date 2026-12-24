import LoopbackKit
import XCTest

/// New offers and ICE restarts (RenegotiationTests.kt), in iOS's real web view
final class RenegotiationWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosRenegotiationTests()

    @MainActor
    func testChannelsGoOnThroughNewOffers() async throws { try await tests.channelsGoOnThroughNewOffers() }

    @MainActor
    func testBothSidesOfferAtOnce() async throws { try await tests.bothSidesOfferAtOnce() }

    @MainActor
    func testAnIceRestartGetsTheLinkBack() async throws { try await tests.anIceRestartGetsTheLinkBack() }

    @MainActor
    func testAFailedLinkCanComeBack() async throws { try await tests.aFailedLinkCanComeBack() }

    @MainActor
    func testALinkThatIsGoneClosesTheConnection() async throws { try await tests.aLinkThatIsGoneClosesTheConnection() }

    @MainActor
    func testRefusesWhatIsOutOfDate() async throws { try await tests.refusesWhatIsOutOfDate() }

    @MainActor
    func testCandidatesOfTwoDescriptionsCanMix() async throws { try await tests.candidatesOfTwoDescriptionsCanMix() }

    @MainActor
    func testAWebPageThatOffersFirstCanRenegotiate() async throws {
        try await inWebPage { try await tests.aWebPageCanRenegotiate(page: $0, isFirst: true) }
    }

    @MainActor
    func testAWebPageThatAnswersFirstCanRenegotiate() async throws {
        try await inWebPage { try await tests.aWebPageCanRenegotiate(page: $0, isFirst: false) }
    }
}
