import UIKit
import XCTest

/// What's to be seen in the app's windows
extension XCTestCase {
    /// The app's window
    @MainActor
    func window() -> UIWindow {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first!.windows.first!
    }

    /// Fails unless `window` gets to show a picture with these `corners` at `place`, and says what `about` tells then
    @MainActor
    func assertShows(_ window: UIWindow, _ place: CGRect, _ corners: String, about: @escaping () -> String = { "" }) async throws {
        var seen = ""
        for _ in 0..<50 {
            seen = self.seen(window, place)
            if seen == corners { return }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        let more = about()
        XCTFail("The window shows \(seen) instead of \(corners)" + (more.isEmpty ? "" : "; \(more)"))
    }

    /// The colors at the corners of `place` in `window`, as in VideoPage.CORNERS
    @MainActor
    func seen(_ window: UIWindow, _ place: CGRect) -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }.cgImage!
        var bytes = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let context = CGContext(
            data: &bytes, width: image.width, height: image.height, bitsPerComponent: 8, bytesPerRow: image.width * 4,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return [(0.2, 0.25), (0.8, 0.25), (0.2, 0.75), (0.8, 0.75)].map { x, y in
            let at = (Int(place.minY + place.height * y) * image.width + Int(place.minX + place.width * x)) * 4
            switch (bytes[at] > 150, bytes[at + 1] > 150, bytes[at + 2] > 150) {
            case (true, true, true): return "w"
            case (true, false, false): return "r"
            case (false, true, false): return "g"
            case (false, false, true): return "b"
            default: return "?"
            }
        }.joined()
    }
}
