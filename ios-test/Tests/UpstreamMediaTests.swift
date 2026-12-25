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
    func testAnAnswerTurnsDownMedia() async throws {
        try await inWebPage { try await upstream.anAnswerTurnsDownMedia(page: $0) }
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
    func testMediaFlowsWhenBothOfferAtOnce() async throws {
        try await inWebPage { try await upstream.mediaFlowsWhenBothOfferAtOnce(page: $0) }
    }

    @MainActor
    func testMediaJoinsWhileThisSideOffers() async throws {
        try await inWebPage { try await upstream.mediaJoinsWhileThisSideOffers(page: $0) }
    }

    @MainActor
    func testClosesWhileFramesCome() async throws {
        try await inWebPage { try await upstream.closesWhileFramesCome(page: $0) }
    }
}
