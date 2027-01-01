import LoopbackKit
import XCTest

/// Counts what goes through lines around the moment they end (LineEnds.kt), in iOS's real web view
final class LineEndsTests: XCTestCase {
    private let ends = IosLoopbackKt.iosLineEnds()

    @MainActor
    func testS0() async throws {
        try await ends.states(long: 120, seconds: 600)
    }

    @MainActor
    func testP2() async throws {
        try await ends.perceiving(jobs: "[[false, 7], [false, 3], [true, 3], [true, 5], [true, 6]]", rounds: 5, seconds: 420)
    }

    @MainActor
    func testC1() async throws {
        try await ends.closing(mode: 1, most: 378, seconds: 200)
        try await ends.closing(mode: 1, most: 378, seconds: 200)
        try await ends.closing(mode: 1, most: 378, seconds: 200)
        try await ends.closing(mode: 1, most: 378, seconds: 200)
    }

    @MainActor
    func testC2() async throws {
        try await ends.closing(mode: 2, most: 378, seconds: 200)
        try await ends.closing(mode: 2, most: 378, seconds: 200)
        try await ends.closing(mode: 2, most: 378, seconds: 200)
        try await ends.closing(mode: 2, most: 378, seconds: 200)
    }

    @MainActor
    func testN0() async throws {
        try await ends.endingSoon(way: 0, mode: 1, most: 210, seconds: 200)
        try await ends.endingSoon(way: 0, mode: 2, most: 210, seconds: 200)
    }

    @MainActor
    func testN1() async throws {
        try await ends.endingSoon(way: 1, mode: 1, most: 210, seconds: 200)
        try await ends.endingSoon(way: 1, mode: 2, most: 210, seconds: 200)
    }

    @MainActor
    func testN3() async throws {
        try await ends.endingSoon(way: 3, mode: 1, most: 210, seconds: 200)
        try await ends.endingSoon(way: 3, mode: 2, most: 210, seconds: 200)
    }

    @MainActor
    func testN4() async throws {
        try await ends.endingSoon(way: 4, mode: 1, most: 210, seconds: 200)
        try await ends.endingSoon(way: 4, mode: 2, most: 210, seconds: 200)
    }
}
