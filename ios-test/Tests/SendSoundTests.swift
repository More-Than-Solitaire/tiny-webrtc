import LoopbackKit
import XCTest

/// The app's own sound (SendSoundTests.kt), in iOS's real web view. The simulator has to be told before that the app may use the microphone.
final class SendSoundWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSendSoundTests()

    @MainActor
    func testSendsSoundAtAnyRate() async throws {
        try await inWebPage { try await tests.sendsSoundAtAnyRate(page: $0) }
    }

    @MainActor
    func testSendsDialTones() async throws {
        try await inWebPage { try await tests.sendsDialTones(page: $0) }
    }

    @MainActor
    func testSendsDialTonesOfTheRightLength() async throws {
        try await inWebPage { try await tests.sendsDialTonesOfTheRightLength(page: $0) }
    }

    @MainActor
    func testSendsDialTonesAfterAPause() async throws {
        try await inWebPage { try await tests.sendsDialTonesAfterAPause(page: $0) }
    }

    @MainActor
    func testSendsDialTonesBesideSound() async throws {
        try await inWebPage { try await tests.sendsDialTonesBesideSound(page: $0) }
    }

    @MainActor
    func testRefusesDialTonesWithoutAnOutput() async throws {
        try await inWebPage { try await tests.refusesDialTonesWithoutAnOutput(page: $0) }
    }

    @MainActor
    func testWaitsForASoundOutput() async throws {
        try await inWebPage { try await tests.waitsForASoundOutput(page: $0) }
    }

    @MainActor
    func testSendsWithTheCodecItLikes() async throws {
        try await inWebPage { try await tests.sendsWithTheCodecItLikes(page: $0) }
    }

    @MainActor
    func testGoesOnBesideTheMicrophone() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { try await tests.goesOnBesideTheMicrophone(page: $0) }
    }

    @MainActor
    func testGoesOnAfterAnotherIsHeard() async throws {
        try await inWebPage { one in
            try await inWebPage { try await tests.goesOnAfterAnotherIsHeard(page: one, other: $0, microphone: false) }
        }
    }

    @MainActor
    func testGoesOnAfterAnotherIsHeardBesideTheMicrophone() async throws {
        #if !targetEnvironment(simulator)
            throw XCTSkip("It's a real device")
        #endif
        try await inWebPage { one in
            try await inWebPage { try await tests.goesOnAfterAnotherIsHeard(page: one, other: $0, microphone: true) }
        }
    }

    @MainActor
    func testHasBitsForMusic() async throws {
        try await inWebPage { try await tests.hasBitsForMusic(page: $0) }
    }

    @MainActor
    func testRefusesWhatIsNoSound() async throws {
        try await inWebPage { try await tests.refusesWhatIsNoSound(page: $0) }
    }

    @MainActor
    func testEndsWithTheConnection() async throws {
        try await inWebPage { try await tests.endsWithTheConnection(page: $0) }
    }

    @MainActor
    func testEndsBeforeTheLastMessage() async throws {
        try await inWebPage { try await tests.endsBeforeTheLastMessage(page: $0) }
    }

    @MainActor
    func testIsRefusedIfNobodyListens() async throws { try await tests.isRefusedIfNobodyListens() }
}
