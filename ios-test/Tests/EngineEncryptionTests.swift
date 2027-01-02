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
    func testTriesLines() async throws { try await inWebPage { try await LinesTrialKt.iosTriesLines(page: $0) } }

    @MainActor
    func testWatchesStoppedLines() async throws { try await tests.watchesStoppedLines(minutes: 14) }

    @MainActor
    func testPlaysNothingPlainOfAnAnswerWithoutSources() async throws { try await tests.playsNothingPlain(way: .nameless, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfLinesThatAreReceivedLater() async throws { try await tests.playsNothingPlain(way: .late, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainWhileItsSourcesChange() async throws { try await tests.playsNothingPlain(way: .changes, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfNoneEnds() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .never, isStrict: true, decodesStopped: false, decodesUntilAgreed: false) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndBeforeTheOfferIsSet() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .beforeTheOfferIsSet, isStrict: true, decodesStopped: false, decodesUntilAgreed: false) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndBetweenTheSteps() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .betweenTheSteps, isStrict: true, decodesStopped: false, decodesUntilAgreed: false) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndBeforeTheAnswer() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .beforeTheAnswer, isStrict: true, decodesStopped: false, decodesUntilAgreed: false) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndWhileTheAnswerIsSet() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .whileTheAnswerIsSet, isStrict: true, decodesStopped: false, decodesUntilAgreed: true) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndOnceTheAnswerNamesNothing() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .onceTheAnswerNamesNothing, isStrict: true, decodesStopped: false, decodesUntilAgreed: false) }

    @MainActor
    func testPlaysNothingPlainOfLinesIfOnesEndOnceTheOfferIsThereAgain() async throws { try await tests.playsNothingPlainOfLinesStoppedEarly(early: .onceTheOfferIsThereAgain, isStrict: true, decodesStopped: false, decodesUntilAgreed: true) }

    @MainActor
    func testNoticesWhatIsHeardOfEndedLines() async throws { try await tests.noticesWhatIsHeardOfEndedLines() }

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
    func testPlaysNothingPlainBeforeAnAnswer() async throws { try await tests.playsNothingPlain(way: .early, isStrict: true) }

    @MainActor
    func testPlaysNothingPlainOfAHiddenLine() async throws { try await tests.playsNothingPlainOfAHiddenLine() }

    // turning a track off never gets to WebRTC here, so its counters go on
    @MainActor
    func testWhatIsMutedStaysSilentWhateverIsHidden() async throws { try await tests.whatIsMutedStaysSilentWhateverIsHidden(countsVolume: false) }

    @MainActor
    func testSeesItsOffersAsTheyAre() async throws { try await tests.seesItsOffersAsTheyAre() }

    @MainActor
    func testSendsNothingPlainAsACallGoesOn() async throws { try await tests.sendsNothingPlainAsACallGoesOn(onARealPhone: false) }

    @MainActor
    func testFailsOnceWhatEncryptsIsGone() async throws { try await tests.failsOnceWhatEncryptsIsGone(rounds: 12) }

    @MainActor
    func testEncryptsOnlyOpus() async throws { try await tests.encryptsOnlyOpus() }

}
