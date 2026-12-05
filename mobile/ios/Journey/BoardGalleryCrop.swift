import CoreGraphics
import Foundation

enum BoardGalleryCrop {
  static let centered: JSON = .object(["x": .number(0), "y": .number(0), "zoom": .number(1)])

  static func normalized(_ crop: JSON) -> JSON {
    func value(_ name: String, lower: Double, upper: Double, fallback: Double = 0) -> JSON {
      let number = crop[name].isNull ? fallback : crop[name].number
      return .number((min(upper, max(lower, number)) * 1000).rounded() / 1000)
    }
    return .object([
      "x": value("x", lower: -1, upper: 1), "y": value("y", lower: -1, upper: 1),
      "zoom": value("zoom", lower: 1, upper: 4, fallback: 1),
    ])
  }

  static func imageBox(_ image: JSON, window: CGSize) -> CGRect {
    let width = image["width"].number > 0 ? image["width"].number : 1
    let height = image["height"].number > 0 ? image["height"].number : 1
    let crop = image["crop"]
    let zoom = crop["zoom"].number > 0 ? crop["zoom"].number : 1
    let scale = max(window.width / width, window.height / height) * zoom
    let drawnWidth = width * scale
    let drawnHeight = height * scale
    return CGRect(
      x: (window.width - drawnWidth) / 2 - crop["x"].number * (drawnWidth - window.width) / 2,
      y: (window.height - drawnHeight) / 2 - crop["y"].number * (drawnHeight - window.height) / 2,
      width: drawnWidth, height: drawnHeight)
  }

  static func moving(_ image: JSON, window: CGSize, translation: CGSize, magnification: CGFloat = 1) -> JSON {
    var crop = image["crop"].isNull ? centered : image["crop"]
    crop["zoom"] = .number(min(4, max(1, (crop["zoom"].number > 0 ? crop["zoom"].number : 1) * magnification)))
    var scaled = image
    scaled["crop"] = crop
    let box = imageBox(scaled, window: window)
    let rangeX = box.width - window.width
    let rangeY = box.height - window.height
    crop["x"] = .number(rangeX > 0 ? min(1, max(-1, crop["x"].number - 2 * translation.width / rangeX)) : 0)
    crop["y"] = .number(rangeY > 0 ? min(1, max(-1, crop["y"].number - 2 * translation.height / rangeY)) : 0)
    return crop
  }

  static func replacingCrop(_ content: JSON, at index: Int, with crop: JSON) -> JSON {
    var result = content
    var images = content["images"].array
    guard images.indices.contains(index) else { return content }
    images[index]["crop"] = normalized(crop)
    result["images"] = .array(images)
    return result
  }
}
