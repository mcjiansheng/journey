import SwiftUI

struct BoardTodoView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.journeyFlat) private var flat
  let item: JSON
  let size: CGSize
  let toggle: (String) -> Void

  private var variant: String { BoardDisplay.variant(item) }
  private var entries: [JSON] { item["content"]["items"].array }
  private var done: Int { entries.filter { $0["done"].bool }.count }
  private var colorName: String {
    let color = item["style"]["color"].string
    return color.isEmpty ? "gray" : color
  }
  private var paper: Color {
    colorName == "gray" ? palette.surface : palette.boardColor(BoardDisplay.noteToken(colorName))
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(alignment: .firstTextBaseline, spacing: 8) {
        Text(item["content"]["title"].string.isEmpty ? "待办" : item["content"]["title"].string)
          .font(.system(size: 15, weight: .bold)).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
        Text("\(done)/\(entries.count)").font(.system(size: 12)).monospacedDigit().foregroundStyle(palette.muted)
      }
      if entries.isEmpty {
        Text("还没有待办").font(.system(size: 13)).foregroundStyle(palette.muted).padding(.vertical, 4)
      } else {
        GeometryReader { geometry in
          Capsule().fill(palette.text.opacity(0.1))
          Capsule().fill(palette.accent).frame(width: geometry.size.width * Double(done) / Double(entries.count))
        }.frame(height: 4).accessibilityHidden(true)
        ViewThatFits(in: .vertical) {
          rows
          ScrollView { rows }
            .boardInputExcluded()
        }
      }
      Spacer(minLength: 0)
    }
    .padding(EdgeInsets(top: 12, leading: 12, bottom: 10, trailing: 12))
    .frame(width: size.width, height: size.height, alignment: .topLeading)
    .background {
      if variant == "glass" && !flat {
        RoundedRectangle(cornerRadius: 14).fill(.ultraThinMaterial)
      } else {
        RoundedRectangle(cornerRadius: variant == "paper" ? 3 : 14).fill(paper)
      }
      if variant == "paper" { BoardPaperPattern(variant: "paper") }
    }
    .clipShape(RoundedRectangle(cornerRadius: variant == "paper" ? 3 : 14))
    .overlay {
      if variant == "glass" { RoundedRectangle(cornerRadius: 14).strokeBorder(palette.border, lineWidth: 1) }
    }
    .foregroundStyle(palette.text)
    .shadow(color: .black.opacity(0.16), radius: 8, y: 4)
  }

  private var rows: some View {
    VStack(alignment: .leading, spacing: 2) {
      ForEach(entries) { entry in
        HStack(spacing: 8) {
          Button { toggle(entry.id) } label: {
            RoundedRectangle(cornerRadius: 6)
              .fill(entry["done"].bool ? palette.accent : palette.surface)
              .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(entry["done"].bool ? palette.accent : palette.text.opacity(0.45), lineWidth: 1.5) }
              .overlay {
                if entry["done"].bool { Image(systemName: "checkmark").font(.system(size: 11, weight: .bold)).foregroundStyle(palette.onAccent) }
              }
              .frame(width: 18, height: 18)
          }
          .buttonStyle(.plain)
          .disabled(BoardEditContent.isLocked(item))
          .accessibilityLabel(entry["text"].string)
          .accessibilityValue(entry["done"].bool ? "已完成" : "未完成")
          .accessibilityIdentifier("board.todo.toggle." + entry.id)
          .boardInputExcluded()
          Text(entry["text"].string).font(.system(size: 14))
            .foregroundStyle(entry["done"].bool ? palette.muted : palette.text)
            .strikethrough(entry["done"].bool)
            .accessibilityHidden(true)
            .frame(maxWidth: .infinity, alignment: .leading)
        }.frame(minHeight: 28)

      }
    }
  }
}
