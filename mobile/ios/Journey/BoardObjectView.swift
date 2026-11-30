import SwiftUI

struct BoardObjectView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.colorScheme) private var colorScheme
  let item: JSON
  let size: CGSize
  let zoom: CGFloat
  let imageZoom: CGFloat
  let tripID: String
  let accountID: String
  let baseURL: String
  @Binding var galleryIndex: Int
  let playback: BoardGIFPlayback
  let reduceMotion: Bool
  let canPlayGIF: Bool
  let playGIF: () -> Void
  let finishGIF: () -> Void

  var body: some View {
    let type = item["content"]["type"].string
    let locked = JSRules.truthy(JSRules.coalesce(item["style"]["locked"], item["locked"]))
    let highlighter = BoardDisplay.isHighlighter(item)
    content(type: type, highlighter: highlighter)
      .frame(width: size.width, height: size.height, alignment: .topLeading)
      .overlay(alignment: .topTrailing) {
        if locked {
          Image(systemName: "lock.fill")
            .font(.system(size: 11, weight: .semibold)).padding(5)
            .foregroundStyle(palette.text).background(palette.surface, in: Capsule())
            .scaleEffect(1 / zoom, anchor: .topTrailing)
            .accessibilityHidden(true)
        }
      }
      .rotationEffect(.degrees(BoardDisplay.itemRotation(item)))
      .scaleEffect(zoom)
      .blendMode(highlighter ? (colorScheme == .dark ? .screen : .multiply) : .normal)
      .accessibilityElement(children: .contain)
      .accessibilityLabel(label(type))
      .accessibilityValue(locked ? "已锁定" : "")
      .accessibilityIdentifier("board.item." + item.id)
  }

  @ViewBuilder private func content(type: String, highlighter: Bool) -> some View {
    switch type {
    case "image", "gallery":
      BoardMediaView(
        item: item, size: size, imageZoom: imageZoom, tripID: tripID, accountID: accountID,
        baseURL: baseURL, index: $galleryIndex, playback: playback, reduceMotion: reduceMotion,
        canPlayGIF: canPlayGIF, playGIF: playGIF, finishGIF: finishGIF)
    case "stroke":
      let style = item["style"]
      let points = item["content"]["points"].array.compactMap { value -> CGPoint? in
        let pair = value.array
        guard pair.count == 2 else { return nil }
        return CGPoint(x: pair[0].number, y: pair[1].number)
      }
      let look = BoardDisplay.strokeLook(
        tool: highlighter ? "highlighter" : "pen", color: style["color"].string,
        size: style["size"].isNull ? nil : style["size"].number)
      BoardStrokePath(points).path.stroke(
        palette.boardColor(look.token).opacity(look.opacity),
        style: StrokeStyle(lineWidth: look.width, lineCap: .round, lineJoin: .round))
        .allowsHitTesting(false)
    default:
      BoardStickerView(item: item, size: size, zoom: zoom)
    }
  }

  private func label(_ type: String) -> String {
    switch type {
    case "note": "便签"
    case "text": "文字"
    case "emoji": "表情"
    case "todo": "待办"
    case "section": "分区"
    case "widget": "小组件"
    case "image": "图片"
    case "gallery": "图库"
    case "stroke": BoardDisplay.isHighlighter(item) ? "荧光笔" : "笔迹"
    default: "未知对象"
    }
  }
}
