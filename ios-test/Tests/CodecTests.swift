import LoopbackKit
import XCTest

/// Codecs and limits (CodecTests.kt), in iOS's real web view
final class CodecWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosCodecTests()

    @MainActor
    func testSendsWithWhatEachSideLikes() async throws {
        try await inWebPage { try await tests.sendsWithWhatEachSideLikes(page: $0) }
    }

    @MainActor
    func testGoesOnWithoutACodecThereIsnt() async throws {
        try await inWebPage { try await tests.goesOnWithoutACodecThereIsnt(page: $0) }
    }

    @MainActor
    func testShowsPicturesThoughTheEncoderGivesNone() async throws {
        try await inWebPage { try await tests.showsPicturesThoughTheEncoderGivesNone(page: $0) }
    }

    @MainActor
    func testGivesAnotherAppTheLargestOfSeveralSizes() async throws {
        try await inWebPage { try await tests.givesAnotherAppTheLargestOfSeveralSizes(page: $0) }
    }

    @MainActor
    func testKeepsToTheLimits() async throws {
        try await inWebPage { try await tests.keepsToTheLimits(page: $0) }
    }
}
