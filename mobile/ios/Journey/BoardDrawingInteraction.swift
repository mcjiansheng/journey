import SwiftUI

enum BoardCanvasTool: String {
  case select, text, marquee, pen, highlighter, eraser

  var drawsStroke: Bool { self == .pen || self == .highlighter }
  var isDrawing: Bool { drawsStroke || self == .eraser }
}

struct BoardDrawingOptions {
  var penColor = "default"
  var penSize = 4
  var highlighterColor = "yellow"

  func ink(for tool: BoardCanvasTool) -> BoardDrawingInk {
    let color = tool == .highlighter ? highlighterColor : penColor
    let size = tool == .highlighter ? BoardDisplay.highlighterWidth : CGFloat(penSize)
    return BoardDrawingInk(tool: tool, color: color, size: size)
  }
}

struct BoardDrawingInk {
  let tool: BoardCanvasTool
  let color: String
  let size: CGFloat

  var look: (token: String, width: CGFloat, opacity: Double) {
    BoardDisplay.strokeLook(tool: tool.rawValue, color: color, size: size)
  }

  func item(for points: [CGPoint]) -> JSON {
    let stroke = BoardDrawingGeometry.finalizeStroke(points)
    return .object([
      "frame": stroke.frame,
      "content": .object([
        "type": .string("stroke"), "tool": .string(tool.rawValue),
        "points": .array(stroke.points.map { .array([.number($0.x), .number($0.y)]) }),
      ]),
      "style": .object(["color": .string(color), "size": .number(size)]),
    ])
  }
}

struct BoardDrawingInteraction {
  enum Result {
    case handled
    case draw([CGPoint])
    case erase([String])
  }

  static let eraserRadius: CGFloat = 10
  private(set) var eraserLocation: CGPoint?
  private(set) var erased: Set<String> = []
  private(set) var cursor: CGPoint?
  private(set) var vertices: [CGPoint] = []
  private var tapStart: CGPoint?
  private var samples: [CGPoint] = []
  private var eraseIDs: [String] = []

  var draft: [CGPoint] { cursor == nil ? samples : vertices }

  mutating func togglePoints(in stage: CGSize) {
    if cursor == nil {
      cursor = CGPoint(x: stage.width / 2, y: stage.height / 2)
    } else {
      stopPoints()
    }
  }

  mutating func stopPoints() {
    cursor = nil
    vertices.removeAll()
    tapStart = nil
  }

  mutating func mark(in viewport: BoardViewport) {
    guard let cursor else { return }
    let point = viewport.toWorld(cursor)
    if vertices.last != point { vertices.append(point) }
  }

  mutating func moveCursor(by delta: CGSize, in stage: CGSize) {
    guard let cursor else { return }
    self.cursor = CGPoint(
      x: min(stage.width, max(0, cursor.x + delta.width)),
      y: min(stage.height, max(0, cursor.y + delta.height)))
  }

  mutating func finishPoints() -> [CGPoint] {
    defer { stopPoints() }
    return vertices
  }

  mutating func cancelDrag() {
    samples.removeAll()
    eraseIDs.removeAll()
    erased.removeAll()
    eraserLocation = nil
    tapStart = nil
  }

  mutating func handle(
    _ event: BoardStageInput.Event, tool: BoardCanvasTool, viewport: BoardViewport, items: [JSON]
  ) -> Result? {
    guard tool.isDrawing else { return nil }
    switch event {
    case .began(let point):
      if cursor != nil {
        tapStart = point
      } else if tool == .eraser {
        erase(at: point, viewport: viewport, items: items)
      } else {
        samples = [viewport.toWorld(point)]
      }
    case .moved(let point, let coalesced):
      if let start = tapStart, hypot(point.x - start.x, point.y - start.y) >= 8 {
        tapStart = nil
      } else if eraserLocation != nil {
        erase(at: point, viewport: viewport, items: items)
      } else if !samples.isEmpty {
        samples.append(contentsOf: (coalesced.isEmpty ? [point] : coalesced).map(viewport.toWorld))
      }
    case .ended(let point):
      defer { cancelDrag() }
      if let start = tapStart, hypot(point.x - start.x, point.y - start.y) < 8 {
        cursor = point
        mark(in: viewport)
      } else if eraserLocation != nil {
        erase(at: point, viewport: viewport, items: items)
        return .erase(eraseIDs)
      } else if samples.count >= 2 {
        return .draw(samples)
      }
    case .hold:
      return .handled
    case .pinchBegan, .pinch, .pinchEnded, .cancelled:
      return nil
    }
    return .handled
  }

  private mutating func erase(at point: CGPoint, viewport: BoardViewport, items: [JSON]) {
    let to = viewport.toWorld(point)
    let from = eraserLocation.map(viewport.toWorld) ?? to
    eraserLocation = point
    for item in items where !erased.contains(item.id) && Self.canErase(item) {
      let style = item["style"]
      let look = BoardDisplay.strokeLook(
        tool: item["content"]["tool"].string, color: style["color"].string,
        size: style["size"].isNull ? nil : style["size"].number)
      let radius = Self.eraserRadius / viewport.k + look.width / 2
      if BoardDrawingGeometry.strokeHit(item, from: from, to: to, radius: radius) {
        erased.insert(item.id)
        eraseIDs.append(item.id)
      }
    }
  }

  static func canErase(_ item: JSON) -> Bool {
    item["content"]["type"].string == "stroke" && !BoardEditContent.isLocked(item)
  }
}

struct BoardDrawingOverlay: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.colorScheme) private var colorScheme

  let drawing: BoardDrawingInteraction
  let ink: BoardDrawingInk
  let viewport: BoardViewport

  var body: some View {
    ZStack(alignment: .topLeading) {
      if !drawing.draft.isEmpty {
        let look = ink.look
        let points = drawing.draft.map(viewport.toScreen)
        BoardStrokePath(points).path.stroke(
          palette.boardColor(look.token).opacity(look.opacity),
          style: StrokeStyle(lineWidth: look.width * viewport.k, lineCap: .round, lineJoin: .round))
          .blendMode(ink.tool == .highlighter ? (colorScheme == .dark ? .screen : .multiply) : .normal)
      }
      if let eraser = drawing.eraserLocation {
        let diameter = BoardDrawingInteraction.eraserRadius * 2
        Circle().strokeBorder(palette.text, lineWidth: 1.5)
          .background(Circle().fill(palette.background.opacity(0.35)))
          .frame(width: diameter, height: diameter)
          .position(eraser)
      }
      if let cursor = drawing.cursor {
        Image(systemName: "scope")
          .font(.title3.weight(.semibold))
          .foregroundStyle(palette.accent)
          .padding(4)
          .background(palette.surface, in: Circle())
          .position(cursor)
      }
    }
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }
}

/// Give VoiceOver a standard button action while the eraser is selected.
struct BoardStrokeEraserAccessibility: ViewModifier {
  let enabled: Bool
  let item: JSON
  let erase: () -> Void

  @ViewBuilder func body(content: Content) -> some View {
    if enabled {
      content.accessibilityRepresentation {
        Button(action: erase) { Text(BoardEditContent.label(item)) }
          .accessibilityHint("双击擦除")
          .accessibilityIdentifier("board.item." + item.id)
      }
    } else {
      content
    }
  }
}
