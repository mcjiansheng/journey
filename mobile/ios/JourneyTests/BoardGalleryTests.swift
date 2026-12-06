import CoreGraphics
import Testing

@testable import Journey

struct BoardGalleryTests {
  @Test func ratioRulesMatchEverySharedWebCase() throws {
    let fixture = try Fixtures.load("board-geometry")
    for name in ["ratioNumber", "snapRatio"] {
      let cases = Fixtures.cases(fixture, name, module: "board-geometry")
      try #require(cases.isEmpty == false)
      for example in cases {
        let actual: JSON
        if name == "ratioNumber" {
          actual = .number(BoardGalleryResize.ratioNumber(example.args.first?.string ?? "1:1"))
        } else {
          actual = .string(BoardGalleryResize.snapRatio(example.args[0].number))
        }
        #expect(Fixtures.same(example.result, actual), "\(name) \(example.args)")
      }
    }
  }

  @Test func galleryEdgesSnapThePhotoWindowAndKeepTheOppositeEdge() {
    let frame = BoardEditFrame(x: 100, y: 50, w: 336, h: 278)
    let item: JSON = .object([
      "id": .string("gallery"), "content": .object(["type": .string("gallery")]),
      "frame": frame.json, "style": .object(["frameStyle": .string("polaroid"), "ratio": .string("4:3")]),
    ])
    let west = BoardGalleryResize.drag(item, frame: frame, point: CGPoint(x: 0, y: 180), side: "w")
    #expect(west.ratio == "16:9")
    #expect(west.frame.w == 443)
    #expect(west.frame.h == frame.h)
    #expect(west.frame.x + west.frame.w == frame.x + frame.w)
    let north = BoardGalleryResize.drag(item, frame: frame, point: CGPoint(x: 200, y: -100), side: "n")
    #expect(north.ratio == "3:4")
    #expect(north.frame.w == frame.w)
    #expect(north.frame.h == 465)
    #expect(north.frame.y + north.frame.h == frame.y + frame.h)
    let patch = BoardObjectTransform.patch(item, frame: west.frame, rotation: false,
                                          fixedTextWidth: false, galleryRatio: west.ratio)
    #expect(patch["style"]["ratio"].string == "16:9")
    #expect(patch["style"]["frameStyle"].string == "polaroid")
  }

  @Test func rotatedGalleryResizeMatchesTheRoundedWebAnchor() {
    let frame = BoardEditFrame(x: 20, y: -30, w: 320, h: 240, rotation: 35)
    let item: JSON = .object(["frame": frame.json, "style": .object([:])])
    let point = BoardEditGeometry.rotatePoint(CGPoint(x: 520, y: 90), center: frame.center, degrees: frame.rotation)
    let result = BoardGalleryResize.drag(item, frame: frame, point: point, side: "e")
    // The web rounds the preserved world-space anchor to one decimal place.
    let expected = BoardEditFrame(x: 5.5, y: 15.9, w: 480, h: 240, rotation: 35)
    #expect(result.ratio == "2:1")
    #expect(result.frame.json == expected.json)
  }

  @Test func changingFrameStyleRetainsRatioAndTheOuterWidth() {
    let item: JSON = .object([
      "frame": BoardEditFrame(x: 10, y: 20, w: 320, h: 240).json,
      "style": .object(["ratio": .string("4:3"), "variant": .string("plain")]),
    ])
    let framed = BoardGalleryResize.reframe(item, frameStyle: "polaroid")
    #expect(framed["frame"]["w"].number == 320)
    #expect(framed["frame"]["h"].number == 266)
    #expect(framed["frame"]["x"].number == 10)
    #expect(framed["style"]["ratio"].string == "4:3")
    let square = BoardGalleryResize.resize(item, ratio: "1:1")
    #expect(square["frame"]["h"].number == 320)
  }

  @Test func cropPanAndZoomUseTheSameCoverCoordinatesAsTheWeb() {
    let image: JSON = .object([
      "width": .integer(400), "height": .integer(200), "crop": BoardGalleryCrop.centered,
    ])
    let window = CGSize(width: 200, height: 200)
    #expect(BoardGalleryCrop.imageBox(image, window: window) == CGRect(x: -100, y: 0, width: 400, height: 200))
    let shifted = BoardGalleryCrop.moving(image, window: window, translation: CGSize(width: 50, height: 60))
    #expect(shifted["x"].number == -0.5)
    #expect(shifted["y"].number == 0)
    let zoomed = BoardGalleryCrop.moving(image, window: window, translation: .zero, magnification: 8)
    #expect(zoomed["zoom"].number == 4)
    let content: JSON = .object(["type": .string("gallery"), "images": .array([image, image])])
    let result = BoardGalleryCrop.replacingCrop(content, at: 0,
      with: .object(["x": .number(-5), "y": .number(0.12349), "zoom": .number(0)]))
    #expect(result["images"].array[0]["crop"]["x"].number == -1)
    #expect(result["images"].array[0]["crop"]["y"].number == 0.123)
    #expect(result["images"].array[0]["crop"]["zoom"].number == 1)
    #expect(result["images"].array[1] == image)
  }
}
