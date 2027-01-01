import LoopbackKit
import XCTest

/// Counts what goes through lines around the moment they end (LineEnds.kt), in iOS's real web view
final class LineEndsTests: XCTestCase {
    private let ends = IosLoopbackKt.iosLineEnds()

    @MainActor
    func testG1() async throws {
        try await ends.facts(numbers: "[1, 2]", rounds: 6, seconds: 400)
    }

    @MainActor
    func testG2() async throws {
        try await ends.facts(numbers: "[3, 4, 5]", rounds: 6, seconds: 400)
    }

    @MainActor
    func testG3() async throws {
        try await ends.ending(way: 8, mode: 1, most: 66, seconds: 70)
        try await ends.ending(way: 9, mode: 1, most: 111, seconds: 110)
        try await ends.ending(way: 9, mode: 2, most: 111, seconds: 110)
        try await ends.endingSoon(way: 9, mode: 1, most: 66, seconds: 60)
    }

    @MainActor
    func testG4() async throws {
        try await ends.ending(way: 0, mode: 1, most: 111, seconds: 90)
        try await ends.ending(way: 0, mode: 2, most: 111, seconds: 90)
        try await ends.ending(way: 3, mode: 1, most: 111, seconds: 90)
        try await ends.ending(way: 4, mode: 1, most: 111, seconds: 90)
    }

    @MainActor
    func testG5() async throws {
        try await ends.closing(mode: 1, most: 378, seconds: 200)
        try await ends.closing(mode: 2, most: 378, seconds: 200)
    }

    // while another app is on the screen
    @MainActor
    func testG6() async throws {
        try await ends.paced(way: 9, rounds: 8, seconds: 300)
    }

    @MainActor
    func testG7() async throws {
        try await IosLoopbackKt.iosAroundTheEnd(way: 0, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 0, isGuarded: true, rounds: 8)
    }

    @MainActor
    func testG8() async throws {
        try await IosLoopbackKt.iosAroundTheEnd(way: 1, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 2, isGuarded: false, rounds: 3)
        try await IosLoopbackKt.iosAroundTheEnd(way: 1, isGuarded: true, rounds: 10)
        try await IosLoopbackKt.iosAroundTheEnd(way: 2, isGuarded: true, rounds: 10)
    }
}
