import CoreGraphics

enum BoardWidgetResize {
  static func drag(_ item: JSON, frame: BoardEditFrame, point: CGPoint, edge: String,
                   previous: String?) -> (frame: BoardEditFrame, size: String) {
    let local = BoardEditGeometry.toLocal(point, frame: frame)
    let w = edge == "e" ? max(40, local.x - frame.x)
      : edge == "w" ? max(40, frame.x + frame.w - local.x) : frame.w
    let h = edge == "s" ? max(40, local.y - frame.y) : frame.h
    let size = BoardWidgetRules.pickWidgetSize(kind: item["content"]["kind"].string, liveW: w, liveH: h,
                                              previous: previous ?? BoardDisplay.widgetSize(item),
                                              axis: edge == "s" ? "y" : "x")
    return (frameForSize(item, frame: frame, size: size, edge: edge), size)
  }

  static func frameForSize(_ item: JSON, frame: BoardEditFrame, size: String, edge: String) -> BoardEditFrame {
    guard let base = BoardDisplay.widgetSizes[size] else { return frame }
    let scale = BoardEditGeometry.widgetScale(item)
    var next = frame
    next.w = BoardEditGeometry.round(CGFloat(base[0]) * scale)
    next.h = BoardEditGeometry.round(CGFloat(base[1]) * scale)
    if edge == "w" { next.x = frame.x + frame.w - next.w }
    return BoardEditGeometry.keepAnchor(frame, next, anchor: edge)
  }

  static func accessibleSizes(_ item: JSON) -> [(size: String, edge: String)] {
    let current = BoardDisplay.widgetSize(item)
    let edges = BoardWidgetRules.edgeHandles(item)
    var choices: [(String, String)] = []
    if edges.contains("e") { choices.append((current == "S" ? "M" : "S", "e")) }
    if edges.contains("s") { choices.append((current == "M" ? "L" : "M", "s")) }
    return choices
  }

  static func title(_ size: String) -> String {
    switch size {
    case "M": "中号"
    case "L": "大号"
    default: "小号"
    }
  }
}
