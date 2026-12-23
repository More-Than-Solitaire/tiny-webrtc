import LoopbackKit
import XCTest

/// The browsers' and WebRTC's own tests of several channels (UpstreamChannelTests.kt), in iOS's real web view
final class UpstreamChannelWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamChannelTests()

    @MainActor
    func testAnIncomingChannelCanSendAtOnce() async throws { try await upstream.anIncomingChannelCanSendAtOnce() }

    @MainActor
    func testAnIncomingChannelCanSendAndClose() async throws { try await upstream.anIncomingChannelCanSendAndClose() }

    @MainActor
    func testTheOtherSideGetsTheConfiguration() async throws { try await upstream.theOtherSideGetsTheConfiguration() }

    @MainActor
    func testChannelsCanHaveTheSameLabel() async throws { try await upstream.channelsCanHaveTheSameLabel() }

    @MainActor
    func testAClosedConnectionGivesClosedChannels() async throws { try await upstream.aClosedConnectionGivesClosedChannels() }

    @MainActor
    func testClosingAChannelClosesItOnTheOtherSide() async throws { try await upstream.closingAChannelClosesItOnTheOtherSide() }

    @MainActor
    func testChannelsOpenEchoAndCloseRepeatedly() async throws { try await upstream.channelsOpenEchoAndCloseRepeatedly() }

    @MainActor
    func testClosingTheConnectionClosesManyChannels() async throws { try await upstream.closingTheConnectionClosesManyChannels() }

    @MainActor
    func testChannelsOfBothSidesStayApart() async throws { try await upstream.channelsOfBothSidesStayApart() }

    @MainActor
    func testManyChannelsOpenAndCloseFromBothSides() async throws { try await upstream.manyChannelsOpenAndCloseFromBothSides() }
}
