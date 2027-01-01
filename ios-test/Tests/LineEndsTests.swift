import LoopbackKit
import XCTest

/// Counts what goes through lines around the moment they end (LineEnds.kt), in iOS's real web view
final class LineEndsTests: XCTestCase {
    private let ends = IosLoopbackKt.iosLineEnds()

    @MainActor
    func testA0() async throws {
        try await ends.sending(way: 0, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 0, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA1() async throws {
        try await ends.sending(way: 1, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 1, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA2() async throws {
        try await ends.sending(way: 2, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 2, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA3() async throws {
        try await ends.sending(way: 3, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 3, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA4() async throws {
        try await ends.sending(way: 4, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 4, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA5() async throws {
        try await ends.sending(way: 5, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 5, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testA6() async throws {
        try await ends.sending(way: 6, isHeld: true, most: 200, seconds: 420)
        try await ends.sending(way: 6, isHeld: false, most: 200, seconds: 300)
    }

    @MainActor
    func testB0() async throws { try await ends.receiving(moment: 0, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC0() async throws { try await ends.receiving(moment: 0, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB1() async throws { try await ends.receiving(moment: 1, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC1() async throws { try await ends.receiving(moment: 1, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB2() async throws { try await ends.receiving(moment: 2, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC2() async throws { try await ends.receiving(moment: 2, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB3() async throws { try await ends.receiving(moment: 3, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC3() async throws { try await ends.receiving(moment: 3, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB4() async throws { try await ends.receiving(moment: 4, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC4() async throws { try await ends.receiving(moment: 4, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB5() async throws { try await ends.receiving(moment: 5, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC5() async throws { try await ends.receiving(moment: 5, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB6() async throws { try await ends.receiving(moment: 6, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC6() async throws { try await ends.receiving(moment: 6, rounds: 6, isAlsoAlone: false, seconds: 240) }

    @MainActor
    func testB7() async throws { try await ends.receiving(moment: 7, rounds: 6, isAlsoAlone: true, seconds: 330) }

    @MainActor
    func testC7() async throws { try await ends.receiving(moment: 7, rounds: 6, isAlsoAlone: false, seconds: 240) }
}
