import CoreGraphics
import Foundation

/// World coordinates and stage-local screen coordinates (app/src/board.js).
struct BoardViewport: Codable, Equatable {
  var x: CGFloat = 0
  var y: CGFloat = 0
  var k: CGFloat = defaultZoom

  static let defaultZoom: CGFloat = 0.8
  static let minimumZoom: CGFloat = 0.15
  static let maximumZoom: CGFloat = 3
  static let zoomStep: CGFloat = 1.2

  func toWorld(_ point: CGPoint) -> CGPoint {
    CGPoint(x: (point.x - x) / k, y: (point.y - y) / k)
  }

  func toScreen(_ point: CGPoint) -> CGPoint {
    CGPoint(x: point.x * k + x, y: point.y * k + y)
  }

  func zoomed(to zoom: CGFloat, around anchor: CGPoint) -> BoardViewport {
    let point = toWorld(anchor)
    let next = min(Self.maximumZoom, max(Self.minimumZoom, zoom))
    return BoardViewport(x: anchor.x - point.x * next, y: anchor.y - point.y * next, k: next)
  }

  func translated(by distance: CGSize) -> BoardViewport {
    BoardViewport(x: x + distance.width, y: y + distance.height, k: k)
  }

  static func frame(_ item: JSON) -> CGRect {
    let f = item["frame"]
    if !JSRules.truthy(f) { return CGRect(x: 0, y: 0, width: 100, height: 100) }
    return CGRect(x: f["x"].number, y: f["y"].number, width: f["w"].number, height: f["h"].number)
  }

  static func contentBounds(_ items: [JSON]) -> CGRect? {
    BoardItems.active(items).map(frame).reduce(nil as CGRect?) { bounds, frame in
      bounds?.union(frame) ?? frame
    }
  }

  struct Insets {
    var left: CGFloat = 0
    var right: CGFloat = 0
    var top: CGFloat = 0
    var bottom: CGFloat = 0
  }

  static func visibleArea(_ stage: CGSize, insets: Insets = Insets()) -> CGRect {
    CGRect(x: insets.left, y: insets.top,
           width: max(0, stage.width - insets.left - insets.right),
           height: max(0, stage.height - insets.top - insets.bottom))
  }

  static func center(
    _ items: [JSON], viewport: CGSize = CGSize(width: 1200, height: 800),
    insets: Insets = Insets(), maxZoom: CGFloat = 1
  ) -> BoardViewport {
    let width = max(100, viewport.width - insets.left - insets.right)
    let height = max(100, viewport.height - insets.top - insets.bottom)
    guard let bounds = contentBounds(items), bounds.width > 0, bounds.height > 0 else {
      return BoardViewport(x: insets.left + width / 2 - 200, y: insets.top + height / 2 - 150)
    }
    let pad: CGFloat = width < 640 ? 32 : 90
    let top: CGFloat = 70
    let bottom: CGFloat = 140
    let availableWidth = max(100, width - pad * 2)
    let availableHeight = max(100, height - top - bottom)
    let scale = min(maxZoom, max(0.2, min(availableWidth / bounds.width, availableHeight / bounds.height)))
    return BoardViewport(
      x: insets.left + width / 2 - bounds.midX * scale,
      y: insets.top + top + (height - top - bottom) / 2 - bounds.midY * scale, k: scale)
  }

  static func topZ(_ items: [JSON]) -> Double {
    let highest = BoardItems.active(items).map { $0["z"].number }.max() ?? 0
    return max(0, highest) + 1
  }

  static func bottomZ(_ items: [JSON]) -> Double {
    guard let lowest = BoardItems.active(items).map({ $0["z"].number }).min() else { return 0 }
    return min(0, lowest) - 1
  }
}
