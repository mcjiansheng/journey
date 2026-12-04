import SwiftUI

struct BoardStrokePath {
  private enum Command {
    case move(CGPoint)
    case line(CGPoint)
    case relativeLine(CGPoint)
    case quad(CGPoint, CGPoint)
  }

  private let commands: [Command]

  init(item: JSON) {
    self.init(item["content"]["points"].array.compactMap { value -> CGPoint? in
      let pair = value.array
      guard pair.count == 2 else { return nil }
      return CGPoint(x: pair[0].number, y: pair[1].number)
    })
  }

  init(_ points: [CGPoint]) {
    guard let first = points.first, let last = points.last else {
      commands = []
      return
    }
    var result: [Command] = [.move(first)]
    if points.count == 1 {
      result.append(.relativeLine(CGPoint(x: 0.01, y: 0)))
    } else {
      for index in 1..<(points.count - 1) {
        let point = points[index]
        let next = points[index + 1]
        result.append(.quad(point, CGPoint(x: (point.x + next.x) / 2, y: (point.y + next.y) / 2)))
      }
      result.append(.line(last))
    }
    commands = result
  }

  var path: Path {
    var path = Path()
    for command in commands {
      switch command {
      case .move(let p): path.move(to: p)
      case .line(let p): path.addLine(to: p)
      case .relativeLine(let delta):
        if let p = path.currentPoint {
          path.addLine(to: CGPoint(x: p.x + delta.x, y: p.y + delta.y))
        }
      case .quad(let control, let end): path.addQuadCurve(to: end, control: control)
      }
    }
    return path
  }

  var pathD: String {
    commands.map { command in
      switch command {
      case .move(let p): "M" + Self.pair(p)
      case .line(let p): "L" + Self.pair(p)
      case .relativeLine(let p): "l" + Self.pair(p)
      case .quad(let control, let end): "Q" + Self.pair(control) + " " + Self.pair(end)
      }
    }.joined()
  }

  private static func pair(_ point: CGPoint) -> String {
    func number(_ value: CGFloat) -> String {
      let text = String(Double(value))
      if value == 0 { return "0" }
      return text.hasSuffix(".0") ? String(text.dropLast(2)) : text
    }
    return "\(number(point.x)) \(number(point.y))"
  }
}
