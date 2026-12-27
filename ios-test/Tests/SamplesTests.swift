import LoopbackKit
import XCTest

/// The sound of a connection as samples (SamplesTests.kt), in iOS's real web view. The simulator has to be told before that the app may use the microphone.
final class SamplesWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSamplesTests()

    @MainActor
    func testGivesWhatTheOtherSideSends() async throws { try await tests.givesWhatTheOtherSideSends() }

    @MainActor
    func testGivesThemInTime() async throws { try await tests.givesThemInTime() }

    @MainActor
    func testWaitsForASoundOutput() async throws {
        try await inWebPage { try await tests.waitsForASoundOutput(page: $0) }
    }

    @MainActor
    func testEndsWithTheConnection() async throws { try await tests.endsWithTheConnection() }

    @MainActor
    func testHasToBeAskedFor() async throws { try await tests.hasToBeAskedFor() }

    @MainActor
    func testGivesTheMicrophone() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await tests.givesTheMicrophone()
    }
}
