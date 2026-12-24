import LoopbackKit
import XCTest

/// The microphone (SendAudioTests.kt), in iOS's real web view. The simulator has to be told before that the app may use it, as in ci.yml.
final class SendAudioWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendAudioTests()

    @MainActor
    func testOpensTheMicrophone() async throws { try await tests.opensTheMicrophone() }

    @MainActor
    func testIsRefusedIfNobodyListens() async throws { try await tests.isRefusedIfNobodyListens() }

    @MainActor
    func testStopsIfNobodyListens() async throws {
        try skipOnADevice()
        try await tests.stopsIfNobodyListens()
    }

    @MainActor
    func testSendsTheMicrophone() async throws {
        try skipOnADevice()
        try await inWebPage { try await tests.sendsTheMicrophone(page: $0) }
    }

    @MainActor
    func testIsHeardInALineOfItsOwn() async throws {
        try skipOnADevice()
        try await inWebPage { try await tests.isHeardInALineOfItsOwn(page: $0) }
    }

    @MainActor
    func testKeepsTheAddressWithOnlyTurnServers() async throws {
        try skipOnADevice()
        try await inWebPage { try await tests.keepsTheAddressWithOnlyTurnServers(page: $0) }
    }

    /// Skips the test on a real iPhone, as there can be people around it
    private func skipOnADevice() throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
    }
}
