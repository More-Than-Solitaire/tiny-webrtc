import LoopbackKit
import XCTest

/// The browsers' and WebRTC's own tests (UpstreamTests.kt), in iOS's real web view
final class UpstreamWebRtcTests: XCTestCase {
    private let upstream = IosLoopbackKt.iosUpstreamTests()

    @MainActor
    func testSendsDifferentTypesInOrder() async throws { try await upstream.sendsDifferentTypesInOrder() }

    @MainActor
    func testSendsAsSoonAsItOpens() async throws { try await upstream.sendsAsSoonAsItOpens() }

    @MainActor
    func testDeliversAFullBufferOfTextOnClose() async throws { try await upstream.deliversAFullBufferOfTextOnClose() }

    @MainActor
    func testDeliversAFullBufferOfBytesOnClose() async throws { try await upstream.deliversAFullBufferOfBytesOnClose() }

    @MainActor
    func testOpensAndClosesRepeatedly() async throws { try await upstream.opensAndClosesRepeatedly() }

    @MainActor
    func testTheAnsweringSideCanClose() async throws { try await upstream.theAnsweringSideCanClose() }

    @MainActor
    func testSendsVariousSizes() async throws { try await upstream.sendsVariousSizes() }

    @MainActor
    func testFollowsTheOtherSidesMaximum() async throws { try await upstream.followsTheOtherSidesMaximum() }

    @MainActor
    func testSendsUnordered() async throws { try await upstream.sendsUnordered() }

    @MainActor
    func testTakesUnusualChannels() async throws { try await upstream.takesUnusualChannels() }
}
