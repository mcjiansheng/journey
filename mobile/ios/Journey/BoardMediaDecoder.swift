import Foundation
import ImageIO

/// Keeps compressed data and decodes only the frame currently being displayed.
/// ImageIO's thumbnail transform also applies EXIF orientation to still images.
actor BoardMediaDecoder {
  private let source: CGImageSource
  private let maxPixelSize: Int
  nonisolated let frameCount: Int
  nonisolated let loopCount: Int

  init(data: Data, maxPixelSize: Int) throws {
    guard let source = CGImageSourceCreateWithData(data as CFData, [
      kCGImageSourceShouldCache: false,
    ] as CFDictionary) else { throw CocoaError(.fileReadCorruptFile) }
    let count = CGImageSourceGetCount(source)
    guard count > 0 else { throw CocoaError(.fileReadCorruptFile) }
    self.source = source
    self.maxPixelSize = maxPixelSize
    frameCount = count
    let properties = CGImageSourceCopyProperties(source, nil) as? [CFString: Any]
    let gif = properties?[kCGImagePropertyGIFDictionary] as? [CFString: Any]
    loopCount = gif?[kCGImagePropertyGIFLoopCount] as? Int ?? 1
  }

  func frame(_ index: Int) throws -> CGImage {
    guard let image = CGImageSourceCreateThumbnailAtIndex(source, index, [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceCreateThumbnailWithTransform: true,
      kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
      kCGImageSourceShouldCache: false,
    ] as CFDictionary) else { throw CocoaError(.fileReadCorruptFile) }
    return image
  }

  func delay(_ index: Int) -> TimeInterval {
    let properties = CGImageSourceCopyPropertiesAtIndex(source, index, nil) as? [CFString: Any]
    let gif = properties?[kCGImagePropertyGIFDictionary] as? [CFString: Any]
    let value = (gif?[kCGImagePropertyGIFUnclampedDelayTime] as? Double)
      ?? (gif?[kCGImagePropertyGIFDelayTime] as? Double) ?? 0.1
    // Browsers use 100ms for GIF delays below two hundredths of a second.
    return value < 0.02 ? 0.1 : value
  }
}
