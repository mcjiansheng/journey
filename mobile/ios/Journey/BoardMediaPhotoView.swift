import SwiftUI

/// The image window, independent of its surrounding card or gallery frame.
struct BoardMediaPhotoView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.displayScale) private var displayScale
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.scenePhase) private var scenePhase
  @AppStorage("journey.reducedMotion") private var motion = "system"
  @StateObject private var model = BoardMediaImageModel()
  @State private var attempt = 0
  var content: JSON
  var size: CGSize
  var zoom: CGFloat
  var tripID: String
  var baseURL: String
  var contain = false
  var cropped = false

  private var imageBox: CGRect {
    let width = content["width"].number > 0 ? content["width"].number : size.width
    let height = content["height"].number > 0 ? content["height"].number : size.height
    let scale = contain ? min(size.width / width, size.height / height)
      : max(size.width / width, size.height / height)
    let crop = content["crop"]
    let cropZoom = cropped && crop["zoom"].number > 0 ? crop["zoom"].number : 1
    let w = width * scale * cropZoom
    let h = height * scale * cropZoom
    return CGRect(
      x: (size.width - w) / 2 - (cropped ? crop["x"].number * (w - size.width) / 2 : 0),
      y: (size.height - h) / 2 - (cropped ? crop["y"].number * (h - size.height) / 2 : 0),
      width: w, height: h)
  }
  private var request: BoardMediaRequest {
    BoardMediaRequest(
      content: content, tripID: tripID, baseURL: baseURL,
      visibleEdge: max(size.width, size.height) * zoom,
      pixelEdge: max(imageBox.width, imageBox.height) * zoom * displayScale,
      animate: scenePhase == .active && motion != "true" && (motion != "system" || !reduceMotion),
      attempt: attempt)
  }
  var body: some View {
    ZStack(alignment: .topLeading) {
      if let image = model.image {
        Image(decorative: image, scale: 1)
          .resizable()
          .frame(width: imageBox.width, height: imageBox.height)
          .position(x: imageBox.midX, y: imageBox.midY)
      } else if model.failed {
        VStack(spacing: 8) {
          Text("图片未能载入").font(.system(size: 13))
          Button("重试") { attempt += 1 }.font(.system(size: 13, weight: .semibold))
        }.foregroundStyle(palette.muted).frame(width: size.width, height: size.height)
      } else {
        palette.text.opacity(0.06)
      }
    }
    .frame(width: size.width, height: size.height)
    .clipped()
    .task(id: request) { await model.load(request) }
    .accessibilityLabel(content["caption"].string.isEmpty ? "图片" : content["caption"].string)
  }
}
