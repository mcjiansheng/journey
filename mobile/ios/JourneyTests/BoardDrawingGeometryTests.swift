import CoreGraphics
import Testing

@testable import Journey

struct BoardDrawingGeometryTests {
  private static let functions = ["simplify", "finalizeStroke", "strokeHit", "segmentDistance"]

  @Test(arguments: functions)
  func drawingMatchesEverySharedWebCase(_ function: String) throws {
    let cases = Fixtures.cases(try Fixtures.load("board-geometry"), function)
    try #require(cases.isEmpty == false)
    for example in cases {
      #expect(Fixtures.same(example.result, evaluate(function, example.args)), "\(function) \(example.args)")
    }
  }

  @Test func simplificationUsesStrictEpsilonAndHandlesCoincidentEndpoints() {
    let exact = [CGPoint.zero, CGPoint(x: 1, y: 1.5), CGPoint(x: 2, y: 0)]
    #expect(BoardDrawingGeometry.simplify(exact) == [exact[0], exact[2]])
    #expect(BoardDrawingGeometry.simplify(exact, epsilon: 1.49) == exact)
    let closed = [CGPoint.zero, CGPoint(x: 10, y: 20), CGPoint.zero]
    #expect(BoardDrawingGeometry.simplify(closed) == [.zero, .zero])
  }

  @Test func finalizedStrokeKeepsCurvesBelowTheDefaultSimplificationTolerance() {
    let points = [CGPoint.zero, CGPoint(x: 1, y: 0.5), CGPoint(x: 2, y: 0)]
    let result = BoardDrawingGeometry.finalizeStroke(points)
    #expect(result.points == points)
    #expect(result.frame == frame(x: 0, y: 0, width: 20, height: 20))
  }

  @Test func finalizedStrokeFloorsNegativeOriginsAndRoundsRelativeCoordinatesLikeJavaScript() {
    let result = BoardDrawingGeometry.finalizeStroke([
      CGPoint(x: -1.005, y: -2.125), CGPoint(x: 10.125, y: 20.875),
    ])
    #expect(result.frame == frame(x: -2, y: -3, width: 20, height: 24))
    #expect(result.points == [CGPoint(x: 1, y: 0.88), CGPoint(x: 12.13, y: 23.88)])
  }

  @Test func denseStrokeUsesTheWebPointLimitAndSamplingStride() {
    let points = (0..<1002).map { index in
      CGPoint(x: index * 10, y: index.isMultiple(of: 2) ? 0 : 100)
    }
    let result = BoardDrawingGeometry.finalizeStroke(points)
    #expect(result.points.count == 501)
    #expect(result.frame == frame(x: 0, y: 0, width: 10000, height: 20))
    #expect(result.points == points.enumerated().compactMap { $0.offset.isMultiple(of: 2) ? $0.element : nil })
  }

  @Test func segmentDistanceIncludesCrossingsSharedEndpointsAndDegenerateSegments() {
    typealias G = BoardDrawingGeometry
    #expect(G.segmentDistance(.zero, CGPoint(x: 10, y: 10), CGPoint(x: 0, y: 10), CGPoint(x: 10, y: 0)) == 0)
    #expect(G.segmentDistance(.zero, CGPoint(x: 10, y: 0), CGPoint(x: 10, y: 0), CGPoint(x: 20, y: 0)) == 0)
    #expect(G.segmentDistance(.zero, .zero, CGPoint(x: 3, y: 4), CGPoint(x: 3, y: 4)) == 5)
    #expect(G.segmentDistance(.zero, CGPoint(x: 10, y: 0), CGPoint(x: 5, y: 0), CGPoint(x: 20, y: 0)) == 0)
  }

  @Test func eraserSweepsAcrossRotatedAndOutOfFrameStrokePoints() {
    let rotated = stroke(frame: BoardEditFrame(x: 100, y: 100, w: 100, h: 20, rotation: 90).json,
                         points: [CGPoint(x: 0, y: 10), CGPoint(x: 100, y: 10)])
    #expect(BoardDrawingGeometry.strokeHit(rotated, from: CGPoint(x: 140, y: 110),
                                           to: CGPoint(x: 160, y: 110), radius: 0))
    let stray = stroke(frame: frame(x: 100, y: 100, width: 20, height: 20),
                       points: [CGPoint(x: -30, y: -10), CGPoint(x: -20, y: -10)])
    #expect(BoardDrawingGeometry.strokeHit(stray, from: CGPoint(x: 70, y: 90),
                                           to: CGPoint(x: 80, y: 90), radius: 0))
  }

  @Test func eraserIncludesTheExactRadiusAndSinglePointStrokes() {
    let item = stroke(frame: frame(x: 0, y: 0, width: 20, height: 20), points: [.zero])
    #expect(BoardDrawingGeometry.strokeHit(item, from: CGPoint(x: 0, y: 2),
                                           to: CGPoint(x: 0, y: 2), radius: 2))
    #expect(BoardDrawingGeometry.strokeHit(item, from: CGPoint(x: 0, y: 2.01),
                                           to: CGPoint(x: 0, y: 2.01), radius: 2) == false)
    #expect(BoardDrawingGeometry.strokeHit(.object([:]), from: .zero, to: .zero, radius: 10) == false)
  }

  private func point(_ value: JSON) -> CGPoint {
    CGPoint(x: value["x"].number, y: value["y"].number)
  }

  private func points(_ value: JSON) -> [CGPoint] {
    value.array.map { CGPoint(x: $0.array[0].number, y: $0.array[1].number) }
  }

  private func pointsJSON(_ points: [CGPoint]) -> JSON {
    .array(points.map { .array([.number($0.x), .number($0.y)]) })
  }

  private func frame(x: Double, y: Double, width: Double, height: Double) -> JSON {
    .object(["x": .number(x), "y": .number(y), "w": .number(width), "h": .number(height), "scale": .number(1)])
  }

  private func stroke(frame: JSON, points: [CGPoint]) -> JSON {
    .object(["frame": frame, "content": .object(["type": .string("stroke"), "points": pointsJSON(points)])])
  }

  private func evaluate(_ function: String, _ args: [JSON]) -> JSON {
    typealias G = BoardDrawingGeometry
    switch function {
    case "simplify":
      return pointsJSON(G.simplify(points(args[0]), epsilon: args.count > 1 ? args[1].number : 1.5))
    case "finalizeStroke":
      let result = G.finalizeStroke(points(args[0]), limit: args.count > 2 ? Int(args[2].number) : 1000)
      return .object(["frame": result.frame, "points": pointsJSON(result.points)])
    case "strokeHit":
      return .bool(G.strokeHit(args[0], from: point(args[1]), to: point(args[2]), radius: args[3].number))
    case "segmentDistance":
      return .number(G.segmentDistance(CGPoint(x: args[0].number, y: args[1].number),
                                        CGPoint(x: args[2].number, y: args[3].number),
                                        CGPoint(x: args[4].number, y: args[5].number),
                                        CGPoint(x: args[6].number, y: args[7].number)))
    default:
      Issue.record("Unimplemented drawing fixture function \(function)")
      return .null
    }
  }
}
