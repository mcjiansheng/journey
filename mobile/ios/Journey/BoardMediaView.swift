import SwiftUI

struct BoardMediaView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.boardImageExportResources) private var exportResources
  var item: JSON
  var size: CGSize
  var imageZoom: CGFloat
  var tripID: String
  var accountID: String
  var baseURL: String
  @Binding var index: Int
  var playback: BoardGIFPlayback
  var reduceMotion: Bool
  var canPlayGIF: Bool
  var playGIF: () -> Void
  var finishGIF: () -> Void

  private var gallery: Bool { item["content"]["type"].string == "gallery" }
  private var images: [JSON] { item["content"]["images"].array }
  private var currentIndex: Int { images.isEmpty ? 0 : min(index, images.count - 1) }
  private var content: JSON { BoardMediaRequest.photoContent(item, galleryIndex: index) }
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
            content: content, size: windowSize, imageZoom: imageZoom, tripID: tripID,
            accountID: accountID, baseURL: baseURL, playback: playback,
            reduceMotion: reduceMotion, canPlayGIF: canPlayGIF, playGIF: playGIF, finishGIF: finishGIF,
            contain: frameStyle == "sticker", cropped: gallery)
            .id(BoardMediaRequest.assetKey(content))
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
      if gallery && images.count > 1 && exportResources == nil {
        BoardMediaGalleryControls(index: currentIndex, count: images.count, size: windowSize,
                                  previous: previous, next: next)
          .offset(x: padding.leading, y: padding.top)
      }
    }.frame(width: size.width, height: size.height, alignment: .topLeading)
      .accessibilityElement(children: .contain)
      .accessibilityLabel(gallery ? "图库，第 \(currentIndex + 1) 张，共 \(images.count) 张" : "图片")
      .onChange(of: images.count) { _, count in
        if index >= count && index != 0 { index = max(0, count - 1) }
      }
  }

  private func previous() { index = (currentIndex - 1 + images.count) % images.count }
  private func next() { index = (currentIndex + 1) % images.count }
}
