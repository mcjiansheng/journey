import SwiftUI

struct BoardSectionView: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let size: CGSize
  let zoom: CGFloat

  private var variant: String { BoardDisplay.variant(item) }
  private var color: Color {
    let name = item["style"]["color"].string
    return palette.boardColor(BoardDisplay.noteToken(name.isEmpty ? "blue" : name))
  }

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: 18 * min(1, 1 / zoom))
    let stroke = variant == "dashed"
      ? StrokeStyle(lineWidth: 2 / zoom, dash: [6 / zoom, 4 / zoom])
      : StrokeStyle(lineWidth: 1.5 / zoom)
    shape
      .fill(color.opacity(variant == "dashed" ? 0.1 : variant == "solid" ? 0.18 : 0.3))
      .overlay {
        shape.strokeBorder(color, style: stroke)
          .overlay { shape.strokeBorder(palette.text.opacity(0.2), style: stroke) }
          .opacity(0.88)
      }
      .frame(width: size.width, height: size.height)
      .overlay(alignment: .topLeading) {
        Text(item["content"]["title"].string.isEmpty ? "未命名分区" : item["content"]["title"].string)
          .font(.system(size: 15, weight: .bold))
          .foregroundStyle(variant == "solid" ? palette.surface : palette.text)
          .lineLimit(1).padding(.horizontal, 12).frame(height: 30)
          .background(variant == "solid" ? palette.text.opacity(0.75) : color, in: RoundedRectangle(cornerRadius: 10))
          .frame(maxWidth: max(240, size.width * 0.6), alignment: .leading)
          .scaleEffect(max(1, 0.75 / zoom), anchor: .bottomLeading)
          .offset(y: -36)
      }
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("分区，\(item["content"]["title"].string)")
  }
}
