import LoopbackKit
import XCTest

/// Audio (ReceiveAudioTests.kt), in iOS's real web view
final class ReceiveAudioWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosReceiveAudioTests()

    @MainActor
    func testPlaysWhatAPageAnswersWith() async throws {
        try await inWebPage { try await tests.playsWhatAPageAnswersWith(page: $0) }
    }

    @MainActor
    func testPlaysWhatAPageOffers() async throws {
        try await inWebPage { try await tests.playsWhatAPageOffers(page: $0) }
    }

    @MainActor
    func testPlaysAsLoudAsTheAppSays() async throws {
        try await inWebPage { try await tests.playsAsLoudAsTheAppSays(page: $0, onlyMutes: true) }
    }

    @MainActor
    func testTurnsDownAudioNobodyWants() async throws {
        try await inWebPage { try await tests.turnsDownAudioNobodyWants(page: $0) }
    }

    @MainActor
    func testGoesOnOnceTheLastIsThrough() async throws {
        try await inWebPage { one in
            try await inWebPage { two in
                try await inWebPage { three in
                    try await inWebPage { try await tests.goesOnOnceTheLastIsThrough(pages: [one, two, three, $0]) }
                }
            }
        }
    }

    @MainActor
    func testBothSidesCanListen() async throws { try await tests.bothSidesCanListen() }
}
