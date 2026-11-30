import CoreGraphics
import Foundation
import ImageIO
import Observation
import Testing
import UniformTypeIdentifiers

@testable import Journey

struct BoardMediaTests {
  @Test func staticThumbnailUsesPhysicalPixels() {
    let content: JSON = .object(["assetId": .string("photo-1")])
    let edge = request(content, pixelEdge: 400)
    #expect(edge.url?.absoluteString == "http://127.0.0.1:4322/api/trips/trip-1/assets/photo-1?variant=thumb")
    #expect(edge.fallbackURL?.query == "variant=full")
    #expect(edge.maxPixelSize == 512)
    let aboveEdge = request(content, pixelEdge: 400.1)
    #expect(aboveEdge.url?.query == "variant=full")
    #expect(aboveEdge.fallbackURL == nil)
  }

  @Test func GIFVariantsFollowPlayback() {
    let content: JSON = .object(["assetId": .string("gif-1"), "mime": .string("image/GIF")])
    #expect(request(content, pixelEdge: 900).url?.query == "variant=thumb")
    #expect(request(content, pixelEdge: 900).fallbackURL?.query == "variant=full")
    for playback in [BoardGIFPlayback.automatic, .once] {
      let active = request(content, pixelEdge: 144, playback: playback)
      #expect(active.url?.query == "variant=full")
      #expect(active.fallbackURL == nil)
    }
  }

  @Test func legacyImageSourcesUseTheConfiguredServer() {
    let request = BoardMediaRequest(
      content: .object(["src": .string("/api/me/stickers/old-sticker")]), tripID: "trip-1",
      baseURL: "http://127.0.0.1:4322", pixelEdge: 240, playback: .still, attempt: 1)
    #expect(request.url?.absoluteString == "http://127.0.0.1:4322/api/me/stickers/old-sticker")
    #expect(request.fallbackURL == nil)
    #expect(request.attempt == 1)
  }

  @Test func GIFSelectionUsesViewportWidthDistanceAndCurrentGallerySlide() {
    let photo: JSON = .object(["type": .string("image"), "animated": .bool(true)])
    let gallery: JSON = .object(["type": .string("gallery"), "images": .array([.object([:]), photo])])
    let nearest = (0..<13).map { item("gif-\($0)", x: 126 - Double($0), width: 48, content: photo) }
    let items = [item("narrow", x: 126, width: 47.99, content: photo),
                 item("outside", x: 305, width: 48, content: photo),
                 item("gallery", x: 126, width: 48, content: gallery)] + nearest.reversed()
    let viewport = BoardViewport(k: 1)
    let stage = CGSize(width: 300, height: 160)
    let eligible = BoardGIFPlayback.eligibleIDs(items, galleryIndices: [:], viewport: viewport, stage: stage)
    #expect(eligible == nearest.map(\.id))
    #expect(BoardGIFPlayback.selectedIDs(eligible, manual: nil) == Set(nearest.prefix(12).map(\.id)))
    #expect(BoardGIFPlayback.selectedIDs(eligible, manual: ["gif-12", "outside"]) == ["gif-12"])
    let galleryEligible = BoardGIFPlayback.eligibleIDs(items, galleryIndices: ["gallery": 1],
                                                       viewport: viewport, stage: stage)
    #expect(galleryEligible.contains("gallery"))
    let edge = item("rotated", x: 305, width: 48, rotation: 45, content: photo)
    #expect(BoardGIFPlayback.eligibleIDs([edge], galleryIndices: [:], viewport: viewport, stage: stage) == ["rotated"])
  }

  @MainActor @Test func imageRemainsVisibleWhileAReplacementLoads() async throws {
    let model = BoardMediaImageModel()
    let content: JSON = .object(["assetId": .string("photo-1")])
    let data = try gif()
    await model.load(request(content, pixelEdge: 400)) { _ in data }
    let old = try #require(model.image)
    var fallbackRequested = false
    await model.load(request(content, pixelEdge: 200)) { url in
      #expect(model.image === old)
      if url.query == "variant=thumb" { throw URLError(.fileDoesNotExist) }
      fallbackRequested = true
      return data
    }
    #expect(fallbackRequested)
    #expect(model.image != nil)
    #expect(model.failed == false)
  }

  @MainActor @Test func manualPlaybackCompletesOneRoundEvenForAnInfiniteGIF() async throws {
    let model = BoardMediaImageModel()
    let content: JSON = .object(["assetId": .string("gif-1"), "animated": .bool(true)])
    let data = try gif()
    let limit = Task { @MainActor in
      // A looping playback would be cancelled by this timeout.
      try await Task.sleep(for: .seconds(3))
    }
    defer { limit.cancel() }
    await withTaskGroup(of: Bool.self) { group in
      group.addTask { @MainActor in
        await model.load(request(content, pixelEdge: 240, playback: .once)) { _ in data }
        return !Task.isCancelled
      }
      group.addTask {
        _ = try? await limit.value
        return false
      }
      #expect(await group.next() == true)
      group.cancelAll()
      limit.cancel()
    }
    #expect(model.isPlaying == false)
    let last = try #require(model.image?.dataProvider?.data) as Data
    let decoder = try BoardMediaDecoder(data: data, maxPixelSize: 256)
    let secondFrame = try await decoder.frame(1)
    #expect(last == (try #require(secondFrame.dataProvider?.data) as Data))
  }

  @MainActor @Test func resizedGIFResumesItsCurrentFrame() async throws {
    let model = BoardMediaImageModel()
    let content: JSON = .object(["assetId": .string("gif-1"), "animated": .bool(true)])
    let data = try gif(secondDelay: 1)
    let decoder = try BoardMediaDecoder(data: data, maxPixelSize: 256)
    let second = try await decoder.frame(1)
    let expected = try #require(second.dataProvider?.data) as Data
    func displayedPixels() -> Data? { model.image?.dataProvider?.data.map { $0 as Data } }

    let initial = Task { await model.load(request(content, pixelEdge: 128, playback: .automatic)) { _ in data } }
    defer { initial.cancel() }
    let clock = ContinuousClock()
    let deadline = clock.now + .seconds(3)
    while displayedPixels() != expected && clock.now < deadline {
      try await Task.sleep(for: .milliseconds(10))
    }
    try #require(displayedPixels() == expected)
    initial.cancel()
    await initial.value

    let (updates, observations) = AsyncStream<Void>.makeStream()
    withObservationTracking {
      _ = model.image
    } onChange: {
      observations.yield()
      observations.finish()
    }
    let timeout = Task {
      try await Task.sleep(for: .seconds(3))
      observations.finish()
    }
    let resized = Task { await model.load(request(content, pixelEdge: 256, playback: .automatic)) { _ in data } }
    defer {
      timeout.cancel()
      resized.cancel()
    }
    var iterator = updates.makeAsyncIterator()
    try #require(await iterator.next() != nil)
    #expect(displayedPixels() == expected)
  }

  private func request(_ content: JSON, pixelEdge: CGFloat, playback: BoardGIFPlayback = .still) -> BoardMediaRequest {
    BoardMediaRequest(content: content, tripID: "trip-1", baseURL: "http://127.0.0.1:4322/",
                      pixelEdge: pixelEdge, playback: playback, attempt: 0)
  }

  private func item(_ id: String, x: Double, width: Double, rotation: Double = 0, content: JSON) -> JSON {
    .object([
      "id": .string(id), "content": content,
      "frame": .object([
        "x": .number(x), "y": .number(56), "w": .number(width), "h": .number(48),
        "rotation": .number(rotation),
      ]),
    ])
  }

  @Test func imageIODecodesDifferentGIFFramesAndTheirTiming() async throws {
    let data = try gif()
    let decoder = try BoardMediaDecoder(data: data, maxPixelSize: 128)
    #expect(decoder.frameCount == 2)
    #expect(decoder.loopCount == 0)
    let first = try await decoder.frame(0)
    let second = try await decoder.frame(1)
    #expect(first.width == 3)
    #expect(first.height == 2)
    let firstData = try #require(first.dataProvider?.data) as Data
    let secondData = try #require(second.dataProvider?.data) as Data
    #expect(firstData != secondData)
    let firstDelay = await decoder.delay(0)
    let secondDelay = await decoder.delay(1)
    #expect(abs(firstDelay - 0.04) < 0.001)
    #expect(abs(secondDelay - 0.17) < 0.001)
  }

  @Test func imageIOAppliesPhotoOrientation() async throws {
    let data = NSMutableData()
    let destination = try #require(CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil))
    CGImageDestinationAddImage(destination, try image(red: 1, blue: 0), [
      kCGImagePropertyOrientation: 6,
    ] as CFDictionary)
    #expect(CGImageDestinationFinalize(destination))
    let decoder = try BoardMediaDecoder(data: data as Data, maxPixelSize: 128)
    let decoded = try await decoder.frame(0)
    #expect(decoded.width == 2)
    #expect(decoded.height == 3)
  }

  @Test func corruptImagesReportDecodeFailure() {
    #expect(throws: (any Error).self) {
      try BoardMediaDecoder(data: Data("invalid image".utf8), maxPixelSize: 128)
    }
  }

  private func gif(secondDelay: Double = 0.17) throws -> Data {
    let data = NSMutableData()
    let destination = try #require(CGImageDestinationCreateWithData(data, UTType.gif.identifier as CFString, 2, nil))
    CGImageDestinationSetProperties(destination, [
      kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFLoopCount: 0],
    ] as CFDictionary)
    for (red, blue, delay) in [(1.0, 0.0, 0.04), (0.0, 1.0, secondDelay)] {
      CGImageDestinationAddImage(destination, try image(red: red, blue: blue), [
        kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFDelayTime: delay],
      ] as CFDictionary)
    }
    #expect(CGImageDestinationFinalize(destination))
    return data as Data
  }

  private func image(red: Double, blue: Double) throws -> CGImage {
    let context = try #require(CGContext(
      data: nil, width: 3, height: 2, bitsPerComponent: 8, bytesPerRow: 12,
      space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
    context.setFillColor(CGColor(red: red, green: 0, blue: blue, alpha: 1))
    context.fill(CGRect(x: 0, y: 0, width: 3, height: 2))
    return try #require(context.makeImage())
  }
}
