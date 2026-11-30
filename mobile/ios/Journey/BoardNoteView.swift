import SwiftUI

struct BoardNoteView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.colorScheme) private var colorScheme
  let item: JSON
  let size: CGSize

  private var text: String { item["content"]["text"].string }
  private var variant: String { BoardDisplay.variant(item) }
  private var fontSize: CGFloat {
    switch item["style"]["fontSize"].string {
    case "s": return 13
    case "l": return 21
    default: return 16
    }
  }
  private var paper: Color {
    variant == "kraft" ? Color(red: 207 / 255, green: 174 / 255, blue: 130 / 255)
      : palette.boardColor(BoardDisplay.noteToken(item["style"]["color"].string))
  }

  var body: some View {
    ZStack(alignment: .topLeading) {
      BoardPaperShape(variant: variant).fill(paper)
      BoardPaperPattern(variant: variant, spacing: fontSize * 1.45)
        .clipShape(BoardPaperShape(variant: variant))
      Text(text.isEmpty ? "写点什么" : text)
        .font(.system(size: fontSize))
        .lineSpacing(fontSize * 0.2)
        .foregroundStyle(text.isEmpty ? palette.muted
          : variant == "kraft" ? Color(red: 60 / 255, green: 42 / 255, blue: 22 / 255) : palette.text)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(EdgeInsets(top: variant == "tape" ? 24 : 16, leading: 16, bottom: 16, trailing: 16))
        .clipped()
    }
    .frame(width: size.width, height: size.height)
    .shadow(color: .black.opacity(0.18), radius: variant == "torn" ? 6 : 9, y: 5)
    .overlay(alignment: .top) {
      if variant == "tape" {
        Rectangle().fill(Color(red: colorScheme == .dark ? 233 / 255 : 243 / 255,
                               green: colorScheme == .dark ? 212 / 255 : 227 / 255,
                               blue: colorScheme == .dark ? 143 / 255 : 166 / 255)
          .opacity(colorScheme == .dark ? 0.63 : 0.72))
          .frame(width: 72, height: 22).rotationEffect(.degrees(-3)).offset(y: -10)
      }
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("便签，\(text.isEmpty ? "写点什么" : text)")
  }
}
