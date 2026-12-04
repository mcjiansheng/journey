import SwiftUI

/// The generated map uses M/L/C/S/Q/Z commands. Keeping their coordinates rounded
/// matches the sketch markup consumed by the web client.
enum BoardWidgetMapPath {
  static func path(_ source: String) -> Path {
    let regex = try! NSRegularExpression(
      pattern: #"[A-Za-z]|[-+]?(?:\d*\.\d+|\d+)(?:[eE][-+]?\d+)?"#)
    let tokens = regex.matches(in: source, range: NSRange(source.startIndex..., in: source)).map {
      (source as NSString).substring(with: $0.range)
    }
    var i = 0
    var command = ""
    var current = CGPoint.zero
    var start = CGPoint.zero
    var control: CGPoint?
    var result = Path()
    func point(_ relative: Bool) -> CGPoint {
      let point = CGPoint(x: Double(tokens[i])!, y: Double(tokens[i + 1])!)
      i += 2
      return relative ? CGPoint(x: point.x + current.x, y: point.y + current.y) : point
    }
    while i < tokens.count {
      if tokens[i].first?.isLetter == true {
        command = tokens[i]
        i += 1
      }
      let relative = command == command.lowercased()
      switch command.uppercased() {
      case "M":
        current = point(relative)
        result.move(to: current)
        start = current
        control = nil
        command = relative ? "l" : "L"
      case "L":
        current = point(relative)
        result.addLine(to: current)
        control = nil
      case "C":
        let a = point(relative)
        let b = point(relative)
        let end = point(relative)
        result.addCurve(to: end, control1: a, control2: b)
        current = end
        control = b
      case "S":
        let a = control.map { CGPoint(x: current.x * 2 - $0.x, y: current.y * 2 - $0.y) } ?? current
        let b = point(relative)
        let end = point(relative)
        result.addCurve(to: end, control1: a, control2: b)
        current = end
        control = b
      case "Q":
        let a = point(relative)
        let end = point(relative)
        result.addQuadCurve(to: end, control: a)
        current = end
        control = nil
      case "Z":
        result.closeSubpath()
        current = start
        control = nil
        command = ""
      default: return result
      }
    }
    return result
  }
}
