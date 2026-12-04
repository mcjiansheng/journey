import CoreGraphics
import Testing

@testable import Journey

struct BoardEditGeometryTests {
  private static let functions = [
    "scaled", "keepAnchor", "toLocal", "rotatePoint", "normalizeAngle", "frameCenter",
    "frameCorners", "frameBounds", "unionBounds", "groupBounds", "intersects", "contains",
    "overlapShare", "inSection", "rectFrom", "handleAngle", "snapAngle", "rotateFrames",
    "snapToGuides", "alignFrames", "scaleStrokePoints",
  ]

  @Test(arguments: functions)
  func geometryMatchesEverySharedWebCase(_ function: String) throws {
    let cases = Fixtures.cases(try Fixtures.load("board-geometry"), function)
    try #require(cases.isEmpty == false)
    for example in cases {
      #expect(Fixtures.same(example.result, evaluate(function, example.args)), "\(function) \(example.args)")
    }
  }

  @Test func widgetScaleMatchesEverySharedWebCase() throws {
    let cases = Fixtures.cases(try Fixtures.load("board-widgets"), "widgetScale")
    try #require(cases.isEmpty == false)
    for example in cases {
      #expect(Fixtures.same(example.result, .number(BoardEditGeometry.widgetScale(example.args[0]))))
    }
  }

  @Test func groupRotationKeepsSizesAndWrapsNegativeAngles() throws {
    let frame = BoardEditFrame(x: -40, y: -20, w: 80, h: 40, rotation: 170, scale: 2)
    let result = BoardEditGeometry.rotateFrames(["one": frame], center: .zero, delta: 30)
    let rotated = try #require(result["one"])
    #expect(rotated.center == .zero)
    #expect(rotated.rotation == -160)
    #expect(rotated.w == 80 && rotated.h == 40 && rotated.scale == 2)
  }

  @Test func rectangleAllowsZeroAreaAndReverseNegativeCorners() {
    #expect(BoardEditGeometry.rectFrom(CGPoint(x: -5, y: 8), CGPoint(x: -5, y: -2))
      == CGRect(x: -5, y: -2, width: 0, height: 10))
  }

  @Test func groupBoundsIncludesRotatedNegativeFrameAndEmptyGroups() throws {
    #expect(BoardEditGeometry.groupBounds([]) == nil)
    let frame = BoardEditFrame(x: -60, y: -20, w: 80, h: 40, rotation: 90)
    let bounds = try #require(BoardEditGeometry.groupBounds([frame]))
    #expect(abs(bounds.minX + 40) < 1e-9)
    #expect(abs(bounds.minY + 40) < 1e-9)
    #expect(abs(bounds.width - 40) < 1e-9)
    #expect(abs(bounds.height - 80) < 1e-9)
  }

  @Test func snapIgnoresTargetsBeyondTheNearbyLimit() {
    let moving = CGRect(x: 10, y: 10, width: 40, height: 40)
    let result = BoardEditGeometry.snapToGuides(
      moving, others: [CGRect(x: 13, y: 400, width: 40, height: 40)], threshold: 6, near: 240)
    #expect(result == BoardEditGeometry.SnapResult())
  }

  @Test func snapChoosesNearestTargetWhenCorrectionsTie() throws {
    let result = BoardEditGeometry.snapToGuides(
      CGRect(x: 0, y: 0, width: 10, height: 10),
      others: [CGRect(x: 2, y: 100, width: 10, height: 10),
               CGRect(x: 2, y: 30, width: 10, height: 10)], threshold: 4)
    #expect(result.dx == 2)
    let guide = try #require(result.guides.first)
    #expect(guide.axis == "x" && guide.from == 0 && guide.to == 40)
  }

  @Test func snapIncludesTheExactThresholdAndSpansTheShiftedBox() throws {
    let result = BoardEditGeometry.snapToGuides(
      CGRect(x: 0, y: 0, width: 10, height: 10),
      others: [CGRect(x: 16, y: 30, width: 10, height: 10)], threshold: 6)
    #expect(result.dx == 6)
    let guide = try #require(result.guides.first)
    #expect(guide.pos == 16 && guide.from == 0 && guide.to == 40)
  }

  @Test func cornerAndSideResizeKeepRotatedOppositeAnchor() {
    let frame = BoardEditFrame(x: 20, y: 10, w: 200, h: 160, rotation: 35)
    let item: JSON = .object(["content": .object(["type": .string("note")])])
    let point = BoardEditGeometry.rotatePoint(CGPoint(x: 320, y: 250), center: frame.center, degrees: frame.rotation)
    let resized = BoardEditGeometry.cornerResize(item, frame: frame, point: point, anchor: "se")
    let before = BoardEditGeometry.frameCorners(frame)[0]
    let after = BoardEditGeometry.frameCorners(resized)[0]
    #expect(abs(before.x - after.x) <= 0.051)
    #expect(abs(before.y - after.y) <= 0.051)
    let side = BoardEditGeometry.sideResize(item, frame: frame, point: point, side: "e")
    #expect(side.w == 300)
    #expect(side.h == 160)
  }

  @Test func groupScalingUsesEachItemsLimitsAndCenters() throws {
    let note = BoardEditFrame(x: 0, y: 0, w: 200, h: 200)
    let emoji = BoardEditFrame(x: 400, y: 0, w: 80, h: 80)
    let frames = ["note": note, "emoji": emoji]
    let items: [String: JSON] = [
      "note": .object(["content": .object(["type": .string("note")])]),
      "emoji": .object(["content": .object(["type": .string("emoji")])]),
    ]
    let bounds = try #require(BoardEditGeometry.groupBounds(Array(frames.values)))
    let result = BoardEditGeometry.groupScale(frames, items: items, bounds: bounds,
                                            fixed: .zero, point: CGPoint(x: 960, y: 400))
    #expect(result["note"]?.rect == CGRect(x: 0, y: 0, width: 400, height: 400))
    #expect(result["emoji"]?.rect == CGRect(x: 800, y: 0, width: 160, height: 160))
  }

  @Test func textScaleRoundsTheBinaryValueLikeToFixed() {
    let frame = BoardEditFrame(x: 0, y: 0, w: 100, h: 100)
    let item: JSON = .object(["content": .object(["type": .string("text")])])
    let belowTie = BoardEditGeometry.scaled(item, frame, frame.rect.size, 1.0005, 1.0005)
    let exactTie = BoardEditGeometry.scaled(item, frame, frame.rect.size, 1.0625, 1.0625)
    #expect(belowTie.scale == 1)
    #expect(exactTie.scale == 1.063)
  }

  @Test func framePreservesOptionalFieldsAndJavaScriptNegativeRounding() {
    let original: JSON = .object(["x": .number(-0.5), "y": .number(0), "w": .number(10), "h": .number(10)])
    let frame = BoardEditFrame(original)
    #expect(frame.json == original)
    #expect(frame.rotation == 0 && frame.scale == 1)
    #expect(BoardEditGeometry.round(-0.5) == 0)
    #expect(BoardEditGeometry.round(-1.5) == -1)
  }

  private func point(_ json: JSON) -> CGPoint {
    CGPoint(x: json["x"].number, y: json["y"].number)
  }

  private func box(_ json: JSON) -> CGRect { BoardEditFrame(json).rect }
  private func pointJSON(_ point: CGPoint) -> JSON {
    .object(["x": .number(point.x), "y": .number(point.y)])
  }
  private func boxJSON(_ box: CGRect?) -> JSON {
    guard let box else { return .null }
    return .object(["x": .number(box.minX), "y": .number(box.minY),
                    "w": .number(box.width), "h": .number(box.height)])
  }
  private func frames(_ json: JSON) -> [String: BoardEditFrame] {
    json.dictionary.mapValues(BoardEditFrame.init)
  }
  private func framesJSON(_ frames: [String: BoardEditFrame]) -> JSON {
    .object(frames.mapValues(\.json))
  }

  private func evaluate(_ function: String, _ a: [JSON]) -> JSON {
    typealias G = BoardEditGeometry
    switch function {
    case "scaled":
      return G.scaled(a[0], BoardEditFrame(a[1]), CGSize(width: a[2]["w"].number, height: a[2]["h"].number),
                      a[3].number, a[4].number, anchor: a.count > 5 ? a[5].string : "se").json
    case "keepAnchor": return G.keepAnchor(BoardEditFrame(a[0]), BoardEditFrame(a[1]), anchor: a[2].string).json
    case "toLocal": return pointJSON(G.toLocal(point(a[0]), frame: BoardEditFrame(a[1])))
    case "rotatePoint": return pointJSON(G.rotatePoint(point(a[0]), center: point(a[1]), degrees: a[2].number))
    case "normalizeAngle": return .number(G.normalizeAngle(a[0].number))
    case "frameCenter": return pointJSON(G.frameCenter(BoardEditFrame(a[0])))
    case "frameCorners": return .array(G.frameCorners(BoardEditFrame(a[0])).map(pointJSON))
    case "frameBounds": return boxJSON(G.frameBounds(BoardEditFrame(a[0])))
    case "unionBounds": return boxJSON(G.unionBounds(a[0].array.map(box)))
    case "groupBounds": return boxJSON(G.groupBounds(a[0].array.map(BoardEditFrame.init)))
    case "intersects": return .bool(G.intersects(box(a[0]), box(a[1])))
    case "contains": return .bool(G.contains(box(a[0]), box(a[1])))
    case "overlapShare": return .number(G.overlapShare(box(a[0]), box(a[1])))
    case "inSection":
      return .bool(G.inSection(BoardEditFrame(a[0]), bounds: box(a[1]), isSection: a.count > 2 && a[2].bool))
    case "rectFrom": return boxJSON(G.rectFrom(point(a[0]), point(a[1])))
    case "handleAngle": return .number(G.handleAngle(point(a[0]), point(a[1])))
    case "snapAngle": return .number(G.snapAngle(a[0].number, step: a.count > 1 && a[1].bool))
    case "rotateFrames": return framesJSON(G.rotateFrames(frames(a[0]), center: point(a[1]), delta: a[2].number))
    case "snapToGuides":
      let result = G.snapToGuides(box(a[0]), others: a[1].array.map(box), threshold: a[2].number,
                                  near: a.count > 3 ? a[3].number : .infinity)
      return .object(["dx": .number(result.dx), "dy": .number(result.dy), "guides": .array(result.guides.map {
        .object(["axis": .string($0.axis), "pos": .number($0.pos), "from": .number($0.from), "to": .number($0.to)])
      })])
    case "alignFrames": return framesJSON(G.alignFrames(frames(a[0]), mode: a[1].string))
    case "scaleStrokePoints": return G.scaleStrokePoints(a[0], from: BoardEditFrame(a[1]), to: BoardEditFrame(a[2]))
    default:
      Issue.record("Unimplemented geometry fixture function \(function)")
      return .null
    }
  }
}
