import LoopbackKit
import XCTest

/// Pictures of the app's own in the engine (EnginePictures.kt), in iOS's real web view
@MainActor
final class EnginePicturesTests: XCTestCase {
    private let pictures = EnginePictures()

    func testArriveAsTheyAre() async throws { try await pictures.arriveAsTheyAre() }

    func testArriveWithoutH265() async throws { try await pictures.arriveWithoutH265() }

    func testAreBlackWhileTheirTrackIsOff() async throws { try await pictures.areBlackWhileTheirTrackIsOff() }

    func testStopAndGoOn() async throws { try await pictures.stopAndGoOn() }

    func testKeepTheirSizeIfTheyAreAScreens() async throws { try await pictures.keepTheirSizeIfTheyAreAScreens() }

    func testRefuseWhatIsTooLarge() async throws { try await pictures.refuseWhatIsTooLarge() }

    func testRefuseTheCamera() throws { try pictures.refuseTheCamera() }
}
