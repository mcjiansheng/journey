import CoreGraphics

enum BoardGIFPlayback: Hashable {
  case still, automatic, once

  static let limit = 12

  static func selectedIDs(_ eligible: [String], manual: Set<String>?) -> Set<String> {
    let candidates = manual.map { ids in eligible.filter(ids.contains) } ?? eligible
    return Set(candidates.prefix(limit))
  }

  /// Rank only the GIFs actually displayed in the viewport. In a gallery only
  /// the current slide can use a playback slot.
  static func eligibleIDs(
    _ items: [JSON], galleryIndices: [String: Int], viewport: BoardViewport, stage: CGSize
  ) -> [String] {
    guard stage.width > 0, stage.height > 0 else { return [] }
    let visible = CGRect(origin: .zero, size: stage)
    return items.compactMap { item -> (id: String, distance: CGFloat)? in
      let content = BoardMediaRequest.photoContent(item, galleryIndex: galleryIndices[item.id, default: 0])
      guard BoardMediaRequest.isGIF(content) else { return nil }
      let frame = BoardViewport.frame(item)
      let screen = CGRect(
        origin: viewport.toScreen(frame.origin),
        size: CGSize(width: frame.width * viewport.k, height: frame.height * viewport.k))
      guard screen.width >= 48, visible.intersects(rotatedBounds(screen, item: item)) else { return nil }
      let dx = screen.midX - visible.midX
      let dy = screen.midY - visible.midY
      return (item.id, dx * dx + dy * dy)
    }.sorted { $0.distance < $1.distance }.map(\.id)
  }

  private static func rotatedBounds(_ frame: CGRect, item: JSON) -> CGRect {
    let rotation = BoardDisplay.itemRotation(item)
    guard rotation != 0 else { return frame }
    return frame.offsetBy(dx: -frame.midX, dy: -frame.midY)
      .applying(CGAffineTransform(rotationAngle: rotation * .pi / 180))
      .offsetBy(dx: frame.midX, dy: frame.midY)
  }
}
