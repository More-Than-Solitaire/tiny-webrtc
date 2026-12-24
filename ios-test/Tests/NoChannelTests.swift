import LoopbackKit
import XCTest

/// Audio without a data channel (NoChannelTests.kt), in iOS's real web view
final class NoChannelWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosNoChannelTests()

    @MainActor
    func testOpensWithAnOfferWithoutChannels() async throws {
        try await inWebPage { try await tests.opensWithAnOfferWithoutChannels(page: $0) }
    }

    @MainActor
    func testOpensWithAnAnswerWithoutChannels() async throws {
        try await inWebPage { try await tests.opensWithAnAnswerWithoutChannels(page: $0) }
    }

    @MainActor
    func testEndsIfChannelsAreAllItHas() async throws {
        try await inWebPage { try await tests.endsIfChannelsAreAllItHas(page: $0) }
    }

    @MainActor
    func testEndsIfEverythingIsTurnedDown() async throws {
        try await inWebPage { try await tests.endsIfEverythingIsTurnedDown(page: $0) }
    }

    @MainActor
    func testNobodyNeedsAChannel() async throws { try await tests.nobodyNeedsAChannel() }

    @MainActor
    func testAChannelDoesntDecideForWhoNeedsNone() async throws { try await tests.aChannelDoesntDecideForWhoNeedsNone() }
}
