import CoreGraphics
import Foundation
import Testing

@testable import Journey

struct BoardWidgetGeometryTests {
  static func result(_ fn: String, _ a: [JSON]) -> JSON {
    func points(_ value: JSON) -> [[Double]] { value.array.map { $0.array.map(\.number) } }
    func array(_ points: [[Double]]) -> JSON { .array(points.map { .array($0.map(JSON.number)) }) }
    func box(_ value: JSON) -> CGRect {
      CGRect(
        x: value["x"].number, y: value["y"].number, width: value["w"].number,
        height: value["h"].number)
    }
    switch fn {
    case "hourOf": return BoardWidgetGeometry.hourOf(a[0]).map(JSON.number) ?? .null
    case "sky": return BoardWidgetGeometry.sky(a[0].isNull ? nil : a[0].number)
    case "mapSvg":
      return .string(
        BoardWidgetGeometry.mapSvg(a[0].string, width: a[1].number, height: a[2].number))
    case "project": return array(BoardWidgetGeometry.project(points(a[0]), box: box(a[1])))
    case "geoFit":
      let options = a.count > 4 ? a[4] : .null
      return BoardWidgetGeometry.geoFit(
        points(a[0]), box: box(a[1]), width: a[2].number, height: a[3].number,
        maxZoom: options["maxZoom"].isNull ? 17 : options["maxZoom"].number,
        singleZoom: options["singleZoom"].isNull ? 15 : options["singleZoom"].number)
    case "geoProject":
      return array(
        BoardWidgetGeometry.geoProject(
          points(a[0]), view: a[1], width: a[2].number, height: a[3].number))
    case "geoTiles":
      let options = a.count > 3 ? a[3] : .null
      return .array(
        BoardWidgetGeometry.geoTiles(
          a[0], width: a[1].number, height: a[2].number,
          maxZoom: options["maxZoom"].isNull ? 18 : options["maxZoom"].number))
    default: preconditionFailure("Unexpected map fixture \(fn)")
    }
  }

  @Test func everySharedMapAndSkyCaseMatchesTheWeb() throws {
    let fixtures = try ["board-geometry", "board-widget-geometry"].map { try Fixtures.load($0) }
    var count = 0
    for fn in ["hourOf", "sky", "mapSvg", "project", "geoFit", "geoProject", "geoTiles"] {
      let cases = fixtures.flatMap { Fixtures.cases($0, fn, module: "board") }
      try #require(cases.isEmpty == false)
      for example in cases {
        #expect(
          Fixtures.same(example.result, Self.result(fn, example.args)), "\(fn) \(example.args)")
        count += 1
      }
    }
    #expect(count >= 50)
  }

  @Test func oneCoordinateUsesTheRequestedPinAnchor() {
    let coordinate = [[118.8254, 32.0418]]
    let view = BoardWidgetGeometry.geoFit(
      coordinate, box: CGRect(x: 84, y: 67, width: 0, height: 0), width: 168, height: 168,
      singleZoom: 16)
    let projected = BoardWidgetGeometry.geoProject(coordinate, view: view, width: 168, height: 168)[
      0]
    #expect(abs(projected[0] - 84) < 1e-8)
    #expect(abs(projected[1] - 67) < 1e-8)
  }
}

@MainActor struct BoardWidgetMapImageryTests {
  @Test func staticFailureUsesRasterTilesAndTileFailureUsesTheSketch() async throws {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [WidgetMapProtocol.self]
    let session = URLSession(configuration: configuration)
    defer { session.invalidateAndCancel() }
    let view: JSON = .object(["lng": .number(118.8), "lat": .number(32.04), "zoom": .number(15)])
    let loader = BoardWidgetMapImagery()
    WidgetMapProtocol.configure(staticFails: true, tilesFail: false)
    await loader.load(
      view: view, width: 168, height: 168, style: "standard", baseURL: "https://journey.example",
      enabled: true, session: session)
    guard case .tiles(let tiles) = loader.layer else {
      Issue.record("Static failure must load tiles")
      return
    }
    #expect(tiles.isEmpty == false)
    #expect(WidgetMapProtocol.paths.contains("/api/config"))
    #expect(WidgetMapProtocol.paths.contains("/_AMapService/v3/staticmap"))
    #expect(loader.fallback == false)

    WidgetMapProtocol.configure(staticFails: true, tilesFail: true)
    await loader.load(
      view: view, width: 168, height: 168, style: "standard", baseURL: "https://journey.example",
      enabled: true, session: session)
    guard case .sketch = loader.layer else {
      Issue.record("Failed tiles must use the sketch")
      return
    }
    #expect(loader.fallback)

    WidgetMapProtocol.configure(staticFails: false, tilesFail: false)
    await loader.load(
      view: view, width: 168, height: 168, style: "sketch", baseURL: "https://journey.example",
      enabled: true, session: session)
    #expect(WidgetMapProtocol.paths.isEmpty)
    await loader.load(
      view: view, width: 168, height: 168, style: "standard", baseURL: "https://journey.example",
      enabled: false, session: session)
    #expect(WidgetMapProtocol.paths.isEmpty)

    await loader.load(
      view: view, width: 168, height: 168, style: "satellite", baseURL: "https://journey.example",
      enabled: true, session: session)
    guard case .tiles(let satellite) = loader.layer else {
      Issue.record("Satellite uses tiles")
      return
    }
    #expect(satellite.isEmpty == false)
    #expect(WidgetMapProtocol.paths.contains("/api/config") == false)
  }

  @Test func mapURLsMatchTheWebProxyAndAMapLayers() throws {
    let view: JSON = .object([
      "lng": .number(118.8254), "lat": .number(32.0418), "zoom": .number(16),
    ])
    let url = try #require(
      BoardWidgetMapImagery.staticURL(
        view, width: 168, height: 168, baseURL: "https://example.test/journey/"))
    #expect(url.path == "/journey/_AMapService/v3/staticmap")
    let query = try #require(URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems)
    #expect(query.first { $0.name == "location" }?.value == "118.825400,32.041800")
    #expect(query.first { $0.name == "size" }?.value == "168*168")
    let tile: JSON = .object(["x": .integer(2), "y": .integer(3), "z": .integer(16)])
    #expect(
      BoardWidgetMapImagery.tileURL(tile).absoluteString
        == "https://webrd02.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=2&y=3&z=16"
    )
    #expect(
      BoardWidgetMapImagery.satelliteURL(tile).absoluteString
        == "https://webst02.is.autonavi.com/appmaptile?style=6&x=2&y=3&z=16")
    #expect(
      BoardWidgetMapImagery.satelliteURL(tile, labels: true).absoluteString.contains("style=8"))
  }
}

private final class WidgetMapProtocol: URLProtocol {
  private static let lock = NSLock()
  private static var recordedPaths: [String] = []
  private static var failStatic = false
  private static var failTiles = false
  static var paths: [String] {
    lock.lock()
    defer { lock.unlock() }
    return recordedPaths
  }
  static func configure(staticFails: Bool, tilesFail: Bool) {
    lock.lock()
    recordedPaths = []
    failStatic = staticFails
    failTiles = tilesFail
    lock.unlock()
  }
  override class func canInit(with request: URLRequest) -> Bool { true }
  override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
  override func startLoading() {
    guard let url = request.url else { return }
    Self.lock.lock()
    Self.recordedPaths.append(url.path)
    let status =
      (url.path.contains("staticmap") && Self.failStatic)
        || (url.path == "/appmaptile" && Self.failTiles) ? 503 : 200
    Self.lock.unlock()
    let data: Data
    if url.path == "/api/config" {
      data = Data(#"{"staticMap":true}"#.utf8)
    } else {
      data = Data(
        base64Encoded:
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII="
      )!
    }
    let answer = HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)!
    client?.urlProtocol(self, didReceive: answer, cacheStoragePolicy: .notAllowed)
    client?.urlProtocol(self, didLoad: data)
    client?.urlProtocolDidFinishLoading(self)
  }
  override func stopLoading() {}
}
