import Foundation

/// Asset variants are stored separately. Animated content keeps the full GIF because
/// the web uploader writes its thumbnail as a still JPEG.
struct BoardMediaRequest: Hashable {
  let url: URL?
  let fallbackURL: URL?
  let maxPixelSize: Int
  let animate: Bool
  let attempt: Int

  init(content: JSON, tripID: String, baseURL: String, visibleEdge: CGFloat,
       pixelEdge: CGFloat, animate: Bool, attempt: Int) {
    let animated = content["animated"].bool || content["mime"].string == "image/gif"
    let thumbnail = !animated && visibleEdge <= 320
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
    // Stable decoding sizes keep a pinch from starting a decode for every pixel.
    maxPixelSize = max(128, Int(ceil(pixelEdge / 128)) * 128)
    self.animate = animate
    self.attempt = attempt
  }
}
