import LoopbackKit
import XCTest

/// Channels whose ids both sides agreed on (NegotiatedTests.kt), in iOS's real web view
final class NegotiatedWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosNegotiatedTests()

    @MainActor
    func testNothingIsSentTooEarly() async throws { try await tests.nothingIsSentTooEarly() }

    @MainActor
    func testRefusesAnOfferWithOtherIds() async throws { try await tests.refusesAnOfferWithOtherIds() }

    @MainActor
    func testClosingBeforeConnectingReachesTheOtherSide() async throws { try await tests.closingBeforeConnectingReachesTheOtherSide() }

    @MainActor
    func testAWebPageCanAgree() async throws { try await inWebPage { try await tests.aWebPageCanAgree(page: $0) } }
}
