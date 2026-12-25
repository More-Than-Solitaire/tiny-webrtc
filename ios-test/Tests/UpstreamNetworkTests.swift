import LoopbackKit
import XCTest

/// WebRTC's and the browsers' own tests of networks that lose, delay or cut off packets (UpstreamNetworkTests.kt), in iOS's real web view
final class UpstreamNetworkWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamNetworkTests()

    @MainActor
    func testDataSentInAShortOutageArrives() async throws { try await upstream.dataSentInAShortOutageArrives() }

    @MainActor
    func testWhatIsSentInAnOutageFollowsItsChannel() async throws { try await upstream.whatIsSentInAnOutageFollowsItsChannel() }

    @MainActor
    func testSmallPacketsAreEnough() async throws { try await upstream.smallPacketsAreEnough() }

    @MainActor
    func testTooSmallPacketsLoseNothing() async throws { try await upstream.tooSmallPacketsLoseNothing() }

    @MainActor
    func testChannelsOpenAndCloseOnASlowNetwork() async throws { try await upstream.channelsOpenAndCloseOnASlowNetwork() }

    @MainActor
    func testNothingIsSentAfterClosing() async throws { try await upstream.nothingIsSentAfterClosing() }

    @MainActor
    func testALinkThatNeverComesUpFails() async throws { try await upstream.aLinkThatNeverComesUpFails() }

    @MainActor
    func testTheOfferingSideCanBeTheClient() async throws { try await upstream.theOfferingSideCanBeTheClient() }

    @MainActor
    func testAWrongFingerprintNeverConnects() async throws { try await upstream.aWrongFingerprintNeverConnects() }

    @MainActor
    func testTooManyChannelsSaySo() async throws { try await upstream.tooManyChannelsSaySo() }
}
