import LoopbackKit
import XCTest

/// The browsers' own tests of new offers and ICE restarts (UpstreamRenegotiationTests.kt), in iOS's real web view
final class UpstreamRenegotiationWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamRenegotiationTests()

    @MainActor
    func testAClosedConnectionDoesNotRestart() async throws { try await upstream.aClosedConnectionDoesNotRestart() }

    @MainActor
    func testNothingRestartsBeforeTheFirstOffer() async throws { try await upstream.nothingRestartsBeforeTheFirstOffer() }

    @MainActor
    func testARestartMakesFreshUfrags() async throws { try await upstream.aRestartMakesFreshUfrags() }

    @MainActor
    func testARestartWaitsForTheAnswer() async throws { try await upstream.aRestartWaitsForTheAnswer() }

    @MainActor
    func testARestartSurvivesTheOtherSidesOffer() async throws { try await upstream.aRestartSurvivesTheOtherSidesOffer() }

    @MainActor
    func testTheOtherSidesRestartIsEnough() async throws { try await upstream.theOtherSidesRestartIsEnough() }

    @MainActor
    func testOffersMadeAtOnce() async throws { try await upstream.offersMadeAtOnce() }

    @MainActor
    func testAChannelIsUsableAfterARestart() async throws { try await upstream.aChannelIsUsableAfterARestart() }

    @MainActor
    func testAChannelIsUsableAtEachStep() async throws { try await upstream.aChannelIsUsableAtEachStep() }

    @MainActor
    func testDataSentInAnOutageArrives() async throws { try await upstream.dataSentInAnOutageArrives() }
}
