import LoopbackKit
import XCTest

/// Audio (AudioTests.kt), in iOS's real web view
final class AudioWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosAudioTests()

    @MainActor
    func testPlaysWhatAPageAnswersWith() async throws {
        try await inWebPage { try await tests.playsWhatAPageAnswersWith(page: $0) }
    }

    @MainActor
    func testPlaysWhatAPageOffers() async throws {
        try await inWebPage { try await tests.playsWhatAPageOffers(page: $0) }
    }

    @MainActor
    func testCanBeMuted() async throws {
        try await inWebPage { try await tests.canBeMuted(page: $0) }
    }

    @MainActor
    func testTurnsDownAudioNobodyWants() async throws {
        try await inWebPage { try await tests.turnsDownAudioNobodyWants(page: $0) }
    }

    @MainActor
    func testBothSidesCanListen() async throws { try await tests.bothSidesCanListen() }
}
