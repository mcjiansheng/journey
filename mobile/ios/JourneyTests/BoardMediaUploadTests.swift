import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers

@testable import Journey

struct BoardMediaUploadTests {
  @Test func smallImagesKeepTheirOriginalBytesAndSourceDimensions() throws {
    for type in [UTType.png, .jpeg] {
      let input = try imageData(type, width: 640, height: 360)
      let prepared = try BoardMediaUpload.prepare(input)
      #expect(prepared.full == input)
      #expect(prepared.mime == type.preferredMIMEType)
      #expect(prepared.width == 640)
      #expect(prepared.height == 360)
      #expect(prepared.animated == false)
      #expect(prepared.converted == false)
      let thumbnail = try source(prepared.thumb)
      #expect(CGImageSourceGetType(thumbnail) as String? == UTType.jpeg.identifier)
      let properties = try properties(thumbnail)
      #expect(properties[kCGImagePropertyPixelWidth] as? Int == 400)
      #expect(properties[kCGImagePropertyPixelHeight] as? Int == 225)
      #expect(prepared.thumb.count <= BoardMediaUpload.thumbLimit)
    }
  }

  @Test func smallWebPImagesKeepTheirOriginalBytesAndTransparency() throws {
    // A lossless 2 × 3 red WebP with half-transparent pixels.
    let input = try #require(
      Data(base64Encoded: "UklGRhwAAABXRUJQVlA4TA8AAAAvAYAAEAcQ/Y8CBiKi/wEA"))
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.full == input)
    #expect(prepared.mime == "image/webp")
    #expect(prepared.width == 2)
    #expect(prepared.height == 3)
    #expect(try properties(source(prepared.full))[kCGImagePropertyHasAlpha] as? Bool == true)
    #expect(prepared.thumbMime == "image/jpeg")
  }

  @Test func passthroughStopsAtTheWebByteLimit() throws {
    var input = try imageData(.jpeg, width: 40, height: 30)
    input.append(Data(repeating: 0, count: BoardMediaUpload.fullLimit - input.count))
    #expect(try BoardMediaUpload.prepare(input).full == input)
    input.append(0)
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.full != input)
    #expect(prepared.full.count < BoardMediaUpload.fullLimit)
    #expect(prepared.mime == "image/jpeg")
  }

  @Test func largeTransparentPicturesKeepAlphaAndTheOriginalAspect() throws {
    let input = try imageData(.png, width: 3000, height: 1500, transparent: true)
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.width == 3000)
    #expect(prepared.height == 1500)
    #expect(prepared.mime == "image/png")
    #expect(prepared.full.count <= BoardMediaUpload.fullLimit)
    let output = try source(prepared.full)
    let outputProperties = try properties(output)
    #expect(outputProperties[kCGImagePropertyPixelWidth] as? Int == 2048)
    #expect(outputProperties[kCGImagePropertyPixelHeight] as? Int == 1024)
    #expect(outputProperties[kCGImagePropertyHasAlpha] as? Bool == true)
    let flattened = try BoardMediaUpload.prepare(input, keepAlpha: false)
    #expect(flattened.mime == "image/jpeg")
    #expect(try properties(source(flattened.full))[kCGImagePropertyHasAlpha] as? Bool != true)
  }

  @Test func otherDecodedImageFormatsBecomeJPEG() throws {
    let input = try imageData(.tiff, width: 22, height: 18)
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.mime == "image/jpeg")
    #expect(prepared.full != input)
    #expect(CGImageSourceGetType(try source(prepared.full)) as String? == UTType.jpeg.identifier)
  }

  @Test func GIFKeepsItsFramesWhileTheThumbnailContainsOnlyTheFirst() throws {
    let input = try gif()
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.full == input)
    #expect(prepared.mime == "image/gif")
    #expect(prepared.animated)
    #expect(prepared.converted == false)
    #expect(CGImageSourceGetCount(try source(prepared.full)) == 2)
    let thumbnail = try source(prepared.thumb)
    #expect(CGImageSourceGetCount(thumbnail) == 1)
    let first = try #require(CGImageSourceCreateImageAtIndex(thumbnail, 0, nil))
    let pixels = try rgb(first)
    #expect(pixels[0] > 200)
    #expect(pixels[2] < 40)
  }

  @Test func oversizedGIFBecomesAStaticImage() throws {
    var input = try gif()
    input.append(Data(repeating: 0, count: BoardMediaUpload.gifLimit + 1 - input.count))
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.full != input)
    #expect(prepared.animated == false)
    #expect(prepared.converted)
    #expect(prepared.mime == "image/png")
    #expect(CGImageSourceGetCount(try source(prepared.full)) == 1)
    #expect(prepared.full.count <= BoardMediaUpload.fullLimit)
  }

  @Test func rotatedCameraPhotosUseTheirDisplayedDimensions() throws {
    let input = try imageData(.jpeg, width: 80, height: 40, orientation: 6)
    let prepared = try BoardMediaUpload.prepare(input)
    #expect(prepared.width == 40)
    #expect(prepared.height == 80)
    #expect(prepared.full == input)
    let thumbnail = try properties(source(prepared.thumb))
    #expect(thumbnail[kCGImagePropertyPixelWidth] as? Int == 40)
    #expect(thumbnail[kCGImagePropertyPixelHeight] as? Int == 80)
  }

  @Test func unreadableAndOverFortyMegabytesHaveSpecificErrors() {
    #expect(throws: BoardImageUploadError.unreadable) {
      try BoardMediaUpload.prepare(Data("broken image".utf8))
    }
    #expect(throws: BoardImageUploadError.tooLarge) {
      try BoardMediaUpload.prepare(Data(repeating: 0, count: BoardMediaUpload.inputLimit + 1))
    }
  }

  private func source(_ data: Data) throws -> CGImageSource {
    try #require(CGImageSourceCreateWithData(data as CFData, nil))
  }

  private func properties(_ source: CGImageSource) throws -> [CFString: Any] {
    try #require(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
  }

  private func image(_ width: Int, _ height: Int, transparent: Bool = false, blue: Bool = false)
    throws -> CGImage
  {
    let context = try #require(
      CGContext(
        data: nil, width: width, height: height, bitsPerComponent: 8,
        bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
    context.setFillColor(
      CGColor(red: blue ? 0 : 1, green: 0, blue: blue ? 1 : 0, alpha: transparent ? 0.5 : 1))
    context.fill(CGRect(x: 0, y: 0, width: width, height: height))
    return try #require(context.makeImage())
  }

  private func imageData(
    _ type: UTType, width: Int, height: Int, transparent: Bool = false, orientation: Int = 1
  ) throws -> Data {
    let data = NSMutableData()
    let destination = try #require(
      CGImageDestinationCreateWithData(data, type.identifier as CFString, 1, nil))
    CGImageDestinationAddImage(
      destination, try image(width, height, transparent: transparent),
      [
        kCGImagePropertyOrientation: orientation
      ] as CFDictionary)
    try #require(CGImageDestinationFinalize(destination))
    return data as Data
  }

  private func gif() throws -> Data {
    let data = NSMutableData()
    let destination = try #require(
      CGImageDestinationCreateWithData(data, UTType.gif.identifier as CFString, 2, nil))
    for blue in [false, true] {
      CGImageDestinationAddImage(
        destination, try image(10, 10, blue: blue),
        [
          kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFDelayTime: 0.1]
        ] as CFDictionary)
    }
    try #require(CGImageDestinationFinalize(destination))
    return data as Data
  }

  private func rgb(_ image: CGImage) throws -> [UInt8] {
    let context = try #require(
      CGContext(
        data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
        space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
    context.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
    return Array(
      UnsafeBufferPointer(
        start: try #require(context.data).assumingMemoryBound(to: UInt8.self), count: 4))
  }
}

extension BoardMediaUploadTests {
  @MainActor @Test func assetsUploadFullThenThumbnailWithAuthentication() async throws {
    let probe = BoardUploadProbe()
    let (store, baseURL, directory) = makeStore(probe)
    defer { clean(store, baseURL: baseURL, directory: directory) }
    try await store.login(
      identifier: "upload@example.com", password: "test", name: "", register: false)
    store.stopPolling()
    let original = try imageData(.png, width: 600, height: 300, transparent: true)
    let uploaded = try await BoardMediaUpload.upload(original, tripID: "trip-1", journey: store)
    let requests = probe.requests.filter { $0.url?.path.contains("/assets/") == true }
    try #require(requests.count == 2)
    #expect(requests.map { $0.url?.query } == ["variant=full", "variant=thumb"])
    #expect(requests.map { $0.httpMethod } == ["PUT", "PUT"])
    #expect(requests.allSatisfy { $0.url?.lastPathComponent == uploaded.assetID })
    #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "Origin") == baseURL })
    #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "X-CSRF-Token") == "upload-token" })
    #expect(requests[0].value(forHTTPHeaderField: "Content-Type") == "image/png")
    #expect(requests[1].value(forHTTPHeaderField: "Content-Type") == "image/jpeg")
    #expect(try probe.body(requests[0]) == original)
    #expect(
      CGImageSourceGetType(try source(probe.body(requests[1]))) as String? == UTType.jpeg.identifier
    )
    #expect(uploaded.width == 600)
    #expect(uploaded.height == 300)
  }

  @MainActor @Test(arguments: ["full", "thumb"])
  func failedAssetVariantStopsTheUploadAndPreservesTheServerError(_ variant: String) async throws {
    let probe = BoardUploadProbe(failingVariant: variant)
    let (store, baseURL, directory) = makeStore(probe)
    defer { clean(store, baseURL: baseURL, directory: directory) }
    do {
      _ = try await BoardMediaUpload.upload(
        imageData(.png, width: 25, height: 20), tripID: "trip-1", journey: store)
      Issue.record("An asset error must stop creation of the upload result")
    } catch let error as APIError {
      #expect(error.status == 413)
      #expect(error.code == "ASSET_TOO_LARGE")
      #expect(error.message == "文件太大")
    }
    let requests = probe.requests.filter { $0.url?.path.contains("/assets/") == true }
    #expect(
      requests.map { $0.url?.query }
        == (variant == "full" ? ["variant=full"] : ["variant=full", "variant=thumb"]))
  }

  @MainActor @Test func rawReadsBinaryAcceptsEmptySuccessAndExpiresUnauthorizedSessions()
    async throws
  {
    let probe = BoardUploadProbe()
    let (store, baseURL, directory) = makeStore(probe)
    defer { clean(store, baseURL: baseURL, directory: directory) }
    #expect(try await store.raw("/binary") == Data([0, 255, 128, 14]))
    #expect(try await store.raw("/empty", method: "DELETE") == Data())
    do {
      _ = try await store.raw("/unauthorized")
      Issue.record("Unauthorized raw requests must throw")
    } catch let error as APIError {
      #expect(error.status == 401)
      #expect(error.code == "AUTH_REQUIRED")
    }
    #expect(store.sessionExpired)
  }

  @MainActor private func makeStore(_ probe: BoardUploadProbe) -> (JourneyStore, String, URL) {
    let baseURL = "https://upload-" + UUID().uuidString.lowercased() + ".invalid"
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [BoardUploadProtocol.self]
    BoardUploadProtocol.register(probe, host: URL(string: baseURL)!.host!)
    let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    return (
      JourneyStore(
        urlSession: URLSession(configuration: configuration), serverURL: baseURL,
        storageDirectory: directory), baseURL, directory
    )
  }

  @MainActor private func clean(_ store: JourneyStore, baseURL: String, directory: URL) {
    store.stopPolling()
    BoardUploadProtocol.register(nil, host: URL(string: baseURL)!.host!)
    try? FileManager.default.removeItem(at: directory)
  }
}

private final class BoardUploadProbe {
  private let lock = NSLock()
  private var received: [URLRequest] = []
  private let failingVariant: String?
  var requests: [URLRequest] { lock.withLock { received } }

  init(failingVariant: String? = nil) { self.failingVariant = failingVariant }

  func respond(_ request: URLRequest) throws -> (Int, Data) {
    var saved = request
    saved.httpBody = try body(request)
    lock.withLock { received.append(saved) }
    let path = request.url!.path
    if path == "/binary" { return (200, Data([0, 255, 128, 14])) }
    if path == "/empty" { return (204, Data()) }
    if path == "/unauthorized" {
      return (401, Data(#"{"error":{"code":"AUTH_REQUIRED","message":"请登录"}}"#.utf8))
    }
    if let failingVariant, request.url?.query == "variant=" + failingVariant {
      return (413, Data(#"{"error":{"code":"ASSET_TOO_LARGE","message":"文件太大"}}"#.utf8))
    }
    let result: JSON
    switch path {
    case "/api/auth/login":
      result = .object([
        "user": .object(["id": .string("upload-user")]), "csrfToken": .string("upload-token"),
      ])
    case "/api/trips": result = .object(["trips": .array([])])
    case "/api/clock":
      result = .object([
        "leaseId": .string("upload-lease"),
        "serverTime": .number(Date().timeIntervalSince1970 * 1000),
        "expiresAt": .number(Date().timeIntervalSince1970 * 1000 + 86_400_000),
      ])
    default: result = .object(["ok": .bool(true)])
    }
    return (200, try JSONEncoder().encode(result))
  }

  func body(_ request: URLRequest) throws -> Data {
    if let data = request.httpBody { return data }
    guard let stream = request.httpBodyStream else { return Data() }
    stream.open()
    defer { stream.close() }
    var data = Data()
    var buffer = [UInt8](repeating: 0, count: 4096)
    while stream.hasBytesAvailable {
      let count = stream.read(&buffer, maxLength: buffer.count)
      if count < 0 { throw stream.streamError ?? URLError(.cannotDecodeRawData) }
      if count == 0 { break }
      data.append(buffer, count: count)
    }
    return data
  }
}

private final class BoardUploadProtocol: URLProtocol {
  private static let lock = NSLock()
  private static var probes: [String: BoardUploadProbe] = [:]

  static func register(_ probe: BoardUploadProbe?, host: String) {
    lock.withLock { probes[host] = probe }
  }

  override class func canInit(with request: URLRequest) -> Bool { true }
  override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
  override func startLoading() {
    guard let host = request.url?.host, let probe = Self.lock.withLock({ Self.probes[host] }) else {
      client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost))
      return
    }
    do {
      let (status, data) = try probe.respond(request)
      let response = HTTPURLResponse(
        url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!
      client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
      client?.urlProtocol(self, didLoad: data)
      client?.urlProtocolDidFinishLoading(self)
    } catch { client?.urlProtocol(self, didFailWithError: error) }
  }
  override func stopLoading() {}
}
