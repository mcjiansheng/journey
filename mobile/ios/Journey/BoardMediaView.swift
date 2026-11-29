import SwiftUI

struct BoardMediaView: View {
  @Environment(\.journeyPalette) private var palette
  @State private var index = 0
  var item: JSON
  var size: CGSize
  var zoom: CGFloat
  var tripID: String
  var baseURL: String

  private var gallery: Bool { item["content"]["type"].string == "gallery" }
  private var images: [JSON] { item["content"]["images"].array }
  private var currentIndex: Int { images.isEmpty ? 0 : min(index, images.count - 1) }
  private var content: JSON { gallery ? (images.isEmpty ? .null : images[currentIndex]) : item["content"] }
  private var frameStyle: String { BoardDisplay.frameStyle(item) }
  private var padding: EdgeInsets {
    if gallery { return BoardDisplay.galleryPadding(frameStyle) }
    switch frameStyle {
    case "polaroid": return EdgeInsets(top: 8, leading: 8, bottom: 32, trailing: 8)
    case "stamp": return EdgeInsets(top: 9, leading: 9, bottom: 9, trailing: 9)
    case "card": return EdgeInsets(top: 6, leading: 6, bottom: 6, trailing: 6)
    case "circle": return EdgeInsets(top: 4, leading: 4, bottom: 4, trailing: 4)
    default: return EdgeInsets()
    }
  }
  private var windowSize: CGSize {
    CGSize(width: max(1, size.width - padding.leading - padding.trailing),
           height: max(1, size.height - padding.top - padding.bottom))
  }
  private var surface: Color {
    if frameStyle == "sticker" { return .clear }
    return gallery && frameStyle != "card" && frameStyle != "polaroid"
      ? palette.elevated : palette.surface
  }
  private var innerRadius: CGFloat {
    if frameStyle == "sticker" || frameStyle == "stamp" || frameStyle == "polaroid" { return 0 }
    if frameStyle == "tape" { return 2 }
    if frameStyle == "card" { return gallery ? 12 : 11 }
    return 12
  }
  var body: some View {
    ZStack(alignment: .topLeading) {
      ZStack(alignment: .topLeading) {
        surface
        if content.isNull {
          Label("图库", systemImage: "photo.on.rectangle")
            .font(.system(size: 14, weight: .semibold)).foregroundStyle(palette.muted)
            .frame(width: windowSize.width, height: windowSize.height)
            .offset(x: padding.leading, y: padding.top)
        } else {
          BoardMediaPhotoView(
            content: content, size: windowSize, zoom: zoom, tripID: tripID, baseURL: baseURL,
            contain: frameStyle == "sticker", cropped: gallery)
            .clipShape(RoundedRectangle(cornerRadius: innerRadius))
            .offset(x: padding.leading, y: padding.top)
        }
        if frameStyle == "polaroid", !gallery, !content["caption"].string.isEmpty {
          Text(content["caption"].string)
            .font(.system(size: 12)).foregroundStyle(palette.muted).lineLimit(1)
            .frame(width: max(1, size.width - 16), height: 16)
            .position(x: size.width / 2, y: size.height - 16)
        }
      }
      .frame(width: size.width, height: size.height)
      .mask { BoardMediaOutline(frameStyle: frameStyle, gallery: gallery).fill(style: FillStyle(eoFill: true)) }
      .shadow(color: .black.opacity(frameStyle == "sticker" ? 0.2 : 0.22),
              radius: frameStyle == "sticker" ? 5 : 7, y: frameStyle == "sticker" ? 3 : 4)
      if frameStyle == "tape" { BoardMediaTapeView(size: size) }
      if content["animated"].bool || content["mime"].string == "image/gif" {
        Text("GIF").font(.system(size: 10, weight: .bold)).foregroundStyle(.white)
          .padding(.horizontal, 5).padding(.vertical, 3)
          .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 4))
          .offset(x: padding.leading + 6, y: padding.top + 6).accessibilityHidden(true)
      }
      if gallery && images.count > 1 {
        BoardMediaGalleryControls(index: currentIndex, count: images.count, size: windowSize,
                                  previous: previous, next: next)
          .offset(x: padding.leading, y: padding.top)
      }
    }.frame(width: size.width, height: size.height, alignment: .topLeading)
      .accessibilityElement(children: .contain)
      .accessibilityLabel(gallery ? "图库，第 \(currentIndex + 1) 张，共 \(images.count) 张" : "图片")
      .onChange(of: images.count) { _, count in index = min(index, max(0, count - 1)) }
  }

  private func previous() { index = (currentIndex - 1 + images.count) % images.count }
  private func next() { index = (currentIndex + 1) % images.count }
}
