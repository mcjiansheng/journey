import Foundation

struct BoardMediaRequest: Hashable {
  let url: URL?
  let fallbackURL: URL?
  let maxPixelSize: Int
  let playback: BoardGIFPlayback
  let attempt: Int

  init(content: JSON, tripID: String, baseURL: String, pixelEdge: CGFloat,
       playback: BoardGIFPlayback, attempt: Int) {
    let thumbnail = Self.isGIF(content) ? playback == .still : pixelEdge <= 400
    let base = URL(string: baseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/")
    let assetID = content["assetId"].string
    if let base, !assetID.isEmpty {
      let asset = base.appendingPathComponent("api/trips")
        .appendingPathComponent(tripID).appendingPathComponent("assets")
        .appendingPathComponent(assetID)
      url = URL(string: asset.absoluteString + "?variant=" + (thumbnail ? "thumb" : "full"))
      fallbackURL = thumbnail ? URL(string: asset.absoluteString + "?variant=full") : nil
    } else {
      let source = content["src"].string
      url = source.isEmpty ? nil : URL(string: source, relativeTo: base)?.absoluteURL
      fallbackURL = nil
    }
    maxPixelSize = max(128, Int(ceil(pixelEdge / 128)) * 128)
    self.playback = playback
    self.attempt = attempt
  }

  static func isGIF(_ photo: JSON) -> Bool {
    photo["animated"].bool || photo["mime"].string.lowercased() == "image/gif"
  }

  static func assetKey(_ photo: JSON) -> String {
    let id = photo["assetId"].string
    return id.isEmpty ? photo["src"].string : id
  }

  static func photoContent(_ item: JSON, galleryIndex: Int) -> JSON {
    let content = item["content"]
    switch content["type"].string {
    case "image": return content
    case "gallery":
      let images = content["images"].array
      return images.isEmpty ? .null : images[min(galleryIndex, images.count - 1)]
    default: return .null
    }
  }
}
