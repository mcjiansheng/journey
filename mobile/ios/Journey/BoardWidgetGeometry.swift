import CoreGraphics
import Foundation

enum BoardWidgetGeometry {
  static func hourOf(_ activity: JSON) -> Double? {
    let time = activity["time"]
    guard !time.isNull else { return nil }
    if time["mode"].string == "precise", !time["start"].string.isEmpty {
      let parts = time["start"].string.components(separatedBy: ":")
      guard parts.count >= 2, let hour = Double(parts[0]), let minute = Double(parts[1]) else {
        return nil
      }
      return hour + minute / 60
    }
    return ["morning": 9.5, "afternoon": 15, "evening": 20][time["period"].string]
  }

  static func sky(_ hour: Double?) -> JSON {
    guard let hour else {
      return .object([
        "a": .string("var(--widget-brand-a)"), "b": .string("var(--widget-brand-b)"),
        "orb": .string("#ffffff"),
        "c": .string("#9fb3c8"), "x": .number(78), "y": .number(26), "none": .bool(true),
        "night": .bool(false),
      ])
    }
    let day = min(1, max(0, (hour - 6) / 12))
    let x = 68 + 20 * day
    let y = 26 - 12 * sin(day * .pi)
    let a: String
    let b: String
    let orb: String
    let color: String
    let px: Double
    let py: Double
    let night: Bool
    switch hour {
    case ..<5, 21...:
      (a, b, orb, color, px, py, night) = ("#232a5c", "#0a0e24", "#e8ecff", "#b79cf0", 74, 24, true)
    case ..<8:
      (a, b, orb, color, px, py, night) = ("#a16748", "#6d5aa8", "#fff1c9", "#ffb86b", x, y, false)
    case ..<11:
      (a, b, orb, color, px, py, night) = ("#3a7ba4", "#2c6fbe", "#fff6cf", "#ffcf5c", x, y, false)
    case ..<14:
      (a, b, orb, color, px, py, night) = ("#3d92e2", "#1f5fb4", "#fffbe0", "#5cc0ff", x, y, false)
    case ..<17:
      (a, b, orb, color, px, py, night) = ("#2f7abc", "#9c6938", "#ffe9a8", "#6fd0c0", x, y, false)
    case ..<19.5:
      (a, b, orb, color, px, py, night) = ("#b45d40", "#5d438c", "#ffd9a0", "#ff8a65", x, y, false)
    default:
      (a, b, orb, color, px, py, night) = ("#453f86", "#151a42", "#eef0ff", "#b79cf0", 72, 26, true)
    }
    return .object([
      "a": .string(a), "b": .string(b), "orb": .string(orb), "c": .string(color),
      "x": .number(px), "y": .number(py), "night": .bool(night),
    ])
  }

  static func project(_ points: [[Double]], box: CGRect) -> [[Double]] {
    guard !points.isEmpty else { return [] }
    guard points.count > 1 else { return [[box.midX, box.midY]] }
    let latitude = points.reduce(0) { $0 + $1[1] } / Double(points.count)
    let cosine = cos(latitude * .pi / 180)
    let xy = points.map { [$0[0] * cosine, -$0[1]] }
    let xs = xy.map { $0[0] }
    let ys = xy.map { $0[1] }
    let x0 = xs.min()!
    let x1 = xs.max()!
    let y0 = ys.min()!
    let y1 = ys.max()!
    let rawScale = min(
      x1 - x0 > 0.000001 ? box.width / (x1 - x0) : .infinity,
      y1 - y0 > 0.000001 ? box.height / (y1 - y0) : .infinity)
    let scale = rawScale.isFinite ? rawScale : 0
    return xy.map {
      [box.midX + ($0[0] - (x0 + x1) / 2) * scale, box.midY + ($0[1] - (y0 + y1) / 2) * scale]
    }
  }

  static func geoFit(
    _ points: [[Double]], box: CGRect, width: Double, height: Double,
    maxZoom: Double = 17, singleZoom: Double = 15
  ) -> JSON {
    guard !points.isEmpty else { return .null }
    let xs = points.map { mercX($0[0]) }
    let ys = points.map { mercY($0[1]) }
    let x0 = xs.min()!
    let x1 = xs.max()!
    let y0 = ys.min()!
    let y1 = ys.max()!
    var zoom = singleZoom
    if points.count > 1 && (x1 > x0 || y1 > y0) {
      let fitX = x1 > x0 ? box.width / ((x1 - x0) * 256) : Double.infinity
      let fitY = y1 > y0 ? box.height / ((y1 - y0) * 256) : Double.infinity
      zoom = floor(log2(min(fitX, fitY)))
    }
    zoom = min(maxZoom, max(3, zoom))
    let world = 256 * pow(2, zoom)
    let cx = (x0 + x1) / 2 * world - (box.midX - width / 2)
    let cy = (y0 + y1) / 2 * world - (box.midY - height / 2)
    let n = Double.pi - 2 * Double.pi * cy / world
    return .object([
      "lng": .number(cx / world * 360 - 180),
      "lat": .number(180 / .pi * atan(0.5 * (exp(n) - exp(-n)))), "zoom": .number(zoom),
    ])
  }

  static func geoProject(_ points: [[Double]], view: JSON, width: Double, height: Double)
    -> [[Double]]
  {
    let world = 256 * pow(2, view["zoom"].number)
    let cx = mercX(view["lng"].number) * world
    let cy = mercY(view["lat"].number) * world
    return points.map {
      [mercX($0[0]) * world - cx + width / 2, mercY($0[1]) * world - cy + height / 2]
    }
  }

  static func geoTiles(_ view: JSON, width: Double, height: Double, maxZoom: Double = 18) -> [JSON]
  {
    let zoom = view["zoom"].number
    let z = min(maxZoom, zoom + 1)
    let size = 256 / pow(2, z - zoom)
    let world = 256 * pow(2, zoom)
    let left = mercX(view["lng"].number) * world - width / 2
    let top = mercY(view["lat"].number) * world - height / 2
    let count = Int(pow(2, z))
    var result: [JSON] = []
    var ty = Int(floor(top / size))
    while Double(ty) * size < top + height {
      if ty >= 0 && ty < count {
        var tx = Int(floor(left / size))
        while Double(tx) * size < left + width {
          result.append(
            .object([
              "x": .integer(((tx % count) + count) % count), "y": .integer(ty), "z": .number(z),
              "left": .number(floor(Double(tx) * size - left + 0.5)),
              "top": .number(floor(Double(ty) * size - top + 0.5)), "size": .number(size),
            ]))
          tx += 1
        }
      }
      ty += 1
    }
    return result
  }

  private static func mercX(_ lng: Double) -> Double { (lng + 180) / 360 }
  private static func mercY(_ lat: Double) -> Double {
    let sine = sin(min(85, max(-85, lat)) * .pi / 180)
    return 0.5 - log((1 + sine) / (1 - sine)) / (4 * .pi)
  }

  struct Sketch {
    let angle: Double
    let elements: [Element]
  }
  enum Element {
    case rectangle(Double, Double, Double, Double)
    case park(String)
    case line(String, String, Double)
  }

  static func sketch(_ seed: String, width: Double, height: Double) -> Sketch {
    var state: UInt32 = 0
    // JavaScript's for-of yields code points, then charCodeAt reads the leading UTF-16 unit.
    for scalar in seed.unicodeScalars {
      let unit =
        scalar.value > 0xffff ? UInt32(0xd800 + ((scalar.value - 0x10000) >> 10)) : scalar.value
      state = state &* 31 &+ unit
    }
    func random() -> Double {
      state = state &* 1_664_525 &+ 1_013_904_223
      return Double(state) / 4_294_967_296
    }
    let angle = (random() - 0.5) * 36
    let radius = max(width, height)
    var elements: [Element] = []
    for _ in 0..<9 {
      elements.append(
        .rectangle(
          rounded(random() * width * 1.2 - width * 0.1),
          rounded(random() * height * 1.2 - height * 0.1),
          rounded(26 + random() * 40), rounded(20 + random() * 34)))
    }
    let py = height * (0.15 + random() * 0.2)
    let px = width * (0.55 + random() * 0.25)
    elements.append(.park("M\(fixed(px)) \(fixed(py))c20-14 44-6 50 12s-10 34-30 34-36-30-20-46Z"))
    let riverY = fixed(height * (0.62 + random() * 0.2))
    let riverWidth = rounded(16 + random() * 10)
    elements.append(
      .line(
        "M\(number(-radius)) \(riverY)c\(fixed(radius * 0.6))-30 \(fixed(radius * 0.9)) 34 \(fixed(radius * 3))-10",
        "map-water", riverWidth))
    var gx = -radius
    while gx < radius * 2 {
      let path =
        "M\(fixed(gx)) \(number(-radius))L\(fixed(gx + (random() - 0.5) * 20)) \(number(radius * 2))"
      elements.append(.line(path, "map-road", 3))
      gx += 24 + random() * 16
    }
    var gy = -radius
    while gy < radius * 2 {
      let path =
        "M\(number(-radius)) \(fixed(gy))L\(number(radius * 2)) \(fixed(gy + (random() - 0.5) * 20))"
      elements.append(.line(path, "map-road", 3))
      gy += 26 + random() * 18
    }
    let first =
      "M\(number(-radius)) \(fixed(height * (0.3 + random() * 0.2)))Q\(fixed(width / 2)) \(fixed(height * (0.1 + random() * 0.5))) \(number(radius * 2)) \(fixed(height * (0.4 + random() * 0.2)))"
    elements.append(.line(first, "map-major", 6))
    let second =
      "M\(fixed(width * (0.25 + random() * 0.2))) \(number(-radius))Q\(fixed(width * (0.2 + random() * 0.4))) \(fixed(height / 2)) \(fixed(width * (0.4 + random() * 0.3))) \(number(radius * 2))"
    elements.append(.line(second, "map-major", 6))
    return Sketch(angle: angle, elements: elements)
  }

  static func mapSvg(_ seed: String, width: Double, height: Double) -> String {
    let sketch = sketch(seed, width: width, height: height)
    let w = number(width)
    let h = number(height)
    var result =
      "<rect width=\"\(w)\" height=\"\(h)\" fill=\"var(--map-land)\"/><g transform=\"rotate(\(fixed(sketch.angle, digits: 1)) \(number(width / 2)) \(number(height / 2)))\">"
    for element in sketch.elements {
      switch element {
      case .rectangle(let x, let y, let width, let height):
        result +=
          "<rect x=\"\(number(x))\" y=\"\(number(y))\" width=\"\(number(width))\" height=\"\(number(height))\" rx=\"5\" fill=\"var(--map-block)\"/>"
      case .park(let path): result += "<path d=\"\(path)\" fill=\"var(--map-park)\"/>"
      case .line(let path, let color, let width):
        let river = color == "map-water"
        let road = color == "map-road"
        result += "<path d=\"\(path)\" stroke=\"var(--\(color))\" stroke-width=\"\(number(width))\""
        if !road { result += " fill=\"none\"" }
        if river { result += " stroke-linecap=\"round\"" }
        result += "/>"
      }
    }
    return
      "<svg class=\"map-bg\" viewBox=\"0 0 \(w) \(h)\" preserveAspectRatio=\"xMidYMid slice\">\(result)</g></svg>"
  }

  static func fixed(_ value: Double, digits: Int = 0) -> String {
    String(
      format: "%.*f", locale: Locale(identifier: "en_US_POSIX"), digits, value == 0 ? 0 : value)
  }
  private static func rounded(_ value: Double) -> Double { Double(fixed(value))! }
  private static func number(_ value: Double) -> String {
    if value == 0 { return "0" }
    return value.rounded() == value
      ? String(format: "%.0f", locale: Locale(identifier: "en_US_POSIX"), value) : String(value)
  }
}
