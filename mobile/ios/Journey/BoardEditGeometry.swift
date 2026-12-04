import CoreGraphics
import Foundation

/// A board frame retains the fields present on the wire when a transform changes it.
struct BoardEditFrame: Equatable {
  var json: JSON

  init(_ json: JSON) { self.json = json }

  init(x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat, rotation: CGFloat = 0, scale: CGFloat = 1) {
    json = .object([
      "x": .number(x), "y": .number(y), "w": .number(w), "h": .number(h),
      "rotation": .number(rotation), "scale": .number(scale),
    ])
  }

  var x: CGFloat {
    get { json["x"].number }
    set { json["x"] = .number(newValue) }
  }
  var y: CGFloat {
    get { json["y"].number }
    set { json["y"] = .number(newValue) }
  }
  var w: CGFloat {
    get { json["w"].number }
    set { json["w"] = .number(newValue) }
  }
  var h: CGFloat {
    get { json["h"].number }
    set { json["h"] = .number(newValue) }
  }
  var rotation: CGFloat {
    get { json["rotation"].number }
    set { json["rotation"] = .number(newValue) }
  }
  var scale: CGFloat {
    get { JSRules.truthy(json["scale"]) ? json["scale"].number : 1 }
    set { json["scale"] = .number(newValue) }
  }
  var rect: CGRect { CGRect(x: x, y: y, width: w, height: h) }
  var center: CGPoint { CGPoint(x: x + w / 2, y: y + h / 2) }
}

/// Ported from app/src/board.js and board-geometry.js at 3d5a2e4.
enum BoardEditGeometry {
  struct Guide: Equatable {
    let axis: String
    let pos: CGFloat
    let from: CGFloat
    let to: CGFloat
  }

  struct SnapResult: Equatable {
    var dx: CGFloat = 0
    var dy: CGFloat = 0
    var guides: [Guide] = []
  }

  /// JavaScript Math.round rounds negative half values toward positive infinity.
  static func round(_ value: CGFloat, places: CGFloat = 1) -> CGFloat {
    floor(value * places + 0.5) / places
  }

  static func normalizeAngle(_ degrees: CGFloat) -> CGFloat {
    let first = (degrees + 180).truncatingRemainder(dividingBy: 360)
    var angle = (first + 360).truncatingRemainder(dividingBy: 360) - 180
    if angle == -180 { angle = 180 }
    return round(angle, places: 10)
  }

  static func frameCenter(_ frame: BoardEditFrame) -> CGPoint { frame.center }

  static func rotatePoint(_ point: CGPoint, center: CGPoint, degrees: CGFloat) -> CGPoint {
    if degrees == 0 { return point }
    let radians = degrees * .pi / 180
    let cosine = cos(radians)
    let sine = sin(radians)
    let dx = point.x - center.x
    let dy = point.y - center.y
    return CGPoint(x: center.x + dx * cosine - dy * sine, y: center.y + dx * sine + dy * cosine)
  }

  static func toLocal(_ point: CGPoint, frame: BoardEditFrame) -> CGPoint {
    rotatePoint(point, center: frame.center, degrees: -frame.rotation)
  }

  static func frameCorners(_ frame: BoardEditFrame) -> [CGPoint] {
    [CGPoint(x: frame.x, y: frame.y), CGPoint(x: frame.x + frame.w, y: frame.y),
     CGPoint(x: frame.x + frame.w, y: frame.y + frame.h), CGPoint(x: frame.x, y: frame.y + frame.h)]
      .map { rotatePoint($0, center: frame.center, degrees: frame.rotation) }
  }

  static func frameBounds(_ frame: BoardEditFrame) -> CGRect {
    if frame.rotation == 0 { return frame.rect }
    let points = frameCorners(frame)
    let xs = points.map(\.x)
    let ys = points.map(\.y)
    let x = xs.min() ?? 0
    let y = ys.min() ?? 0
    return CGRect(x: x, y: y, width: (xs.max() ?? 0) - x, height: (ys.max() ?? 0) - y)
  }

  static func unionBounds(_ boxes: [CGRect]) -> CGRect? {
    guard let first = boxes.first else { return nil }
    var x0 = first.minX
    var y0 = first.minY
    var x1 = first.maxX
    var y1 = first.maxY
    for box in boxes.dropFirst() {
      x0 = min(x0, box.minX)
      y0 = min(y0, box.minY)
      x1 = max(x1, box.maxX)
      y1 = max(y1, box.maxY)
    }
    return CGRect(x: x0, y: y0, width: x1 - x0, height: y1 - y0)
  }

  static func groupBounds(_ frames: [BoardEditFrame]) -> CGRect? {
    unionBounds(frames.map(frameBounds))
  }

  static func intersects(_ a: CGRect, _ b: CGRect) -> Bool {
    a.minX <= b.maxX && b.minX <= a.maxX && a.minY <= b.maxY && b.minY <= a.maxY
  }

  static func contains(_ outer: CGRect, _ inner: CGRect) -> Bool {
    inner.minX >= outer.minX && inner.minY >= outer.minY && inner.maxX <= outer.maxX && inner.maxY <= outer.maxY
  }

  static func overlapShare(_ outer: CGRect, _ inner: CGRect) -> CGFloat {
    let area = inner.width * inner.height
    if area <= 0 { return contains(outer, inner) ? 1 : 0 }
    let width = min(outer.maxX, inner.maxX) - max(outer.minX, inner.minX)
    let height = min(outer.maxY, inner.maxY) - max(outer.minY, inner.minY)
    return width > 0 && height > 0 ? width * height / area : 0
  }

  static func inSection(_ section: BoardEditFrame, bounds: CGRect, isSection: Bool = false) -> Bool {
    let area = frameBounds(section)
    return isSection ? contains(area, bounds) : overlapShare(area, bounds) >= 0.5
  }

  static func rectFrom(_ a: CGPoint, _ b: CGPoint) -> CGRect {
    CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(a.x - b.x), height: abs(a.y - b.y))
  }

  private static func fixedPoint(_ anchor: String, frame: BoardEditFrame) -> CGPoint {
    CGPoint(
      x: anchor.contains("e") ? frame.x : anchor.contains("w") ? frame.x + frame.w : frame.center.x,
      y: anchor.contains("s") ? frame.y : anchor.contains("n") ? frame.y + frame.h : frame.center.y)
  }

  static func keepAnchor(_ previous: BoardEditFrame, _ next: BoardEditFrame, anchor: String) -> BoardEditFrame {
    if previous.rotation == 0 { return next }
    let before = rotatePoint(fixedPoint(anchor, frame: previous), center: previous.center, degrees: previous.rotation)
    let after = rotatePoint(fixedPoint(anchor, frame: next), center: next.center, degrees: previous.rotation)
    var result = next
    result.x = round(next.x + before.x - after.x, places: 10)
    result.y = round(next.y + before.y - after.y, places: 10)
    return result
  }

  static func handleAngle(_ center: CGPoint, _ point: CGPoint) -> CGFloat {
    atan2(point.y - center.y, point.x - center.x) * 180 / .pi + 90
  }

  static func snapAngle(_ degrees: CGFloat, step: Bool = false) -> CGFloat {
    if step { return normalizeAngle(round(degrees / 15) * 15) }
    let right = round(degrees / 90) * 90
    return normalizeAngle(abs(degrees - right) <= 3 ? right : round(degrees))
  }

  static func rotateFrames(_ frames: [String: BoardEditFrame], center: CGPoint, delta: CGFloat) -> [String: BoardEditFrame] {
    frames.mapValues { original in
      let point = rotatePoint(original.center, center: center, degrees: delta)
      var frame = original
      frame.x = round(point.x - original.w / 2, places: 10)
      frame.y = round(point.y - original.h / 2, places: 10)
      frame.rotation = normalizeAngle(original.rotation + delta)
      return frame
    }
  }

  static func widgetScale(_ item: JSON) -> CGFloat {
    let base = CGFloat(BoardDisplay.widgetSizes[BoardDisplay.widgetSize(item)]?[0] ?? 168)
    let width = JSRules.truthy(item["frame"]["w"]) ? item["frame"]["w"].number : base
    return min(1.6, max(0.75, width / base))
  }

  static func scaled(
    _ item: JSON, _ frame: BoardEditFrame, _ bbox: CGSize, _ sx: CGFloat, _ sy: CGFloat,
    anchor: String = "se"
  ) -> BoardEditFrame {
    let type = item["content"]["type"].string
    let factor = max(sx, sy)
    var width = bbox.width
    var height = bbox.height
    var scale = frame.scale
    switch type {
    case "note":
      width = min(900, max(100, width * sx))
      height = min(900, max(80, height * sy))
    case "todo":
      width = min(900, max(160, width * sx))
      height = min(1200, max(100, height * sy))
    case "section":
      width = min(8000, max(160, width * sx))
      height = min(8000, max(100, height * sy))
    case "widget":
      let base = BoardDisplay.widgetSizes[BoardDisplay.widgetSize(item)] ?? [168, 168]
      width = min(CGFloat(base[0]) * 1.6, max(CGFloat(base[0]) * 0.75, width * factor))
      height = width * CGFloat(base[1]) / CGFloat(base[0])
    case "text":
      let textFactor = min(8 / scale, max(0.3 / scale, factor))
      scale *= textFactor
      width *= textFactor
      height *= textFactor
    default:
      width = min(2400, max(24, width * factor))
      height = width * bbox.height / (bbox.width == 0 ? 1 : bbox.width)
    }
    var result = frame
    result.w = round(width)
    result.h = round(height)
    result.scale = type == "text" ? roundedTextScale(scale) : 1
    if anchor.contains("w") { result.x = round(frame.x + bbox.width - width) }
    if anchor.contains("n") { result.y = round(frame.y + bbox.height - height) }
    if anchor == "c" {
      result.x = round(frame.x + (bbox.width - width) / 2)
      result.y = round(frame.y + (bbox.height - height) / 2)
    }
    return result
  }

  /// Match Number.toFixed(3) using the stored binary value, including 1.0005.
  /// Multiplying first by 1000 would round that value to the wrong side of the tie.
  private static func roundedTextScale(_ scale: CGFloat) -> CGFloat {
    let value = Double(scale)
    let significand = UInt64(value.significand * 4_503_599_627_370_496)
    let numerator = significand * 1000
    let denominator = UInt64(1) << (52 - value.exponent)
    let integer = numerator / denominator
    let remainder = numerator % denominator
    let rounded = integer + (remainder * 2 >= denominator ? 1 : 0)
    return CGFloat(rounded) / 1000
  }

  static func cornerResize(_ item: JSON, frame: BoardEditFrame, point: CGPoint, anchor: String) -> BoardEditFrame {
    let local = toLocal(point, frame: frame)
    let sx = anchor.contains("w") ? max(0.1, (frame.x + frame.w - local.x) / (frame.w == 0 ? 1 : frame.w))
      : max(0.1, (local.x - frame.x) / (frame.w == 0 ? 1 : frame.w))
    let sy = anchor.contains("n") ? max(0.1, (frame.y + frame.h - local.y) / (frame.h == 0 ? 1 : frame.h))
      : max(0.1, (local.y - frame.y) / (frame.h == 0 ? 1 : frame.h))
    return keepAnchor(frame, scaled(item, frame, frame.rect.size, sx, sy, anchor: anchor), anchor: anchor)
  }

  static func sideResize(_ item: JSON, frame: BoardEditFrame, point: CGPoint, side: String) -> BoardEditFrame {
    let local = toLocal(point, frame: frame)
    let type = item["content"]["type"].string
    let minimumWidth: CGFloat = ["text": 40, "note": 100, "todo": 160, "section": 160][type] ?? 40
    let minimumHeight: CGFloat = ["note": 80, "todo": 100, "section": 100][type] ?? 40
    var width = frame.w
    var height = frame.h
    switch side {
    case "e": width = max(minimumWidth, local.x - frame.x)
    case "w": width = max(minimumWidth, frame.x + frame.w - local.x)
    case "s": height = max(minimumHeight, local.y - frame.y)
    case "n": height = max(minimumHeight, frame.y + frame.h - local.y)
    default: break
    }
    var next = frame
    next.w = round(width)
    next.h = round(height)
    if side == "w" { next.x = round(frame.x + frame.w - width) }
    if side == "n" { next.y = round(frame.y + frame.h - height) }
    return keepAnchor(frame, next, anchor: side)
  }

  static func groupScale(
    _ frames: [String: BoardEditFrame], items: [String: JSON], bounds: CGRect, fixed: CGPoint, point: CGPoint
  ) -> [String: BoardEditFrame] {
    let factor = min(10, max(0.1, max(
      abs(point.x - fixed.x) / (bounds.width == 0 ? 1 : bounds.width),
      abs(point.y - fixed.y) / (bounds.height == 0 ? 1 : bounds.height))))
    return frames.reduce(into: [String: BoardEditFrame]()) { result, entry in
      let (id, original) = entry
      guard let item = items[id] else { return }
      let center = CGPoint(
        x: fixed.x + (original.center.x - fixed.x) * factor,
        y: fixed.y + (original.center.y - fixed.y) * factor)
      var frame = scaled(item, original, original.rect.size, factor, factor)
      frame.x = round(center.x - frame.w / 2)
      frame.y = round(center.y - frame.h / 2)
      frame.rotation = original.rotation
      result[id] = frame
    }
  }

  static func scaleStrokePoints(_ points: JSON, from: BoardEditFrame, to: BoardEditFrame) -> JSON {
    guard case .array(let list) = points else { return points }
    let sx = from.w > 0 && to.w > 0 ? to.w / from.w : 1
    let sy = from.h > 0 && to.h > 0 ? to.h / from.h : 1
    if abs(sx - 1) < 1e-6 && abs(sy - 1) < 1e-6 { return points }
    return .array(list.map { point in
      .array([.number(round(point.array[0].number * sx, places: 100)),
              .number(round(point.array[1].number * sy, places: 100))])
    })
  }

  private struct SnapCandidate {
    let difference: CGFloat
    let position: CGFloat
    let box: CGRect
    let gap: CGFloat
  }

  private static func better(_ current: SnapCandidate?, difference: CGFloat, gap: CGFloat) -> Bool {
    guard let current else { return true }
    return abs(difference) < abs(current.difference) - 0.01
      || (abs(difference) - abs(current.difference) < 0.01 && gap < current.gap)
  }

  static func snapToGuides(
    _ moving: CGRect, others: [CGRect], threshold: CGFloat, near: CGFloat = .infinity
  ) -> SnapResult {
    var bestX: SnapCandidate?
    var bestY: SnapCandidate?
    for other in others {
      let gapY = max(0, other.minY - moving.maxY, moving.minY - other.maxY)
      if gapY <= near {
        for movingEdge in [moving.minX, moving.midX, moving.maxX] {
          for otherEdge in [other.minX, other.midX, other.maxX] {
            let difference = otherEdge - movingEdge
            if abs(difference) <= threshold && better(bestX, difference: difference, gap: gapY) {
              bestX = SnapCandidate(difference: difference, position: otherEdge, box: other, gap: gapY)
            }
          }
        }
      }
      let gapX = max(0, other.minX - moving.maxX, moving.minX - other.maxX)
      if gapX <= near {
        for movingEdge in [moving.minY, moving.midY, moving.maxY] {
          for otherEdge in [other.minY, other.midY, other.maxY] {
            let difference = otherEdge - movingEdge
            if abs(difference) <= threshold && better(bestY, difference: difference, gap: gapX) {
              bestY = SnapCandidate(difference: difference, position: otherEdge, box: other, gap: gapX)
            }
          }
        }
      }
    }
    var result = SnapResult(dx: bestX?.difference ?? 0, dy: bestY?.difference ?? 0)
    let snapped = moving.offsetBy(dx: result.dx, dy: result.dy)
    if let bestX {
      result.guides.append(Guide(axis: "x", pos: bestX.position,
                                from: min(snapped.minY, bestX.box.minY), to: max(snapped.maxY, bestX.box.maxY)))
    }
    if let bestY {
      result.guides.append(Guide(axis: "y", pos: bestY.position,
                                from: min(snapped.minX, bestY.box.minX), to: max(snapped.maxX, bestY.box.maxX)))
    }
    return result
  }

  static func alignFrames(
    _ frames: [String: BoardEditFrame], mode: String, order: [String]? = nil
  ) -> [String: BoardEditFrame] {
    // Web's stable sort keeps active-item order when the starting edges match.
    let ids = order ?? frames.keys.sorted()
    let boxes = frames.mapValues(frameBounds)
    guard let all = unionBounds(Array(boxes.values)) else { return [:] }
    var result: [String: BoardEditFrame] = [:]
    func move(_ id: String, dx: CGFloat, dy: CGFloat) {
      guard var frame = frames[id] else { return }
      frame.x = round(frame.x + dx)
      frame.y = round(frame.y + dy)
      result[id] = frame
    }
    if mode == "hspace" || mode == "vspace" {
      guard ids.count >= 3 else { return [:] }
      let horizontal = mode == "hspace"
      let sorted = ids.sorted {
        guard let left = boxes[$0], let right = boxes[$1] else { return false }
        return horizontal ? left.minX < right.minX : left.minY < right.minY
      }
      let total = boxes.values.reduce(0) { $0 + (horizontal ? $1.width : $1.height) }
      let gap = ((horizontal ? all.width : all.height) - total) / CGFloat(ids.count - 1)
      var cursor = horizontal ? all.minX : all.minY
      for id in sorted {
        guard let box = boxes[id] else { continue }
        move(id, dx: horizontal ? cursor - box.minX : 0, dy: horizontal ? 0 : cursor - box.minY)
        cursor += (horizontal ? box.width : box.height) + gap
      }
      return result
    }
    for id in ids {
      guard let box = boxes[id] else { continue }
      switch mode {
      case "left": move(id, dx: all.minX - box.minX, dy: 0)
      case "right": move(id, dx: all.maxX - box.maxX, dy: 0)
      case "hcenter": move(id, dx: all.midX - box.midX, dy: 0)
      case "top": move(id, dx: 0, dy: all.minY - box.minY)
      case "bottom": move(id, dx: 0, dy: all.maxY - box.maxY)
      case "vcenter": move(id, dx: 0, dy: all.midY - box.midY)
      default: break
      }
    }
    return result
  }
}
