import LoopbackKit
import WebKit
import XCTest

/// What audio takes in iOS's web view, in a page nobody sees. tiny-webrtc has none yet: ROADMAP.md says what this is for.
@MainActor
final class AudioTests: XCTestCase {
    /// The pages to close after the test
    private var pages: [AudioWeb] = []

    override func tearDown() async throws {
        for page in pages { page.close() }
        pages = []
    }

    func testPlaysWithoutATap() async throws {
        let sender = await page()
        let listener = await page()
        try await connect(sender, AudioPage.shared.TONE, listener, AudioPage.shared.LISTEN)
        try await assertHears(listener)
    }

    func testStaysSilentIfAudioNeedsATap() async throws {
        let sender = await page()
        let listener = await page(needsATap: true)
        try await connect(sender, AudioPage.shared.TONE, listener, AudioPage.shared.LISTEN)
        let heard = try await hear(listener)
        XCTAssertTrue((heard["playing"] as? String ?? "").hasPrefix("NotAllowedError"), "\(heard)")
        XCTAssertEqual(heard["paused"] as? Bool, true)
    }

    // iOS lets only one page at a time play, so the other side is muted here and in the next one
    func testPlaysWhileItSends() async throws {
        let offering = await page()
        let answering = await page()
        _ = try await answering.ask("mute()")
        try await connect(offering, AudioPage.shared.TONE, answering, AudioPage.shared.TONE)
        try await assertHears(offering)
        try await assertArrives(answering)
    }

    func testStartsWithoutANewOffer() async throws {
        let offering = await page()
        let answering = await page()
        _ = try await offering.ask("mute()")
        try await connect(offering, AudioPage.shared.LATER, answering, AudioPage.shared.LATER)
        _ = try await offering.ask("startTone()")
        try await assertHears(answering)
        _ = try await answering.ask("startTone()")
        try await assertArrives(offering)
    }

    func testTheMicrophoneNeedsAnAddressAndTheAppsConsent() async throws {
        let without = try await page().ask("microphone()") as? String
        XCTAssertEqual(without, "no mediaDevices")
        let asking = await page(address: AudioPage.shared.ADDRESS)
        let refused = try await asking.ask("Promise.race([microphone(), later(20000).then(() => 'no answer')])") as? String
        XCTAssertTrue(refused?.hasPrefix("NotAllowedError") == true, refused ?? "nothing")
        XCTAssertEqual(asking.requests, ["microphone for https://tiny-webrtc.invalid"])
    }

    func testAnAddressBlocksAsMuch() async throws {
        let without = try await page().ask("blocks('https://example.com/')") as? [String]
        let with = try await page(address: AudioPage.shared.ADDRESS).ask("blocks('https://example.com/')") as? [String]
        XCTAssertEqual(without?.count, 4)
        XCTAssertEqual(without, with)
    }

    /// A new page, which closes after the test
    private func page(address: String? = nil, needsATap: Bool = false) async -> AudioWeb {
        let page = AudioWeb(needsATap: needsATap)
        pages.append(page)
        await page.load(address)
        return page
    }

    /// Connects two pages; [offers] and [answers] are what each does with audio
    private func connect(_ offering: AudioWeb, _ offers: String, _ answering: AudioWeb, _ answers: String) async throws {
        let offer = try await offering.ask("offer(what)", ["what": offers]) as? String
        let answer = try await answering.ask("answer(sdp, what)", ["sdp": try XCTUnwrap(offer), "what": answers]) as? String
        _ = try await offering.ask("accept(sdp)", ["sdp": try XCTUnwrap(answer)])
        _ = try await offering.ask("opened()")
        _ = try await answering.ask("opened()")
    }

    /// What comes out of the audio that arrives at [page], for a second
    private func hear(_ page: AudioWeb) async throws -> [String: Any] {
        let heard = try await page.ask("hear(1000)")
        return try XCTUnwrap(heard as? [String: Any])
    }

    /// Fails unless [page] plays the tone
    private func assertHears(_ page: AudioWeb) async throws {
        try await assertArrives(page) { heard in
            let played = heard["played"] as? Double ?? 0
            return heard["playing"] as? String == "yes" && heard["paused"] as? Bool == false && played > 0.5
        }
    }

    /// Fails unless the tone arrives at [page] and [also] is true, for which a slow simulator gets a few tries
    private func assertArrives(_ page: AudioWeb, also: ([String: Any]) -> Bool = { _ in true }) async throws {
        var heard: [String: Any] = [:]
        for _ in 0..<10 {
            heard = try await hear(page)
            let volume = heard["volume"] as? Double ?? 0
            if volume > 0.003, also(heard) { return }
        }
        XCTFail("The tone isn't there: \(heard)")
    }
}
