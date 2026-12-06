import CoreGraphics
import Foundation

enum BoardGalleryResize {
  static let ratios = ["1:2", "9:16", "3:4", "1:1", "4:3", "16:9", "2:1"]

  static func ratioNumber(_ ratio: String) -> CGFloat { BoardDisplay.ratioValue(ratio) }

  static func snapRatio(_ value: CGFloat) -> String {
    var best = "1:1"
    var distance = CGFloat.infinity
    for ratio in ratios {
      let candidate = abs(log(ratioNumber(ratio)) - log(max(0.01, value)))
      if candidate < distance {
        best = ratio
        distance = candidate
      }
    }
    return best
  }

  static func drag(_ item: JSON, frame: BoardEditFrame, point: CGPoint, side: String)
    -> (frame: BoardEditFrame, ratio: String)
  {
    let local = BoardEditGeometry.toLocal(point, frame: frame)
    var width = frame.w
    var height = frame.h
    switch side {
    case "e": width = max(60, local.x - frame.x)
    case "w": width = max(60, frame.x + frame.w - local.x)
    case "s": height = max(60, local.y - frame.y)
    case "n": height = max(60, frame.y + frame.h - local.y)
    default: break
    }
    let padding = BoardDisplay.galleryPadding(item["style"]["frameStyle"].string)
    let innerWidth = max(1, width - padding.leading - padding.trailing)
    let innerHeight = max(1, height - padding.top - padding.bottom)
    let ratio = snapRatio(innerWidth / innerHeight)
    if side == "e" || side == "w" {
      width = BoardEditGeometry.round(innerHeight * ratioNumber(ratio) + padding.leading + padding.trailing)
    } else {
      height = BoardEditGeometry.round(innerWidth / ratioNumber(ratio) + padding.top + padding.bottom)
    }
    var next = frame
    next.w = BoardEditGeometry.round(width)
    next.h = BoardEditGeometry.round(height)
    if side == "w" { next.x = BoardEditGeometry.round(frame.x + frame.w - width) }
    if side == "n" { next.y = BoardEditGeometry.round(frame.y + frame.h - height) }
    return (BoardEditGeometry.keepAnchor(frame, next, anchor: side), ratio)
  }

  static func resize(_ item: JSON, ratio: String) -> JSON {
    patch(item, ratio: ratio, frameStyle: item["style"]["frameStyle"].string)
  }

  static func reframe(_ item: JSON, frameStyle: String) -> JSON {
    let ratio = item["style"]["ratio"].string
    return patch(item, ratio: ratio.isEmpty ? "4:3" : ratio, frameStyle: frameStyle)
  }

  private static func patch(_ item: JSON, ratio: String, frameStyle: String) -> JSON {
    var frame = BoardEditFrame(item["frame"])
    let size = BoardDisplay.galleryFrameSize(frame.w, ratio: ratio, frameStyle: frameStyle)
    frame.w = size.width
    frame.h = size.height
    var style = item["style"]
    style["ratio"] = .string(ratio)
    style["frameStyle"] = .string(frameStyle.isEmpty ? "none" : frameStyle)
    return .object(["frame": frame.json, "style": style])
  }
}
