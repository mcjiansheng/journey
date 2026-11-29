import SwiftUI

/// Display-only stickers. The board applies position, rotation and the shared z order.
struct BoardStickerView: View {
  let item: JSON
  let size: CGSize
  let zoom: CGFloat

  var body: some View {
    Group {
      switch item["content"]["type"].string {
      case "note": BoardNoteView(item: item, size: size)
      case "text": BoardTextView(item: item, size: size)
      case "emoji": BoardEmojiView(item: item, size: size)
      case "todo": BoardTodoView(item: item, size: size)
      case "section": BoardSectionView(item: item, size: size, zoom: zoom)
      case "widget": BoardWidgetPlaceholder(item: item, size: size)
      default: BoardWidgetPlaceholder(item: item, size: size, unknown: true)
      }
    }
    .frame(width: size.width, height: size.height, alignment: .topLeading)
  }
}
