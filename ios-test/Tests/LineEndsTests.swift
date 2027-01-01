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

    // the same few rows for each version of iOS
    @MainActor
    func testV0() async throws {
        try await ends.ending(way: 0, mode: 1, most: 111, seconds: 90)
        try await ends.ending(way: 0, mode: 2, most: 111, seconds: 90)
        try await ends.ending(way: 3, mode: 0, most: 66, seconds: 60)
    }

    @MainActor
    func testV1() async throws {
        try await ends.ending(way: 1, mode: 1, most: 306, seconds: 120)
        try await ends.ending(way: 1, mode: 2, most: 306, seconds: 120)
    }

    @MainActor
    func testV3() async throws {
        try await ends.ending(way: 3, mode: 1, most: 111, seconds: 90)
        try await ends.ending(way: 4, mode: 1, most: 111, seconds: 90)
    }

    @MainActor
    func testV5() async throws {
        try await ends.endingSoon(way: 0, mode: 1, most: 111, seconds: 60)
        try await ends.endingSoon(way: 0, mode: 2, most: 111, seconds: 60)
    }

    // the other ways a description can end a line, and what the app gets around that
    @MainActor
    func testF1() async throws {
        try await ends.ending(way: 6, mode: 1, most: 66, seconds: 70)
        try await ends.ending(way: 7, mode: 1, most: 66, seconds: 70)
        try await ends.ending(way: 6, mode: 3, most: 66, seconds: 70)
        try await ends.ending(way: 7, mode: 3, most: 66, seconds: 70)
    }

    @MainActor
    func testF2() async throws {
        try await ends.ending(way: 8, mode: 1, most: 111, seconds: 110)
        try await ends.ending(way: 8, mode: 2, most: 111, seconds: 110)
    }

    @MainActor
    func testF3() async throws {
        try await ends.endingSoon(way: 6, mode: 3, most: 66, seconds: 60)
        try await ends.endingSoon(way: 8, mode: 1, most: 66, seconds: 60)
        try await ends.endingSoon(way: 8, mode: 2, most: 66, seconds: 60)
    }

    @MainActor
    func testF4() async throws {
        try await ends.halfway(rounds: 6)
    }

    @MainActor
    func testF5() async throws {
        try await IosLoopbackKt.iosAroundTheEnd(way: 0, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 0, isGuarded: true, rounds: 8)
    }

    @MainActor
    func testF6() async throws {
        try await IosLoopbackKt.iosAroundTheEnd(way: 1, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 2, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 1, isGuarded: true, rounds: 10)
        try await IosLoopbackKt.iosAroundTheEnd(way: 2, isGuarded: true, rounds: 10)
    }
}
