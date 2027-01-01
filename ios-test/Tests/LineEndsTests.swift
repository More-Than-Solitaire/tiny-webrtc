import LoopbackKit
import XCTest

/// Counts what goes through lines around the moment they end (LineEnds.kt), in iOS's real web view
final class LineEndsTests: XCTestCase {
    private let ends = IosLoopbackKt.iosLineEnds()

    @MainActor
    func testE0() async throws {
        try await ends.ending(way: 0, mode: 1, most: 105, seconds: 150)
        try await ends.ending(way: 0, mode: 1, most: 105, seconds: 150)
        try await ends.ending(way: 0, mode: 2, most: 105, seconds: 150)
    }

    @MainActor
    func testE1() async throws {
        try await ends.ending(way: 1, mode: 1, most: 300, seconds: 200)
        try await ends.ending(way: 1, mode: 1, most: 300, seconds: 200)
        try await ends.ending(way: 1, mode: 2, most: 300, seconds: 200)
        try await ends.ending(way: 1, mode: 2, most: 300, seconds: 200)
    }

    @MainActor
    func testE2() async throws {
        try await ends.ending(way: 2, mode: 1, most: 105, seconds: 150)
        try await ends.ending(way: 2, mode: 1, most: 105, seconds: 150)
    }

    @MainActor
    func testE3() async throws {
        try await ends.ending(way: 3, mode: 1, most: 105, seconds: 180)
        try await ends.ending(way: 3, mode: 1, most: 105, seconds: 180)
        try await ends.ending(way: 3, mode: 2, most: 105, seconds: 180)
        try await ends.ending(way: 3, mode: 0, most: 60, seconds: 120)
    }

    @MainActor
    func testE4() async throws {
        try await ends.ending(way: 4, mode: 1, most: 105, seconds: 180)
        try await ends.ending(way: 4, mode: 1, most: 105, seconds: 180)
        try await ends.ending(way: 4, mode: 2, most: 105, seconds: 180)
        try await ends.ending(way: 4, mode: 0, most: 60, seconds: 120)
    }

    @MainActor
    func testE5() async throws {
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 1, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
        try await ends.ending(way: 5, mode: 2, most: 0, seconds: 30)
    }

    @MainActor
    func testL0() async throws {
        try await ends.leaving(mode: 1, most: 105, seconds: 200)
        try await ends.leaving(mode: 1, most: 105, seconds: 200)
        try await ends.leaving(mode: 0, most: 60, seconds: 120)
    }

    @MainActor
    func testR0() async throws {
        try await ends.receiving(moment: 0, rounds: 3, seconds: 240)
    }

    @MainActor
    func testR1() async throws {
        try await ends.receiving(moment: 1, rounds: 3, seconds: 240)
    }

    @MainActor
    func testR2() async throws {
        try await ends.receiving(moment: 2, rounds: 3, seconds: 240)
    }

    @MainActor
    func testR4() async throws {
        try await ends.receiving(moment: 4, rounds: 3, seconds: 240)
    }

    @MainActor
    func testR7() async throws {
        try await ends.receiving(moment: 7, rounds: 3, seconds: 240)
    }

    @MainActor
    func testP0() async throws {
        try await ends.perceiving(jobs: "[[false, 7], [true, 7], [false, 4], [true, 4]]", rounds: 4, seconds: 300)
    }

    @MainActor
    func testP1() async throws {
        try await ends.perceiving(jobs: "[[false, 2], [true, 2], [false, 0], [true, 0]]", rounds: 3, seconds: 260)
    }
}
