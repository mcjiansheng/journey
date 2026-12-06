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
  let snapshot: JSON
  @Binding var galleryIndex: Int
  let playback: BoardGIFPlayback
  let reduceMotion: Bool
  let canPlayGIF: Bool
  let playGIF: () -> Void
  let finishGIF: () -> Void
  let selected: Bool
  let toggleTodo: (String) -> Void
  let toggleNote: (Int) -> Void
  /// Another member selecting or editing this item (B8), read by VoiceOver; the canvas draws
  /// their box (BoardPeerBox). Never set for the exported image.
  var peer: BoardPresence.Selection? = nil

  var body: some View {
    let type = item["content"]["type"].string
    let locked = BoardEditContent.isLocked(item)
    let highlighter = BoardDisplay.isHighlighter(item)
    content(type: type, highlighter: highlighter)
      .frame(width: size.width, height: size.height, alignment: .topLeading)
      .overlay(alignment: .topTrailing) {
        if locked && selected {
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
      .accessibilityElement(children: Self.readsAsOneElement(item) ? .ignore : .contain)
      .accessibilityLabel(BoardEditContent.label(item))
      .accessibilityValue(Self.accessibilityValue(locked: locked, peer: peer))
      .accessibilityAddTraits(selected ? [.isSelected] : [])
      .accessibilityIdentifier("board.item." + item.id)
  }

  /// A stroke, or a note with no checklist item to tick, is one VoiceOver element: its name,
  /// 「已锁定」, who else has it and the board's actions. A note draws its text as hidden glyphs
  /// (B4), so as a container it held nothing VoiceOver could reach. A note's checklist items and a
  /// todo's rows stay elements of their own; a note shows them only while unlocked.
  static func readsAsOneElement(_ item: JSON) -> Bool {
    switch item["content"]["type"].string {
    case "stroke": return true
    case "note":
      return BoardEditContent.isLocked(item)
        || !BoardNoteDocument(html: BoardNoteTypography.source(item["content"])).paragraphs.contains { $0.list == .check }
    default: return false
    }
  }

  /// 「已锁定」 and who else has the item: 「林小满 已选中」 or 「林小满 正在编辑」.
  static func accessibilityValue(locked: Bool, peer: BoardPresence.Selection?) -> String {
    [locked ? "已锁定" : nil, peer.map { "\($0.name) \($0.editing ? "正在编辑" : "已选中")" }]
      .compactMap { $0 }.joined(separator: "，")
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
      let look = BoardDisplay.strokeLook(
        tool: highlighter ? "highlighter" : "pen", color: style["color"].string,
        size: style["size"].isNull ? nil : style["size"].number)
      BoardStrokePath(item: item).path.stroke(
        palette.boardColor(look.token).opacity(look.opacity),
        style: StrokeStyle(lineWidth: look.width, lineCap: .round, lineJoin: .round))
        .allowsHitTesting(false)
    case "widget":
      BoardWidgetView(item: item, snapshot: snapshot, zoom: zoom, baseURL: baseURL)
    case "todo":
      BoardTodoView(item: item, size: size, toggle: toggleTodo)
    default:
      BoardStickerView(item: item, size: size, zoom: zoom, toggleNote: toggleNote)
    }
  }

}
