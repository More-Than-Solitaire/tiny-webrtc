import LoopbackKit
import WebKit
import XCTest

/// Candidates handed over one by one (TrickleTests.kt), in iOS's real web view
final class TrickleWebRtcTests: XCTestCase {
    private let tests = IosLoopbackKt.iosTrickleTests()

    @MainActor
    func testBothSidesTrickle() async throws { try await tests.bothSidesTrickle() }

    @MainActor
    func testOnlyTheOfferingSideTrickles() async throws { try await tests.onlyTheOfferingSideTrickles() }

    @MainActor
    func testOnlyTheAnsweringSideTrickles() async throws { try await tests.onlyTheAnsweringSideTrickles() }

    @MainActor
    func testCandidatesCanComeFirst() async throws { try await tests.candidatesCanComeFirst() }

    @MainActor
    func testAWebPageCanTrickle() async throws {
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = try XCTUnwrap(scenes.first?.windows.first)
        window.insertSubview(web, at: 0)
        defer { web.removeFromSuperview() }
        try await tests.aWebPageCanTrickle(page: IosLoopbackKt.iosWebPage(web: web))
    }

    @MainActor
    func testClosingEndsTheCandidates() async throws { try await tests.closingEndsTheCandidates() }
}
