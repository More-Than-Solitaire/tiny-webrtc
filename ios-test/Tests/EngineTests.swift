import LoopbackKit
import XCTest

/// The engine (EngineTests.kt), in iOS's real web view
final class EngineWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosEngineTests()

    @MainActor
    func testChannelsCarryMessages() async throws { try await tests.channelsCarryMessages() }

    @MainActor
    func testStepsAreDoneInTheirOrder() async throws { try await tests.stepsAreDoneInTheirOrder() }

    @MainActor
    func testSoundGoesBothWays() async throws { try await tests.soundGoesBothWays() }

    @MainActor
    func testLeavesOutH265() async throws { try await tests.leavesOutH265() }

    @MainActor
    func testCountsTheFramesOfTheOtherSide() async throws { try await tests.countsTheFramesOfTheOtherSide() }

    @MainActor
    func testATrackThatIsTurnedOffIsBlack() async throws { try await tests.aTrackThatIsTurnedOffIsBlack() }

    @MainActor
    func testSoundIsGivenAsSamples() async throws { try await tests.soundIsGivenAsSamples() }

    @MainActor
    func testTheMicrophonesSoundCanBeChanged() async throws { try await tests.theMicrophonesSoundCanBeChanged() }

    @MainActor
    func testRefusesPictures() async throws {
        let refuses = try await tests.refusesPictures()
        XCTAssertTrue(refuses.boolValue)
    }
}
