import XCTest

@testable import Journey

final class BoardAccountStickerTests: XCTestCase {
  @MainActor func testReadingTheAccountLibraryKeepsOtherProfilePreferences() async throws {
    let host = "stickers-refresh.journey.invalid"
    let store = makeStore(host: host)
    let original: JSON = .object(["id": .string("old")])
    store.user = .object([
      "id": .string("account"), "displayName": .string("当前名字"),
      "preferences": .object(["theme": .string("dark"), "stickers": .array([original])]),
    ])
    let replacement: JSON = .object(["id": .string("new"), "mime": .string("image/png")])
    StickerAccountProtocol.set(host: host) { request in
      XCTAssertEqual(request.httpMethod, "GET")
      XCTAssertEqual(request.url?.path, "/api/session")
      return (200, .object(["user": .object([
        "id": .string("account"), "displayName": .string("旧名字"),
        "preferences": .object(["theme": .string("light"), "stickers": .array([replacement])]),
      ])]))
    }
    defer { StickerAccountProtocol.set(host: host, handler: nil) }

    try await BoardAccountStickers.refresh(journey: store)

    XCTAssertEqual(BoardAccountStickers.list(in: store), [replacement])
    XCTAssertEqual(store.user["preferences"]["theme"].string, "dark")
    XCTAssertEqual(store.user["displayName"].string, "当前名字")
  }

  @MainActor func testSavingAnExistingImageKeepsOneAccountStickerAndReportsTheDuplicate() async throws {
    let host = "stickers-duplicate.journey.invalid"
    let store = makeStore(host: host)
    let saved: JSON = .object([
      "id": .string("mine"), "mime": .string("image/gif"), "width": .integer(60),
      "height": .integer(40), "animated": .bool(true),
    ])
    let first: JSON = .object(["id": .string("first")])
    store.user = .object([
      "id": .string("account"), "preferences": .object(["stickers": .array([first, saved])]),
    ])
    let item: JSON = .object(["content": .object([
      "type": .string("image"), "assetId": .string("trip-asset"),
      "width": .integer(60), "height": .integer(40),
    ])])
    StickerAccountProtocol.set(host: host) { request in
      XCTAssertEqual(request.httpMethod, "POST")
      XCTAssertEqual(request.url?.path, "/api/trips/trip/assets/trip-asset/to-stickers")
      let components = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)
      XCTAssertEqual(components?.queryItems?.first(where: { $0.name == "w" })?.value, "60")
      XCTAssertEqual(components?.queryItems?.first(where: { $0.name == "h" })?.value, "40")
      var response = saved
      response["duplicate"] = .bool(true)
      return (200, response)
    }
    defer { StickerAccountProtocol.set(host: host, handler: nil) }

    let message = try await BoardAccountStickers.saveFromBoard(item: item, tripID: "trip", journey: store)

    XCTAssertEqual(message, "已经在我的表情里了")
    XCTAssertEqual(BoardAccountStickers.list(in: store), [first, saved])
  }

  @MainActor func testDeleteAcceptsAnEmptyReplyAndRetainsTheOtherStickers() async throws {
    let host = "stickers-delete.journey.invalid"
    let store = makeStore(host: host)
    let removed: JSON = .object(["id": .string("removed")])
    let retained: JSON = .object(["id": .string("retained")])
    store.user = .object([
      "id": .string("account"),
      "preferences": .object(["stickers": .array([removed, retained])]),
    ])
    StickerAccountProtocol.set(host: host) { request in
      XCTAssertEqual(request.httpMethod, "DELETE")
      XCTAssertEqual(request.url?.path, "/api/me/stickers/removed")
      return (204, nil)
    }
    defer { StickerAccountProtocol.set(host: host, handler: nil) }

    try await BoardAccountStickers.remove(removed, journey: store)

    XCTAssertEqual(BoardAccountStickers.list(in: store), [retained])
  }

  @MainActor private func makeStore(host: String) -> JourneyStore {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [StickerAccountProtocol.self]
    return JourneyStore(urlSession: URLSession(configuration: configuration), serverURL: "https://" + host)
  }
}

private final class StickerAccountProtocol: URLProtocol {
  typealias Handler = (URLRequest) throws -> (Int, JSON?)
  private static let lock = NSLock()
  private static var handlers: [String: Handler] = [:]

  static func set(host: String, handler: Handler?) {
    lock.withLock { handlers[host] = handler }
  }

  override class func canInit(with request: URLRequest) -> Bool { true }
  override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
  override func startLoading() {
    guard let host = request.url?.host, let handler = Self.lock.withLock({ Self.handlers[host] }) else {
      client?.urlProtocol(self, didFailWithError: URLError(.cancelled))
      return
    }
    do {
      let (status, body) = try handler(request)
      let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil,
                                     headerFields: ["Content-Type": "application/json"])!
      client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
      if let body { client?.urlProtocol(self, didLoad: try JSONEncoder().encode(body)) }
      client?.urlProtocolDidFinishLoading(self)
    } catch { client?.urlProtocol(self, didFailWithError: error) }
  }
  override func stopLoading() {}
}
