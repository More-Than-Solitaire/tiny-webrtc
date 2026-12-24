import LoopbackKit
import XCTest

/// The library's own page (PageTests.kt), in iOS's real web view
final class PageWebRtcTests: XCTestCase {
    @MainActor
    func testAnAddressBlocksAsMuch() async throws { try await IosLoopbackKt.iosPageTests().anAddressBlocksAsMuch() }
}
