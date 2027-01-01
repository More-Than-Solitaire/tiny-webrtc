import LoopbackKit
import XCTest

/// Counts what goes through lines around the moment they end (LineEnds.kt), in iOS's real web view
final class LineEndsTests: XCTestCase {
    private let ends = IosLoopbackKt.iosLineEnds()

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

    @MainActor
    func testV6() async throws {
        try await ends.facts(numbers: "[6, 7]", rounds: 2, seconds: 300)
        try await ends.ending(way: 11, mode: 1, most: 66, seconds: 60)
        try await ends.ending(way: 12, mode: 1, most: 66, seconds: 60)
        try await ends.closingAfterAStop(rounds: 3, seconds: 120)
    }

    // what the app gets of lines around their end
    @MainActor
    func testV7() async throws {
        for way in [Int32(0), 1, 2] {
            try await IosLoopbackKt.iosAroundTheEnd(way: way, isGuarded: false, rounds: 2)
            try await IosLoopbackKt.iosAroundTheEnd(way: way, isGuarded: true, rounds: 4)
        }
    }

    // while another app is on the screen for a while
    @MainActor
    func testV8() async throws {
        try await ends.paced(way: 9, rounds: 16, seconds: 330)
    }
}
