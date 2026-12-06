import SwiftUI

struct BoardNoteView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.boardImageExportResources) private var exportResources
  let item: JSON
  let size: CGSize
  let zoom: CGFloat
  let toggle: ((Int) -> Void)?

  private var variant: String { BoardDisplay.variant(item) }
  private var paper: Color {
    variant == "kraft" ? Color(red: 207 / 255, green: 174 / 255, blue: 130 / 255)
      : palette.boardColor(BoardDisplay.noteToken(item["style"]["color"].string))
  }

  var body: some View {
    let typography = BoardNoteTypography(fontSize: item["style"]["fontSize"].string, palette: palette,
                                         kraft: variant == "kraft", displaying: true)
    let html = BoardNoteTypography.source(item["content"])
    let paragraphs = BoardNoteDocument(html: html).paragraphs
    let top: CGFloat = variant == "tape" ? 24 : 16
    let paperSize = CGSize(width: max(0, size.width - 32), height: max(0, size.height - top - 16))
    ZStack(alignment: .topLeading) {
      BoardPaperShape(variant: variant).fill(paper)
      BoardPaperPattern(variant: variant, spacing: typography.size * 1.45)
        .clipShape(BoardPaperShape(variant: variant))
      Group {
        if html.isEmpty {
          Text("写点什么")
            .font(.system(size: typography.size))
            .foregroundStyle(palette.muted)
            .accessibilityHidden(true)
        } else {
          noteText(BoardNoteLayout(paragraphs: paragraphs, typography: typography, width: paperSize.width),
                   size: paperSize)
        }
      }
      .frame(width: paperSize.width, height: paperSize.height, alignment: .topLeading)
      .clipped()
      .padding(EdgeInsets(top: top, leading: 16, bottom: 16, trailing: 16))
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
  }

  @ViewBuilder private func noteText(_ layout: BoardNoteLayout, size: CGSize) -> some View {
    if exportResources != nil {
      BoardNoteExportGlyphs(layout: layout, size: size)
    } else {
      liveText(layout, size: size)
    }
  }

  private func liveText(_ layout: BoardNoteLayout, size: CGSize) -> some View {
    BoardNoteGlyphs(layout: layout)
      .accessibilityHidden(true)
      .allowsHitTesting(false)
      .overlay(alignment: .topLeading) {
        if let toggle, !BoardEditContent.isLocked(item) {
          let markers = layout.markers.filter { $0.checklistIndex != nil && $0.rect.maxY <= size.height }
          ForEach(markers, id: \.checklistIndex) { marker in
            if let index = marker.checklistIndex {
              let width = min(max(1, size.width - marker.rect.minX), layout.typography.size * 1.55 + 24 / zoom)
              let height = min(layout.typography.size * 1.45, max(1, size.height - marker.rect.minY))
              Button { toggle(index) } label: {
                Color.clear.frame(width: width, height: height).contentShape(Rectangle())
              }
              .buttonStyle(.plain)
              .accessibilityLabel(marker.label.isEmpty ? "清单项 \(index + 1)" : marker.label)
              .accessibilityValue(marker.checked ? "已完成" : "未完成")
              .accessibilityIdentifier("board.note.check." + item.id + "." + String(index))
              .boardInputExcluded()
              .offset(x: marker.rect.minX, y: marker.rect.minY)
            }
          }
        }
      }
  }
}
