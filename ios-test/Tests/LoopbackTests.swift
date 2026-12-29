import LoopbackKit
import WebKit
import XCTest

/// tiny-webrtc in iOS's real web view
final class LoopbackTests: XCTestCase {
    /// The checks Android runs too
    private let loopback = IosLoopbackKt.iosLoopback()

    /// Answers an offer, and answers each message with it in capitals
    static let page = """
        const pc = new RTCPeerConnection();
        window.pc = pc;
        pc.ondatachannel = (e) => {
          window.channel = e.channel;
          if (e.channel.label === 'browser') e.channel.onmessage = (m) => e.channel.send(m.data.toUpperCase());
        };
        await pc.setRemoteDescription({ type: 'offer', sdp: offer });
        await pc.setLocalDescription(await pc.createAnswer());
        for (let i = 0; i < 50 && pc.iceGatheringState !== 'complete'; i++) await new Promise((done) => setTimeout(done, 100));
        return pc.localDescription.sdp;
        """

    @MainActor
    func testCarriesMessages() async throws { try await loopback.carriesMessages() }

    @MainActor
    func testAnswersTheFirstMessage() async throws { try await loopback.answersTheFirstMessage(times: 20) }

    @MainActor
    func testCarriesEmptyMessages() async throws { try await loopback.carriesEmptyMessages() }

    // iOS before 16.4 would tear larger ones, and the simulator is a later one
    @MainActor
    func testStatesTheLargestMessageItTakes() async throws { try await loopback.statesTheLargestMessageItTakes(tears: false) }

    @MainActor
    func testDeliversALastMessage() async throws { try await loopback.deliversALastMessage() }

    @MainActor
    func testSendsALot() async throws { try await loopback.sendsALot() }

    @MainActor
    func testRefusesABadDescription() async throws { try await loopback.refusesABadDescription() }

    @MainActor
    func testTellsHowItIsDoing() async throws { try await loopback.tellsHowItIsDoing() }

    @MainActor
    func testRefusesABadServer() async throws { try await loopback.refusesABadServer() }

    @MainActor
    func testClosesAChannelWhileAnotherIsBusy() async throws { try await loopback.closesAChannelWhileAnotherIsBusy() }

    @MainActor
    func testDeliversEveryChannelOnClose() async throws { try await loopback.deliversEveryChannelOnClose() }

    @MainActor
    func testClosesWithItsLastChannel() async throws { try await loopback.closesWithItsLastChannel() }

    @MainActor
    func testClosesItsMainChannelBeforeItOpens() async throws { try await loopback.closesItsMainChannelBeforeItOpens() }

    @MainActor
    func testTalksToAWebPage() async throws {
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = try XCTUnwrap(scenes.first?.windows.first)
        window.insertSubview(web, at: 0)
        defer { web.removeFromSuperview() }

        let peer = BrowserPeer()
        defer { peer.close() }
        let offer = try await peer.offer()
        let answer = try await web.callAsyncJavaScript(Self.page, arguments: ["offer": offer], in: nil, contentWorld: .page)
        try await peer.open(answer: try XCTUnwrap(answer as? String))
        let reply = try await peer.ask(text: "héllo \"page\"")
        XCTAssertEqual(reply, "HÉLLO \"PAGE\"")

        _ = try await web.callAsyncJavaScript("channel.close()", arguments: [:], in: nil, contentWorld: .page)
        try await peer.waitUntilClosed()
    }
}
