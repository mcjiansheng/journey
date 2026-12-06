import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

struct BoardPreparedImage: Sendable {
  let full: Data
  let thumb: Data
  let mime: String
  let thumbMime: String
  let width: Int
  let height: Int
  let animated: Bool
  let converted: Bool
}

struct BoardUploadedImage: Sendable {
  let assetID: String
  let width: Int
  let height: Int
  let mime: String
  let animated: Bool
  let converted: Bool
}

enum BoardImageUploadError: LocalizedError, Equatable {
  case tooLarge, unreadable, cannotCompress

  var errorDescription: String? {
    switch self {
    case .tooLarge: "图片文件过大（超过 40MB）"
    case .unreadable: "这张图片无法读取，换一张试试"
    case .cannotCompress: "图片压缩后仍然太大，换一张试试"
    }
  }
}

enum BoardMediaUpload {
  // These margins and encoding steps follow processImageFile in board-sync.js.
  static let fullLimit = Int((1.4 * 1024 * 1024).rounded())
  static let gifLimit = 5 * 1024 * 1024
  static let thumbLimit = 280 * 1024
  static let inputLimit = 40 * 1024 * 1024

  static func prepare(_ data: Data, keepAlpha: Bool = true) throws -> BoardPreparedImage {
    guard data.count <= inputLimit else { throw BoardImageUploadError.tooLarge }
    guard
      let source = CGImageSourceCreateWithData(
        data as CFData,
        [
          kCGImageSourceShouldCache: false
        ] as CFDictionary), CGImageSourceGetCount(source) > 0,
      let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
      let sourceWidth = properties[kCGImagePropertyPixelWidth] as? Int,
      let sourceHeight = properties[kCGImagePropertyPixelHeight] as? Int,
      sourceWidth > 0, sourceHeight > 0
    else { throw BoardImageUploadError.unreadable }
    let orientation = properties[kCGImagePropertyOrientation] as? Int ?? 1
    let rotated = (5...8).contains(orientation)
    let width = rotated ? sourceHeight : sourceWidth
    let height = rotated ? sourceWidth : sourceHeight
    let type = CGImageSourceGetType(source).map { $0 as String } ?? ""
    let mime = UTType(type)?.preferredMIMEType ?? ""
    let isGIF = type == UTType.gif.identifier
    let thumb = try encodeUnder(source, maxSide: 400, type: .jpeg, limit: thumbLimit)

    if isGIF, data.count <= gifLimit {
      return BoardPreparedImage(
        full: data, thumb: thumb, mime: "image/gif", thumbMime: "image/jpeg",
        width: width, height: height, animated: true, converted: false)
    }
    if !isGIF, data.count <= fullLimit, max(width, height) <= 2048,
      ["image/jpeg", "image/png", "image/webp"].contains(mime)
    {
      return BoardPreparedImage(
        full: data, thumb: thumb, mime: mime, thumbMime: "image/jpeg",
        width: width, height: height, animated: false, converted: false)
    }
    let alpha = keepAlpha && ["image/png", "image/webp", "image/gif"].contains(mime)
    // ImageIO has no WebP encoder. PNG preserves transparency on that branch.
    let outputType: UTType = alpha ? .png : .jpeg
    let full = try encodeUnder(source, maxSide: 2048, type: outputType, limit: fullLimit)
    return BoardPreparedImage(
      full: full, thumb: thumb, mime: alpha ? "image/png" : "image/jpeg",
      thumbMime: "image/jpeg", width: width, height: height,
      animated: false, converted: isGIF)
  }

  static func prepareInBackground(_ data: Data, keepAlpha: Bool = true) async throws
    -> BoardPreparedImage
  {
    try await BoardImagePreparation.shared.prepare(data, keepAlpha: keepAlpha)
  }

  @MainActor static func upload(_ data: Data, tripID: String, journey: JourneyStore) async throws
    -> BoardUploadedImage
  {
    let accountID = journey.user.id
    let baseURL = journey.baseURL
    let prepared = try await prepareInBackground(data)
    try Task.checkCancellation()
    guard journey.user.id == accountID, journey.baseURL == baseURL else {
      throw APIError(message: "账号已切换", code: "SESSION_CHANGED")
    }
    let assetID = UUID().uuidString.lowercased()
    let path = "/api/trips/\(tripID)/assets/\(assetID)"
    _ = try await journey.raw(
      path + "?variant=full", method: "PUT", body: prepared.full, contentType: prepared.mime)
    _ = try await journey.raw(
      path + "?variant=thumb", method: "PUT", body: prepared.thumb, contentType: prepared.thumbMime)
    return BoardUploadedImage(
      assetID: assetID, width: prepared.width, height: prepared.height,
      mime: prepared.mime, animated: prepared.animated, converted: prepared.converted)
  }

  private static func encodeUnder(_ source: CGImageSource, maxSide: Int, type: UTType, limit: Int)
    throws -> Data
  {
    for fraction in [1.0, 0.75, 0.5, 0.35, 0.25] {
      let side = max(1, Int((Double(maxSide) * fraction).rounded()))
      guard
        let decoded = CGImageSourceCreateThumbnailAtIndex(
          source, 0,
          [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: side,
            kCGImageSourceShouldCache: false,
          ] as CFDictionary)
      else { throw BoardImageUploadError.unreadable }
      let image = type == .jpeg ? try opaque(decoded) : decoded
      for quality in type == .png ? [1.0] : [0.88, 0.76, 0.62, 0.5] {
        let data = NSMutableData()
        guard
          let destination = CGImageDestinationCreateWithData(
            data, type.identifier as CFString, 1, nil)
        else {
          throw BoardImageUploadError.cannotCompress
        }
        CGImageDestinationAddImage(
          destination, image,
          [
            kCGImageDestinationLossyCompressionQuality: quality
          ] as CFDictionary)
        if CGImageDestinationFinalize(destination), data.length <= limit { return data as Data }
      }
    }
    throw BoardImageUploadError.cannotCompress
  }

  private static func opaque(_ image: CGImage) throws -> CGImage {
    guard
      let context = CGContext(
        data: nil, width: image.width, height: image.height,
        bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
    else {
      throw BoardImageUploadError.unreadable
    }
    let rect = CGRect(x: 0, y: 0, width: image.width, height: image.height)
    context.setFillColor(CGColor(gray: 0, alpha: 1))
    context.fill(rect)
    context.draw(image, in: rect)
    guard let result = context.makeImage() else { throw BoardImageUploadError.unreadable }
    return result
  }
}

private actor BoardImagePreparation {
  static let shared = BoardImagePreparation()

  func prepare(_ data: Data, keepAlpha: Bool) throws -> BoardPreparedImage {
    try Task.checkCancellation()
    return try BoardMediaUpload.prepare(data, keepAlpha: keepAlpha)
  }
}
