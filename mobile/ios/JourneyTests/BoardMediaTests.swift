import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers

@testable import Journey

struct BoardMediaTests {
  @Test(arguments: [false, true])
  func assetVariantsKeepAnimatedGIFsPlaying(animated: Bool) {
    let content: JSON = .object([
      "assetId": .string("photo-1"), "animated": .bool(animated),
      "mime": .string(animated ? "image/gif" : "image/jpeg"),
    ])
    let small = BoardMediaRequest(
      content: content, tripID: "trip-1", baseURL: "http://127.0.0.1:4322",
      visibleEdge: 160, pixelEdge: 480, animate: true, attempt: 0)
    #expect(small.url?.absoluteString == "http://127.0.0.1:4322/api/trips/trip-1/assets/photo-1?variant=\(animated ? "full" : "thumb")")
    #expect(small.fallbackURL?.query == (animated ? nil : "variant=full"))
    #expect(small.maxPixelSize == 512)
    let large = BoardMediaRequest(
      content: content, tripID: "trip-1", baseURL: "http://127.0.0.1:4322/",
      visibleEdge: 400, pixelEdge: 1200, animate: false, attempt: 0)
    #expect(large.url?.query == "variant=full")
    #expect(large.fallbackURL == nil)
    #expect(large.animate == false)
  }

  @Test func legacyImageSourcesUseTheConfiguredServer() {
    let request = BoardMediaRequest(
      content: .object(["src": .string("/api/me/stickers/old-sticker")]), tripID: "trip-1",
      baseURL: "http://127.0.0.1:4322", visibleEdge: 80, pixelEdge: 240,
      animate: true, attempt: 1)
    #expect(request.url?.absoluteString == "http://127.0.0.1:4322/api/me/stickers/old-sticker")
    #expect(request.fallbackURL == nil)
    #expect(request.attempt == 1)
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

  private func gif() throws -> Data {
    let data = NSMutableData()
    let destination = try #require(CGImageDestinationCreateWithData(data, UTType.gif.identifier as CFString, 2, nil))
    CGImageDestinationSetProperties(destination, [
      kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFLoopCount: 0],
    ] as CFDictionary)
    for (red, blue, delay) in [(1.0, 0.0, 0.04), (0.0, 1.0, 0.17)] {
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
