import SwiftUI

struct BoardTextView: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let size: CGSize

  private var variant: String { BoardDisplay.variant(item) }
  private var autoWidth: Bool { item["style"]["autoWidth"] != .bool(false) }
  private var scale: CGFloat { item["frame"]["scale"].number == 0 ? 1 : item["frame"]["scale"].number }
  private var fontSize: CGFloat {
    switch item["style"]["size"].string {
    case "title": return 28
    case "small", "meta": return 14
    default: return 18
    }
  }
  private var font: Font {
    if variant == "hand" { return .custom("Kaiti SC", size: fontSize) }
    let weight: Font.Weight = variant == "outline" ? .heavy : item["style"]["size"].string == "title" ? .bold : .medium
    return .system(size: fontSize, weight: weight)
  }

  var body: some View {
    Text(item["content"]["text"].string)
      .font(font).lineSpacing(fontSize * 0.15)
      .fixedSize(horizontal: autoWidth, vertical: true)
      .foregroundStyle(variant == "label" ? palette.onAccent : ["small", "meta"].contains(item["style"]["size"].string) ? palette.muted : palette.text)
      .shadow(color: variant == "outline" ? palette.surface : .clear, radius: 0, x: fontSize * 0.1)
      .shadow(color: variant == "outline" ? palette.surface : .clear, radius: 0, x: -fontSize * 0.1)
      .shadow(color: variant == "outline" ? palette.surface : .clear, radius: 0, y: fontSize * 0.1)
      .shadow(color: variant == "outline" ? palette.surface : .clear, radius: 0, y: -fontSize * 0.1)
      .padding(.horizontal, variant == "label" ? fontSize * 0.8 : 4)
      .padding(.vertical, variant == "label" ? fontSize * 0.25 : 4)
      .frame(width: autoWidth ? nil : max(24, size.width / scale), alignment: .leading)
      .background {
        if variant == "label" {
          Capsule().fill(palette.accent)
        } else if variant == "marker" {
          GeometryReader { geometry in
            Rectangle().fill(palette.noteYellow)
              .overlay(palette.accent.opacity(0.3))
              .frame(height: geometry.size.height * 0.4).offset(y: geometry.size.height * 0.52)
          }
        }
      }
      .frame(width: size.width / scale, height: size.height / scale, alignment: .topLeading)
      .scaleEffect(scale, anchor: .topLeading)
      .accessibilityLabel("文字，\(item["content"]["text"].string)")
  }
}
