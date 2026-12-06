import SwiftUI
import XCTest

@testable import Journey

/// 导出为图片 against app/src/board-export.js and Board.jsx `exportImage`: the pixel ratio
/// from the shared cases, the picture size and file name, and the export render itself.
final class BoardImageExportTests: XCTestCase {
  func testExportScaleMatchesEverySharedWebCase() throws {
    let cases = Fixtures.cases(try Fixtures.load("board-geometry"), "exportScale", module: "board-export")
    XCTAssertEqual(cases.count, 11)
    for c in cases {
      let scale = BoardImageExportGeometry.exportScale(c.args[0].number, c.args[1].number)
      XCTAssertTrue(Fixtures.same(c.result, .number(Double(scale))), "\(c.args) → \(scale)")
    }
  }

  /// Expected names are exportFileName's output under TZ=Asia/Shanghai (and UTC for the last).
  func testFileNameFollowsTheWebRuleInTheLocalDay() throws {
    let date = Date(timeIntervalSince1970: 1_764_000_000)
    let shanghai = try XCTUnwrap(TimeZone(identifier: "Asia/Shanghai"))
    let cases: [(String, String, String)] = [
      ("东京 / 大阪", "第 1 天: 计划*", "东京   大阪-第 1 天  计划-20251125.png"),
      ("", "", "白板-20251125.png"),
      ("旅程", "  ", "旅程-白板-20251125.png"),
      ("a<b>c", "x|y", "a b c-x y-20251125.png"),
      ("", "白板 2", "白板 2-20251125.png"),
    ]
    for (trip, title, name) in cases {
      XCTAssertEqual(
        BoardImageExportGeometry.fileName(tripName: trip, boardTitle: title, date: date, timeZone: shanghai),
        name)
    }
    XCTAssertEqual(
      BoardImageExportGeometry.fileName(
        tripName: "旅程", boardTitle: "白板", date: date, timeZone: try XCTUnwrap(TimeZone(identifier: "UTC"))),
      "旅程-白板-20251124.png")
  }

  @MainActor func testPlanCoversEveryOuterFrameAndMeasuredTextPlusSixtyFourPoints() throws {
    XCTAssertNil(BoardImageExportGeometry.plan([]))
    let items = [
      item("n", "note", x: -40, y: -20, w: 180, h: 120),
      item("s", "stroke", x: 160, y: 150, w: 230, h: 50),
      item("i", "image", x: 2600, y: 900, w: 170, h: 150),
    ]
    let plan = try XCTUnwrap(BoardImageExportGeometry.plan(items))
    XCTAssertEqual(plan.bounds, CGRect(x: -40, y: -20, width: 2810, height: 1070))
    XCTAssertEqual(plan.size, CGSize(width: 2938, height: 1198))
    XCTAssertEqual(plan.scale, 2)
    XCTAssertEqual(plan.offset, CGPoint(x: 104, y: 84))

    // A square turned 45° counts with its outer box.
    var turned = item("r", "shape", x: 0, y: 0, w: 100, h: 100)
    turned["frame"]["rotation"] = .number(45)
    let rotated = try XCTUnwrap(BoardImageExportGeometry.plan([turned]))
    XCTAssertEqual(rotated.size.width, ceil(100 * 2.squareRoot() + 128))

    // Auto-width text counts with its measured size, like `measuredRef` on the web.
    var text = item("t", "text", x: 0, y: 0, w: 24, h: 20)
    text["content"]["text"] = .string("一段比较长的文字说明")
    text["style"] = .object(["size": .string("body"), "autoWidth": .bool(true)])
    let measured = BoardEditContent.reflow(text)
    let textPlan = try XCTUnwrap(BoardImageExportGeometry.plan([text]))
    XCTAssertGreaterThan(measured["w"].number, 24)
    XCTAssertEqual(textPlan.bounds.width, measured["w"].number)
    XCTAssertEqual(textPlan.bounds.height, measured["h"].number)
  }

  /// renderBoardImage sizes the canvas with Math.round(W * scale).
  @MainActor func testPixelSizeRoundsLikeTheWebCanvas() throws {
    let plan = try XCTUnwrap(BoardImageExportGeometry.plan([item("big", "shape", x: 0, y: 0, w: 3872, h: 2872)]))
    XCTAssertEqual(plan.size, CGSize(width: 4000, height: 3000))
    XCTAssertEqual(plan.scale, 2.squareRoot(), accuracy: 1e-12)
    XCTAssertEqual(plan.pixelWidth, 5657)
    XCTAssertEqual(plan.pixelHeight, 4243)

    let image = try XCTUnwrap(CGContext(
      data: nil, width: 10, height: 8, bitsPerComponent: 8, bytesPerRow: 0,
      space: CGColorSpace(name: CGColorSpace.sRGB)!,
      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?.makeImage())
    let cropped = try XCTUnwrap(BoardImageExportController.fit(image, width: 9, height: 8))
    XCTAssertEqual([cropped.width, cropped.height], [9, 8])
    let grown = try XCTUnwrap(BoardImageExportController.fit(image, width: 11, height: 8))
    XCTAssertEqual([grown.width, grown.height], [11, 8])
    XCTAssertTrue(BoardImageExportController.fit(image, width: 10, height: 8) === image)
  }

  /// 「取消」 stops before a PNG is written; an empty board says there is nothing to export.
  @MainActor func testCancelAndEmptyBoardNotices() async throws {
    let controller = BoardImageExportController()
    controller.start(request([], .light))
    XCTAssertEqual(controller.notice, "白板上还没有内容可以导出")
    XCTAssertFalse(controller.isExporting)

    controller.notice = nil
    let items = [item("n", "note", x: 0, y: 0, w: 240, h: 160)]
    controller.start(request(items, .light))
    XCTAssertTrue(controller.isExporting)
    controller.cancel()
    for _ in 0..<200 where controller.isExporting { try await Task.sleep(for: .milliseconds(10)) }
    XCTAssertFalse(controller.isExporting)
    XCTAssertEqual(controller.notice, "已取消导出")
    XCTAssertNil(controller.result)
  }

  /// The note's text goes through a canvas (UIKit views are blank in ImageRenderer); the
  /// background is the board's own colour in either appearance.
  @MainActor func testExportDrawsNoteTextAndStrokesOverTheBoardBackground() throws {
    var note = item("n", "note", x: 0, y: 0, w: 240, h: 160)
    note["content"]["text"] = .string("导出测试 Export check")
    note["style"] = .object(["color": .string("note-yellow")])
    var stroke = item("s", "stroke", x: 0, y: 200, w: 240, h: 20)
    stroke["content"]["points"] = .array([
      .array([.number(10), .number(10)]), .array([.number(230), .number(10)]),
    ])
    let items = [note, stroke]
    let plan = try XCTUnwrap(BoardImageExportGeometry.plan(items))
    XCTAssertEqual(plan.size, CGSize(width: 368, height: 348))
    XCTAssertEqual(plan.scale, 2)

    let schemes: [(ColorScheme, RGB)] = [(.light, RGB(241, 242, 236)), (.dark, RGB(12, 19, 17))]
    for (scheme, background) in schemes {
      let image = try XCTUnwrap(BoardImageExportController.render(
        BoardDisplay.arrangedItems(items), request(items, scheme), plan: plan,
        resources: BoardImageExportResources(scale: plan.scale), rasterScale: plan.scale))
      XCTAssertEqual(image.width, 736, "\(scheme)")
      XCTAssertEqual(image.height, 696, "\(scheme)")
      let pixels = Pixels(image)
      XCTAssertLessThan(pixels[6, 6].distance(background), 4, "\(scheme) background \(pixels[6, 6])")

      // Picture point p is pixel 2 × (64 + p).
      let paper = pixels[2 * (64 + 120), 2 * (64 + 140)]
      XCTAssertGreaterThan(paper.distance(background), 20, "\(scheme) paper \(paper)")
      var ink = 0
      var lowInk = 0
      for y in (2 * (64 + 12))..<(2 * (64 + 50)) {
        for x in (2 * (64 + 14))..<(2 * (64 + 226)) where pixels[x, y].distance(paper) > 120 { ink += 1 }
      }
      for y in (2 * (64 + 100))..<(2 * (64 + 150)) {
        for x in (2 * (64 + 14))..<(2 * (64 + 226)) where pixels[x, y].distance(paper) > 120 { lowInk += 1 }
      }
      XCTAssertGreaterThan(ink, 150, "\(scheme): the note's first line is drawn")
      XCTAssertEqual(lowInk, 0, "\(scheme): the text is upright, at the top of the note")

      let line = pixels[2 * (64 + 120), 2 * (64 + 210)]
      XCTAssertGreaterThan(line.distance(background), 60, "\(scheme) stroke \(line)")
    }
  }

  /// The listing pass names each picture once; the final pass draws what was loaded for it.
  @MainActor func testPicturesAreListedThenDrawnFromTheLoadedResources() throws {
    let content: JSON = .object([
      "type": .string("image"), "src": .string("/uploads/red.png"),
      "width": .number(200), "height": .number(100),
    ])
    let collector = BoardImageExportCollector()
    var resources = BoardImageExportResources(scale: 2, collector: collector)
    XCTAssertNotNil(photoImage(content, resources))
    XCTAssertNotNil(photoImage(content, resources))
    XCTAssertEqual(collector.photos.count, 1)
    let listed = try XCTUnwrap(collector.photos.values.first)
    XCTAssertEqual(listed.request.url?.absoluteString, "http://127.0.0.1:4392/uploads/red.png")
    XCTAssertGreaterThanOrEqual(listed.request.maxPixelSize, 400)

    resources.collector = nil
    let empty = Pixels(try XCTUnwrap(photoImage(content, resources)))
    XCTAssertLessThan(empty[100, 50].distance(RGB(255, 255, 255)), 4, "nothing is drawn before loading")
    resources.photos[listed.key] = try red()
    let drawn = Pixels(try XCTUnwrap(photoImage(content, resources)))
    XCTAssertLessThan(drawn[100, 50].distance(RGB(255, 0, 0)), 4, "\(drawn[100, 50])")
  }

  @MainActor func testMapWindowsAreListedExceptSketchMaps() {
    for (style, count) in [("", 1), ("sketch", 0)] {
      let collector = BoardImageExportCollector()
      let surface = BoardWidgetMapSurface(
        seed: "m", width: 300, height: 200, stops: [], legs: [], box: nil, location: [139.7, 35.68],
        anchor: nil, style: style, zoom: 0.2, baseURL: "")
        .environment(\.boardImageExportResources, BoardImageExportResources(scale: 2, collector: collector))
      XCTAssertNotNil(ImageRenderer(content: surface).cgImage)
      XCTAssertEqual(collector.maps.count, count, style)
    }
  }

  // MARK: - Helpers

  private func item(_ id: String, _ type: String, x: Double, y: Double, w: Double, h: Double) -> JSON {
    .object([
      "id": .string(id), "state": .string("active"), "z": .number(1),
      "content": .object(["type": .string(type)]),
      "frame": .object([
        "x": .number(x), "y": .number(y), "w": .number(w), "h": .number(h), "scale": .number(1),
      ]),
    ])
  }

  @MainActor private func request(_ items: [JSON], _ scheme: ColorScheme) -> BoardImageExportController.Request {
    BoardImageExportController.Request(
      items: items, snapshot: .object(["trip": .object(["name": .string("导出测试")])]), tripID: "trip",
      accountID: "user", baseURL: "http://127.0.0.1:4392", boardTitle: "白板",
      palette: DesignTokens.forest, flat: false, colorScheme: scheme, galleryIndices: [:])
  }

  @MainActor private func photoImage(_ content: JSON, _ resources: BoardImageExportResources) -> CGImage? {
    let view = BoardMediaPhotoView(
      content: content, size: CGSize(width: 200, height: 100), imageZoom: 1, tripID: "trip",
      accountID: "user", baseURL: "http://127.0.0.1:4392", playback: .still, reduceMotion: true,
      canPlayGIF: false, playGIF: {}, finishGIF: {})
      .background(Color.white)
      .environment(\.boardImageExportResources, resources)
    let renderer = ImageRenderer(content: view)
    renderer.scale = 1
    return renderer.cgImage
  }

  private func red() throws -> CGImage {
    let context = try XCTUnwrap(CGContext(
      data: nil, width: 4, height: 2, bitsPerComponent: 8, bytesPerRow: 16,
      space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
    context.setFillColor(CGColor(srgbRed: 1, green: 0, blue: 0, alpha: 1))
    context.fill(CGRect(x: 0, y: 0, width: 4, height: 2))
    return try XCTUnwrap(context.makeImage())
  }
}

private struct RGB: CustomStringConvertible {
  let r: Double, g: Double, b: Double
  init(_ r: Double, _ g: Double, _ b: Double) { (self.r, self.g, self.b) = (r, g, b) }
  func distance(_ other: RGB) -> Double {
    ((r - other.r) * (r - other.r) + (g - other.g) * (g - other.g) + (b - other.b) * (b - other.b)).squareRoot()
  }
  var description: String { "rgb(\(Int(r)), \(Int(g)), \(Int(b)))" }
}

/// sRGB bytes with the top row first.
private struct Pixels {
  let width: Int
  let height: Int
  private let bytes: [UInt8]

  init(_ image: CGImage) {
    width = image.width
    height = image.height
    var data = [UInt8](repeating: 0, count: width * height * 4)
    let (w, h) = (width, height)
    data.withUnsafeMutableBytes { buffer in
      let context = CGContext(
        data: buffer.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
        space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
      context?.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
    }
    bytes = data
  }

  subscript(x: Int, y: Int) -> RGB {
    let i = (y * width + x) * 4
    return RGB(Double(bytes[i]), Double(bytes[i + 1]), Double(bytes[i + 2]))
  }
}
