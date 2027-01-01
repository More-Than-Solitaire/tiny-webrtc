import LoopbackKit
import XCTest

/// The engine (EngineTests.kt), in iOS's real web view
final class EngineWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosEngineTests()

    @MainActor
    func testChannelsCarryMessages() async throws { try await tests.channelsCarryMessages() }

    // iOS before 16.4 would tear larger ones, and the simulator is a later one
    @MainActor
    func testStatesTheLargestMessageItTakes() async throws { try await tests.statesTheLargestMessageItTakes(tears: false, sendsMore: true) }

    @MainActor
    func testStepsAreDoneInTheirOrder() async throws { try await tests.stepsAreDoneInTheirOrder() }

    @MainActor
    func testSoundGoesBothWays() async throws { try await tests.soundGoesBothWays() }

    @MainActor
    func testOfferedLinesHaveStreams() async throws { try await tests.offeredLinesHaveStreams() }

    @MainActor
    func testLeavesOutH265() async throws { try await tests.leavesOutH265() }

    @MainActor
    func testCountsTheFramesOfTheOtherSide() async throws { try await tests.countsTheFramesOfTheOtherSide() }

    @MainActor
    func testTheFirstLineCanEnd() async throws { try await tests.theFirstLineCanEnd() }

    @MainActor
    func testALineCanEndBeforeTheAnswer() async throws { try await tests.aLineCanEndBeforeTheAnswer() }

    @MainActor
    func testTellsWhatArrivesAgain() async throws { try await tests.tellsWhatArrivesAgain() }

    @MainActor
    func testATrackThatIsTurnedOffIsBlack() async throws { try await tests.aTrackThatIsTurnedOffIsBlack() }

    @MainActor
    func testSoundIsGivenAsSamples() async throws { try await tests.soundIsGivenAsSamples() }

    @MainActor
    func testTheMicrophonesSoundCanBeChanged() async throws { try await tests.theMicrophonesSoundCanBeChanged() }
}
