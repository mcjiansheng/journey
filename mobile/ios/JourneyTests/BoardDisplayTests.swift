import CoreGraphics
import SwiftUI
import Testing
import UIKit

@testable import Journey

struct BoardDisplayTests {
  private static let viewportFunctions = [
    "toWorld", "toScreen", "contentBounds", "center", "visibleArea", "topZ", "bottomZ",
  ]
  private static let displayFunctions = [
    "noteColor", "strokeLook", "pathD", "framesFor", "variantsFor", "ratioValue",
    "galleryFrameSize", "itemRotation",
  ]

  @Test(arguments: viewportFunctions + displayFunctions)
  func geometryMatchesWeb(_ function: String) throws {
    let file = try Fixtures.load("board-geometry")
    let cases = Fixtures.cases(file, function)
    try #require(!cases.isEmpty)
    for example in cases {
      let result = evaluate(function, example.args)
      #expect(Fixtures.same(example.result, result), "\(function) \(example.args)")
    }
  }

  @Test func colorsAndStylesMatchWeb() throws {
    let web = try Fixtures.load("board-geometry")["constants"]
    #expect(web["DEFAULT_ZOOM"].number == Double(BoardViewport.defaultZoom))
    #expect(web["HL_OPACITY"].number == BoardDisplay.highlighterOpacity)
    #expect(web["HL_WIDTH"].number == Double(BoardDisplay.highlighterWidth))
    #expect(web["PEN"] == cssVariables(BoardDisplay.pen))
    #expect(web["HL"] == cssVariables(BoardDisplay.highlighter))
    #expect(web["NOTE"] == cssVariables(BoardDisplay.note))
    #expect(web["NOTE_NAMES"] == .object(BoardDisplay.noteNames.mapValues(JSON.string)))
    #expect(web["STYLE_VARIANTS"] == .object(BoardDisplay.styleVariants.mapValues(list)))
    #expect(web["IMAGE_FRAMES"] == list(BoardDisplay.imageFrames))
    #expect(web["MAP_STYLES"] == list(BoardDisplay.mapStyles))
    #expect(web["COLORABLE_TYPES"] == .array(BoardDisplay.colorableTypes.map(JSON.string)))
    #expect(web["GALLERY_PADDING"] == .object(BoardDisplay.galleryInsets.mapValues { .array($0.map(JSON.integer)) }))
  }

  @MainActor @Test func actualColorsMatchEverySharedCSSColorCase() throws {
    let file = try Fixtures.load("board-geometry")
    let cases = Fixtures.cases(file, "cssColor", module: "tokens")
    #expect(cases.count == 68)
    let colorSpace = try #require(CGColorSpace(name: CGColorSpace.sRGB))
    for example in cases {
      let variable = example.args[0].string
      try #require(variable.hasPrefix("var(--") && variable.hasSuffix(")"))
      let token = String(variable.dropFirst(6).dropLast())
      let palette = DesignTokens.palette(example.args[1].string)
      let traits = UITraitCollection(userInterfaceStyle: example.args[2].string == "dark" ? .dark : .light)
      let resolved = UIColor(palette.boardColor(token)).resolvedColor(with: traits)
      let rgb = try #require(resolved.cgColor.converted(to: colorSpace, intent: .defaultIntent, options: nil))
      let components = try #require(rgb.components)
      let channels = components.prefix(3).map { Int(($0 * 255).rounded()) }
      let hex = "#" + channels.map { String(format: "%02x", $0) }.joined()
      #expect(hex == example.result.string, "\(variable) \(example.args[1].string) \(example.args[2].string)")
    }
  }

  @Test func widgetSizesMatchEverySharedCaseAndConstant() throws {
    let file = try Fixtures.load("board-widgets")
    let cases = Fixtures.cases(file, "widgetSize")
    #expect(cases.count == 30)
    for example in cases {
      #expect(BoardDisplay.widgetSize(example.args[0]) == example.result.string, "widgetSize \(example.args)")
    }
    #expect(file["constants"]["WIDGET_SIZES"] == .object(BoardDisplay.widgetSizes.mapValues {
      .array($0.map(JSON.integer))
    }))
    #expect(file["constants"]["WIDGET_KINDS"] == .object(BoardDisplay.widgetKinds.mapValues {
      .array($0.map(JSON.string))
    }))
  }

  @Test func displaySkipsLinkShapeAndDeletedItemsAndOrdersStrokesWithStickers() {
    func item(_ id: String, _ type: String, _ z: Double, deleted: Bool = false) -> JSON {
      .object([
        "id": .string(id), "content": .object(["type": .string(type)]), "z": .number(z),
        "state": .string(deleted ? "deleted" : "active"),
      ])
    }
    let items = [
      item("ink-over", "stroke", 7), item("old-text", "text", 1, deleted: true),
      item("note", "note", 3), item("link", "link", 2), item("shape", "shape", 4),
      item("ink-under", "stroke", -1), item("future", "future-type", 2), item("emoji", "emoji", 3),
    ]
    let display = BoardDisplay.arrangedItems(items)
    #expect(display.map(\.id) == ["ink-under", "future", "note", "emoji", "ink-over"])
  }

  @Test func zoomClampsAndKeepsTheWorldPointUnderTheAnchor() {
    let view = BoardViewport(x: 25, y: -60, k: 0.8)
    let anchor = CGPoint(x: 124, y: 217)
    let near = view.zoomed(to: 15, around: anchor)
    let far = view.zoomed(to: 0.01, around: anchor)
    #expect(near.k == 3)
    #expect(far.k == 0.15)
    for viewport in [near, far] {
      let point = viewport.toScreen(view.toWorld(anchor))
      #expect(abs(point.x - anchor.x) < 1e-9)
      #expect(abs(point.y - anchor.y) < 1e-9)
    }
  }

  private func evaluate(_ name: String, _ args: [JSON]) -> JSON {
    func argument(_ i: Int) -> JSON { args.indices.contains(i) ? args[i] : .null }
    let a = argument(0)
    let b = argument(1)
    switch name {
    case "toScreen": return point(viewport(b).toScreen(point(a)))
    case "toWorld": return point(viewport(b).toWorld(point(a)))
    case "contentBounds": return BoardViewport.contentBounds(a.array).map(rectangle) ?? .null
    case "center":
      let screen = b.isNull ? CGSize(width: 1200, height: 800) : size(b)
      let maxZoom = argument(3).isNull ? 1 : argument(3).number
      return viewport(BoardViewport.center(a.array, viewport: screen, insets: insets(argument(2)), maxZoom: maxZoom))
    case "visibleArea": return rectangle(BoardViewport.visibleArea(size(a), insets: insets(b)))
    case "topZ": return .number(BoardViewport.topZ(a.array))
    case "bottomZ": return .number(BoardViewport.bottomZ(a.array))
    case "noteColor": return .string(BoardDisplay.noteColor(a.string))
    case "strokeLook":
      let width = argument(2)
      let look = BoardDisplay.strokeLook(tool: a.string, color: b.string, size: width.isNull ? nil : width.number)
      return .object(["stroke": .string("var(--\(look.token))"), "width": .number(look.width), "opacity": .number(look.opacity)])
    case "pathD":
      let points = a.array.map { CGPoint(x: $0.array[0].number, y: $0.array[1].number) }
      return .string(BoardStrokePath(points).pathD)
    case "framesFor": return BoardDisplay.framesFor(a).map(list) ?? .null
    case "variantsFor": return BoardDisplay.variantsFor(a).map(list) ?? .null
    case "ratioValue": return .number(BoardDisplay.ratioValue(a.string))
    case "galleryFrameSize":
      return size(BoardDisplay.galleryFrameSize(a.number, ratio: b.string, frameStyle: argument(2).string))
    case "itemRotation": return .number(BoardDisplay.itemRotation(a))
    default: Issue.record("未接入共享用例 \(name)"); return .null
    }
  }

  private func viewport(_ json: JSON) -> BoardViewport {
    BoardViewport(x: json["x"].number, y: json["y"].number, k: json["k"].number)
  }

  private func viewport(_ view: BoardViewport) -> JSON {
    .object(["x": .number(view.x), "y": .number(view.y), "k": .number(view.k)])
  }

  private func point(_ json: JSON) -> CGPoint { CGPoint(x: json["x"].number, y: json["y"].number) }
  private func point(_ p: CGPoint) -> JSON { .object(["x": .number(p.x), "y": .number(p.y)]) }
  private func size(_ json: JSON) -> CGSize { CGSize(width: json["w"].number, height: json["h"].number) }
  private func size(_ s: CGSize) -> JSON { .object(["w": .number(s.width), "h": .number(s.height)]) }

  private func rectangle(_ rect: CGRect) -> JSON {
    .object(["x": .number(rect.minX), "y": .number(rect.minY), "w": .number(rect.width), "h": .number(rect.height)])
  }

  private func insets(_ json: JSON) -> BoardViewport.Insets {
    .init(left: json["left"].number, right: json["right"].number,
          top: json["top"].number, bottom: json["bottom"].number)
  }

  private func list(_ rows: [[String]]) -> JSON { .array(rows.map { .array($0.map(JSON.string)) }) }

  private func cssVariables(_ tokens: [String: String]) -> JSON {
    .object(tokens.mapValues { .string("var(--\($0))") })
  }
}
