import LoopbackKit
import XCTest

/// Encrypted audio and video (EncryptionTests.kt), in iOS's real web view, which has nothing of its own that keeps a frame from going out as it is
final class EncryptionWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosEncryptionTests()

    @MainActor
    func testSendsNothingThatIsNotEncrypted() async throws { try await tests.sendsNothingThatIsNotEncrypted() }

    @MainActor
    func testSendsNothingPlainWhileLinesMove() async throws { try await tests.sendsNothingPlainWhileLinesMove() }

    @MainActor
    func testSendsNothingPlainWhileLinesMoveUnderIt() async throws { try await tests.sendsNothingPlainWhileLinesMoveUnderIt() }

    @MainActor
    func testDecodesNothingPlainWhileLinesMove() async throws { try await tests.decodesNothingPlainWhileLinesMove() }

    @MainActor
    func testSendsNothingPlainWhileTheWorkerIsBusy() async throws { try await tests.sendsNothingPlainWhileTheWorkerIsBusy() }

    @MainActor
    func testWithoutWaitingOnlyTheWebViewHelps() async throws { try await tests.withoutWaitingOnlyTheWebViewHelps(isStrict: false) }

    @MainActor
    func testIsNotFooledByAnotherCodecsNumber() async throws { print(try await tests.isNotFooledByAnotherCodecsNumber()) }

    @MainActor
    func testDecodesNothingPlainFromSourcesAnOfferDoesNotName() async throws { try await tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered: true, isSilentFirst: false, isStrict: false) }

    @MainActor
    func testDecodesNothingPlainFromSourcesOfASilentLine() async throws {
        try await tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered: true, isSilentFirst: true, isStrict: false)
    }

    @MainActor
    func testDecodesNothingPlainFromSourcesAnAnswerDoesNotName() async throws { try await tests.decodesNothingPlainFromSourcesNobodyNamed(isOffered: false, isSilentFirst: false, isStrict: false) }

    @MainActor
    func testDecodesNothingPlainOfLinesTakenUpAgain() async throws { try await tests.decodesNothingPlainOfLinesTakenUpAgain(isStrict: false) }

    @MainActor
    func testPlaysNothingPlainBesideWhatIsEncrypted() async throws { try await tests.playsNothingPlainBesideWhatIsEncrypted() }

    @MainActor
    func testRefusesLinesThatSeemToBeOthers() async throws { try await tests.refusesLinesThatSeemToBeOthers() }

    @MainActor
    func testAServerHearsWhatIsNotEncrypted() async throws { try await tests.aServerHearsWhatIsNotEncrypted() }

    @MainActor
    func testWithoutTheGuardEverythingIsHeard() async throws { try await tests.withoutTheGuardOnlyTheWebViewHelps(isStrict: false) }

    @MainActor
    func testWaitsForTheKey() async throws { try await tests.waitsForTheKey() }

    @MainActor
    func testPlaysOnlyWhatIsEncrypted() async throws { try await tests.playsOnlyWhatIsEncrypted() }

    @MainActor
    func testUnderstandsItselfWithEveryCodec() async throws {
        let tried = try await tests.understandsItselfWithEveryCodec(names: ["VP8", "VP9", "H264"])
        XCTAssertEqual(tried, ["VP8", "VP9", "H264"])
    }

    @MainActor
    func testIsRefusedToApps() async throws { try await IosLoopbackKt.iosRefusesToEncrypt() }
}
