import LoopbackKit
import XCTest

/// The engine's encryption (EngineTests.kt), in iOS's real web view, which has nothing of its own that keeps a frame from going out or being played as it is
final class EngineEncryptionWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosSealingEngineTests()

    @MainActor
    func testSendsOnlyWhatIsEncrypted() async throws { try await tests.sendsOnlyWhatIsEncrypted() }

    @MainActor
    func testEncryptsFromWithinCalls() async throws { try await tests.encryptsFromWithinCalls() }

    @MainActor
    func testEncryptsEverySize() async throws { try await tests.encryptsEverySize() }

    @MainActor
    func testShowsNothingOfWhatIsEncrypted() async throws { try await tests.showsNothingOfWhatIsEncrypted() }

    @MainActor
    func testSoundWithoutItsKeyIsNoLackOfOutputs() async throws { try await tests.soundWithoutItsKeyIsNoLackOfOutputs() }

    @MainActor
    func testSendsNoTonesPastWhatEncrypts() async throws { try await tests.sendsNoTonesPastWhatEncrypts() }

    @MainActor
    func testPlaysNothingPlainInAnOffer() async throws { try await tests.playsNothingPlain(way: .offer, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainInAnAnswer() async throws { try await tests.playsNothingPlain(way: .answer, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainInALaterOffer() async throws { try await tests.playsNothingPlain(way: .later, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOnceAnOfferCouldNotBeTakenBack() async throws { try await tests.playsNothingPlain(way: .takenBack, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOnceBothSidesOffered() async throws { try await tests.playsNothingPlain(way: .takesBack, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainInALineThatIsUsedAgain() async throws { try await tests.playsNothingPlain(way: .again, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainInALineThatIsTakenUpAgain() async throws { try await tests.playsNothingPlain(way: .back, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOnceTheAppStoppedLines() async throws { try await tests.playsNothingPlain(way: .stopped, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfAnAnswerWithoutSources() async throws { try await tests.playsNothingPlain(way: .nameless, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfLinesThatAreReceivedLater() async throws { try await tests.playsNothingPlain(way: .late, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainWhileItsSourcesChange() async throws { try await tests.playsNothingPlain(way: .changes, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfLinesStoppedEarly() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(isStrict: true, decodesStopped: false) }

    @MainActor
    func testPlaysWhatComesEarly() async throws { try await tests.playsWhatComesEarly() }

    @MainActor
    func testPlaysSeveralLinesWithSeveralStreams() async throws { try await tests.playsSeveralLinesWithSeveralStreams() }

    @MainActor
    func testPlaysNothingPlainWhileAnotherLineChangesInTheAnswer() async throws { try await tests.playsNothingPlain(way: .beside, isStrict: true) }

    @MainActor
    func testSoundWithoutMidsIsHeard() async throws { try await tests.soundWithoutMidsIsHeard() }

    @MainActor
    func testSoundOutlivesPictures() async throws { try await tests.soundOutlivesPictures() }

    @MainActor
    func testAnotherSourceIsHeard() async throws { try await tests.anotherSourceIsHeard() }

    @MainActor
    func testPlaysNothingPlainInALineOfThisSideThatAnOfferTakes() async throws { try await tests.playsNothingPlainInThisOrder(way: .taken) }

    @MainActor
    func testPlaysNothingPlainBeforeAnAnswer() async throws { try await tests.playsNothingPlainInThisOrder(way: .early) }

    @MainActor
    func testSeesItsOffersAsTheyAre() async throws { try await tests.seesItsOffersAsTheyAre() }

    @MainActor
    func testSendsNothingPlainAsACallGoesOn() async throws { try await tests.sendsNothingPlainAsACallGoesOn() }

    @MainActor
    func testFailsOnceWhatEncryptsIsGone() async throws { try await tests.failsOnceWhatEncryptsIsGone(rounds: 12) }

    @MainActor
    func testEncryptsOnlyOpus() async throws { try await tests.encryptsOnlyOpus() }

    @MainActor
    func testIsRefusedToApps() async throws { try IosLoopbackKt.iosEngineRefusesToEncrypt() }
}

/// What keeps a later tone from being sent
final class LaterTonesTests: XCTestCase {
    private let both = IosLoopbackKt.iosSealingEngineTests()

    @MainActor
    func testLaterTones() async throws { try await both.laterTones() }

    @MainActor
    func testSendsNothingPlainAsACallGoesOn() async throws { try await both.sendsNothingPlainAsACallGoesOn() }

    @MainActor
    func testOfferBesideOne() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: true).playsNothingPlain(way: .offer, isStrict: true) }

    @MainActor
    func testLaterBesideOne() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: true).playsNothingPlain(way: .later, isStrict: true) }

    @MainActor
    func testAgainBesideOne() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: true).playsNothingPlain(way: .again, isStrict: true) }

    @MainActor
    func testStoppedBesideOne() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: true).playsNothingPlain(way: .stopped, isStrict: true) }

    @MainActor
    func testEarlyBesideOne() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: true).playsNothingPlainInThisOrder(way: .early) }

    @MainActor
    func testOfferBesideNone() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: false).playsNothingPlain(way: .offer, isStrict: true) }

    @MainActor
    func testLaterBesideNone() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: false).playsNothingPlain(way: .later, isStrict: true) }

    @MainActor
    func testAgainBesideNone() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: false).playsNothingPlain(way: .again, isStrict: true) }

    @MainActor
    func testStoppedBesideNone() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: false).playsNothingPlain(way: .stopped, isStrict: true) }

    @MainActor
    func testEarlyBesideNone() async throws { try await IosLoopbackKt.iosBesideTests(isFirst: false).playsNothingPlainInThisOrder(way: .early) }
}
