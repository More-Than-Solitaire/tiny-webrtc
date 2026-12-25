import LoopbackKit
import XCTest

/// WebRTC's and WPT's cases of audio and video (UpstreamMediaTests.kt), in iOS's real web view
final class UpstreamMediaWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamMediaTests()

    @MainActor
    func testTheChannelsLineCanEnd() async throws {
        try await inWebPage { try await upstream.theChannelsLineCanEnd(page: $0) }
    }

    @MainActor
    func testACallGoesBothWays() async throws {
        try await inWebPage { try await upstream.aCallGoesBothWays(page: $0) }
    }

    @MainActor
    func testMediaGoesOneWay() async throws {
        try await inWebPage { try await upstream.mediaGoesOneWay(page: $0) }
    }

    @MainActor
    func testAnAnswerTurnsDownMedia() async throws {
        try await inWebPage { try await upstream.anAnswerTurnsDownMedia(page: $0) }
    }

    @MainActor
    func testTurnsDownWhatTheAppDoesNotWant() async throws {
        try await inWebPage { try await upstream.turnsDownWhatTheAppDoesNotWant(page: $0) }
    }

    @MainActor
    func testMediaEndsAndComesBack() async throws {
        try await inWebPage { try await upstream.mediaEndsAndComesBack(page: $0) }
    }

    @MainActor
    func testMediaJoinsAConnectionWithChannelsOnly() async throws {
        try await inWebPage { try await upstream.mediaJoinsAConnectionWithChannelsOnly(page: $0) }
    }

    @MainActor
    func testOffersTurnMediaAround() async throws {
        try await inWebPage { try await upstream.offersTurnMediaAround(page: $0) }
    }

    @MainActor
    func testAnswersHaveWhatBothWant() async throws {
        try await inWebPage { try await upstream.answersHaveWhatBothWant(page: $0) }
    }

    @MainActor
    func testOffersCanLeaveOutWhoseItIs() async throws {
        try await inWebPage { try await upstream.offersCanLeaveOutWhoseItIs(page: $0) }
    }

    @MainActor
    func testLinesCanHaveNoNames() async throws {
        try await inWebPage { try await upstream.linesCanHaveNoNames(page: $0) }
    }

    @MainActor
    func testTwoVideosAreToldApart() async throws {
        try await inWebPage { try await upstream.twoVideosAreToldApart(page: $0) }
    }

    @MainActor
    func testTheFirstLineCanEnd() async throws {
        try await inWebPage { try await upstream.theFirstLineCanEnd(page: $0) }
    }

    @MainActor
    func testTheOnlyLineCanEnd() async throws {
        try await inWebPage { try await upstream.theOnlyLineCanEnd(page: $0) }
    }

    @MainActor
    func testMediaFlowsThroughIceRestarts() async throws {
        try await inWebPage { try await upstream.mediaFlowsThroughIceRestarts(page: $0) }
    }

    @MainActor
    func testMediaFlowsWhenBothOfferAtOnce() async throws {
        try await inWebPage { try await upstream.mediaFlowsWhenBothOfferAtOnce(page: $0) }
    }

    @MainActor
    func testMediaJoinsWhileThisSideOffers() async throws {
        try await inWebPage { try await upstream.mediaJoinsWhileThisSideOffers(page: $0) }
    }

    @MainActor
    func testTurnedPicturesArriveTurned() async throws {
        try await inWebPage { try await upstream.turnedPicturesArriveTurned(page: $0) }
    }

    @MainActor
    func testClosesWhileFramesCome() async throws {
        try await inWebPage { try await upstream.closesWhileFramesCome(page: $0) }
    }

    @MainActor
    func testAServerMayWantSeveralSizes() async throws {
        try await inWebPage { try await upstream.aServerMayWantSeveralSizes(page: $0) }
    }

    @MainActor
    func testLinesCanComeLittleByLittle() async throws {
        try await inWebPage { try await upstream.linesCanComeLittleByLittle(page: $0) }
    }
}
