import LoopbackKit
import XCTest

/// The engine's cameras (EngineCamera.kt), in iOS's real web view. A simulator has WebKit's made-up ones.
@MainActor
final class EngineCameraTests: XCTestCase {
    private let camera = EngineCamera()

    func testIsSentWithinItsLimits() async throws { try await camera.isSentWithinItsLimits() }

    func testEndsWithTheSecondOne() async throws { try await camera.endsWithTheSecondOne() }

    func testIsTheOneOfThatName() async throws { try await camera.isTheOneOfThatName() }

    func testPausesAndGoesOn() async throws { try await camera.pausesAndGoesOn() }
}
