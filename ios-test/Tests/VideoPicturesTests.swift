import LoopbackKit
import XCTest

/// The pictures of the other side's video, which a web page draws and sends
@MainActor
final class VideoPicturesTests: XCTestCase {
    /// The page on the other side
    private var page: VideoWeb!
    /// The connection to it
    private var peer: VideoPeer!

    override func setUp() async throws {
        page = VideoWeb(decision: .deny)
        window().insertSubview(page.web, at: 0)
        await page.load(nil)
    }

    override func tearDown() async throws {
        peer?.close()
        page.close()
    }

    func testGivesPicturesAsTheyAre() async throws {
        try await receive("160, 120, 15")
        let all = try await peer.pictures(count: 30) { _ in }
        XCTAssertEqual(Set(all), ["160x120 rgbw raw"])
        // and again, after nobody wanted any
        let more = try await peer.pictures(count: 5) { _ in }
        XCTAssertEqual(Set(more), ["160x120 rgbw raw"])
    }

    func testFollowsTheSize() async throws {
        try await receive("160, 120, 15")
        let first = try await peer.pictures(count: 5) { _ in }
        XCTAssertEqual(first.last, "160x120 rgbw raw")
        try await page.ask("picture('q', 1, 240, 320, 15)")
        try await page.ask("start('q')")
        let all = try await peer.pictures(count: 60) { _ in }
        XCTAssertEqual(all.last, "240x320 gbwr raw")
    }

    func testKeepsUpWithALargeVideo() async throws {
        try await receive("1280, 720, 30")
        // the first ones are smaller, until WebRTC knows the network
        _ = try await peer.rate(count: 90)
        let rate = try await peer.rate(count: 90).doubleValue
        let last = try await peer.pictures(count: 1) { _ in }
        print("VideoPicturesTests: \(rate) a second, \(last)")
        XCTAssertTrue(last.allSatisfy { $0.hasSuffix("rgbw raw") }, "\(last)")
        XCTAssertGreaterThan(rate, 10)
    }

    func testEndsWithTheVideo() async throws {
        try await receive("160, 120, 15")
        let begun = expectation(description: "pictures")
        begun.assertForOverFulfill = false
        let peer = peer!
        let all = Task { @MainActor in try await peer.pictures(count: 100_000) { _ in begun.fulfill() } }
        await fulfillment(of: [begun], timeout: 60)
        peer.close()
        let count = try await all.value.count
        XCTAssertGreaterThan(count, 0)
    }

    /// Connects to the page, which sends pictures of this width, height and rate
    private func receive(_ size: String) async throws {
        try await page.ask("picture('p', 0, \(size))")
        peer = VideoPeer(wants: true)
        let offer = try await page.ask("offer(['p'])") as! String
        let answer = try await peer.answer(offer: offer)
        try await page.ask("accept(sdp)", ["sdp": answer])
        try await page.ask("opened()")
    }
}
