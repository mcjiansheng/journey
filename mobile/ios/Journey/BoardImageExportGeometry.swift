import SwiftUI

/// Export sizing and file names from board-export.js.
enum BoardImageExportGeometry {
  static let padding: CGFloat = 64

  /// Every object's outer frame plus 64 points on each side, and the pixel ratio for it.
  struct Plan: Equatable {
    let bounds: CGRect
    let size: CGSize
    let scale: CGFloat

    /// Moves board coordinates into the picture.
    var offset: CGPoint {
      CGPoint(x: BoardImageExportGeometry.padding - bounds.minX,
              y: BoardImageExportGeometry.padding - bounds.minY)
    }

    /// The PNG's pixels: `Math.round(W * scale)` × `Math.round(H * scale)`.
    var pixelWidth: Int { Int((size.width * scale).rounded()) }
    var pixelHeight: Int { Int((size.height * scale).rounded()) }
  }

  /// Pixel ratio for a W×H export: sharp on retina, within what one bitmap allows.
  static func exportScale(_ width: CGFloat, _ height: CGFloat) -> CGFloat {
    max(0.25, min(2, sqrt(24_000_000 / (width * height)), 16000 / max(width, height)))
  }

  /// Text counts with its measured size, as the web does with `measuredRef`.
  @MainActor static func bounds(_ items: [JSON]) -> CGRect? {
    BoardEditGeometry.groupBounds(items.map { item in
      guard item["content"]["type"].string == "text" else { return BoardSelectionShape.displayFrame(item) }
      var shown = item
      shown["frame"] = BoardEditContent.reflow(item)
      return BoardSelectionShape.displayFrame(shown)
    })
  }

  @MainActor static func plan(_ items: [JSON]) -> Plan? {
    guard let bounds = bounds(items) else { return nil }
    let width = ceil(bounds.width + padding * 2)
    let height = ceil(bounds.height + padding * 2)
    return Plan(bounds: bounds, size: CGSize(width: width, height: height),
                scale: exportScale(width, height))
  }

  static func fileName(tripName: String, boardTitle: String, date: Date = .now,
                       timeZone: TimeZone = .current) -> String {
    func clean(_ name: String) -> String {
      name.replacingOccurrences(of: "[\\\\/:*?\"<>|]+", with: " ", options: .regularExpression)
        .trimmingCharacters(in: .whitespacesAndNewlines)
    }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = timeZone
    let parts = calendar.dateComponents([.year, .month, .day], from: date)
    let day = String(format: "%04d%02d%02d", parts.year!, parts.month!, parts.day!)
    let title = clean(boardTitle)
    return [clean(tripName), title.isEmpty ? "白板" : title].filter { !$0.isEmpty }.joined(separator: "-")
      + "-" + day + ".png"
  }
}
