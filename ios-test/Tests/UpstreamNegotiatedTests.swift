import LoopbackKit
import XCTest

/// The browsers' own tests of channels with an agreed id (UpstreamNegotiatedTests.kt), in iOS's real web view
final class UpstreamNegotiatedWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamNegotiatedTests()

    @MainActor
    func testSendsDifferentTypesInOrder() async throws { try await upstream.sendsDifferentTypesInOrder() }

    @MainActor
    func testSmallMessagesStayApartFromALargeOne() async throws { try await upstream.smallMessagesStayApartFromALargeOne() }

    @MainActor
    func testClosingAChannelClosesItOnTheOtherSide() async throws { try await upstream.closingAChannelClosesItOnTheOtherSide() }

    @MainActor
    func testChannelsEchoAndClose() async throws { try await upstream.channelsEchoAndClose() }

    @MainActor
    func testClosingTheConnectionClosesManyChannels() async throws { try await upstream.closingTheConnectionClosesManyChannels() }

    @MainActor
    func testAnnouncedChannelsGetOtherIds() async throws { try await upstream.announcedChannelsGetOtherIds() }

    @MainActor
    func testTakesUnusualChannels() async throws { try await upstream.takesUnusualChannels() }

    @MainActor
    func testTheHighestIdWorksOrFails() async throws { try await upstream.theHighestIdWorksOrFails() }

    @MainActor
    func testIsNeverAnnounced() async throws { try await upstream.isNeverAnnounced() }
}
