import CoreGraphics
import Foundation

/// Stroke geometry from board.js and board-geometry.js at 3d5a2e4.
enum BoardDrawingGeometry {
  static func simplify(_ points: [CGPoint], epsilon: CGFloat = 1.5) -> [CGPoint] {
    guard points.count >= 3 else { return points }
    var pending = [0...(points.count - 1)]
    var kept: [CGPoint] = []
    // Visit the left segment first, matching the web recursion without using the call stack.
    while let range = pending.popLast() {
      let start = points[range.lowerBound]
      let end = points[range.upperBound]
      let dx = end.x - start.x
      let dy = end.y - start.y
      let length = hypot(dx, dy)
      let divisor: CGFloat = length == 0 ? 1 : length
      var maximumDistance: CGFloat = 0
      var split = range.lowerBound
      for index in (range.lowerBound + 1)..<range.upperBound {
        let point = points[index]
        let distance = abs(dy * point.x - dx * point.y + end.x * start.y - end.y * start.x) / divisor
        if distance > maximumDistance {
          maximumDistance = distance
          split = index
        }
      }
      if maximumDistance > epsilon {
        pending.append(split...range.upperBound)
        pending.append(range.lowerBound...split)
      } else {
        kept.append(start)
      }
    }
    kept.append(points[points.count - 1])
    return kept
  }

  /// The drawing gesture supplies at least two points before saving a stroke.
  static func finalizeStroke(_ points: [CGPoint], limit: Int = 1000) -> (frame: JSON, points: [CGPoint]) {
    var epsilon: CGFloat = 0.35
    var simplified = simplify(points, epsilon: epsilon)
    while simplified.count > limit && epsilon < 8 {
      epsilon *= 1.6
      simplified = simplify(points, epsilon: epsilon)
    }
    if simplified.count > limit {
      let stride = Int(ceil(CGFloat(simplified.count) / CGFloat(limit)))
      simplified = simplified.enumerated().compactMap { index, point in index % stride == 0 ? point : nil }
    }
    let xs = simplified.map(\.x)
    let ys = simplified.map(\.y)
    let x = floor(xs.min()!)
    let y = floor(ys.min()!)
    let width = max(20, ceil(xs.max()! - x))
    let height = max(20, ceil(ys.max()! - y))
    let frame: JSON = .object([
      "x": .number(x), "y": .number(y), "w": .number(width), "h": .number(height), "scale": .number(1),
    ])
    let relative = simplified.map { point in
      CGPoint(x: BoardEditGeometry.round(point.x - x, places: 100),
              y: BoardEditGeometry.round(point.y - y, places: 100))
    }
    return (frame, relative)
  }

  static func segmentDistance(_ a: CGPoint, _ b: CGPoint, _ c: CGPoint, _ d: CGPoint) -> CGFloat {
    let d1 = cross(a, b, c)
    let d2 = cross(a, b, d)
    let d3 = cross(c, d, a)
    let d4 = cross(c, d, b)
    if ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0))
      && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0)) {
      return 0
    }
    return min(pointSegmentDistance(a, c, d), pointSegmentDistance(b, c, d),
               pointSegmentDistance(c, a, b), pointSegmentDistance(d, a, b))
  }

  static func strokeHit(_ item: JSON, from: CGPoint, to: CGPoint, radius: CGFloat) -> Bool {
    let points = item["content"]["points"].array.map { pair in
      CGPoint(x: pair.array[0].number, y: pair.array[1].number)
    }
    guard item["frame"].isNull == false, points.isEmpty == false else { return false }
    let frame = BoardEditFrame(item["frame"])
    func local(_ point: CGPoint) -> CGPoint {
      let rotated = BoardEditGeometry.toLocal(point, frame: frame)
      return CGPoint(x: rotated.x - frame.x, y: rotated.y - frame.y)
    }
    let a = local(from)
    let b = local(to)
    if max(a.x, b.x) < -radius || min(a.x, b.x) > frame.w + radius
      || max(a.y, b.y) < -radius || min(a.y, b.y) > frame.h + radius {
      let xs = points.map(\.x)
      let ys = points.map(\.y)
      if max(a.x, b.x) < xs.min()! - radius || min(a.x, b.x) > xs.max()! + radius
        || max(a.y, b.y) < ys.min()! - radius || min(a.y, b.y) > ys.max()! + radius {
        return false
      }
    }
    for index in points.indices {
      let next = index + 1 < points.count ? points[index + 1] : points[index]
      if segmentDistance(a, b, points[index], next) <= radius { return true }
    }
    return false
  }

  private static func cross(_ a: CGPoint, _ b: CGPoint, _ c: CGPoint) -> CGFloat {
    (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
  }

  private static func pointSegmentDistance(_ point: CGPoint, _ a: CGPoint, _ b: CGPoint) -> CGFloat {
    let dx = b.x - a.x
    let dy = b.y - a.y
    let length = dx * dx + dy * dy
    let t = length == 0 ? 0 : max(0, min(1, ((point.x - a.x) * dx + (point.y - a.y) * dy) / length))
    return hypot(point.x - (a.x + t * dx), point.y - (a.y + t * dy))
  }
}
