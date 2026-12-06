import SwiftUI
import UIKit

@MainActor final class BoardNoteLayout {
  struct Marker {
    let rect: CGRect
    let glyph: String
    let checklistIndex: Int?
    let checked: Bool
    let label: String
  }

  let storage: NSTextStorage
  let manager = NSLayoutManager()
  let container: NSTextContainer
  let typography: BoardNoteTypography
  let paragraphs: [BoardNoteDocument.Paragraph]

  init(paragraphs: [BoardNoteDocument.Paragraph], typography: BoardNoteTypography, width: CGFloat) {
    self.paragraphs = paragraphs
    self.typography = typography
    storage = NSTextStorage(attributedString: typography.formatted(paragraphs))
    container = NSTextContainer(size: CGSize(width: max(1, width), height: .greatestFiniteMagnitude))
    container.lineFragmentPadding = 0
    storage.addLayoutManager(manager)
    manager.addTextContainer(container)
    manager.ensureLayout(for: container)
  }

  var height: CGFloat {
    let used = manager.usedRect(for: container).maxY
    return max(used, manager.extraLineFragmentUsedRect.maxY)
  }

  var markers: [Marker] { Self.markers(paragraphs, in: manager, size: typography.size) }

  static func markers(_ paragraphs: [BoardNoteDocument.Paragraph], in manager: NSLayoutManager, size: CGFloat) -> [Marker] {
    guard let storage = manager.textStorage else { return [] }
    let rows = BoardNoteTypography.rows(storage.string)
    var ordinals: [Int: Int] = [:]
    var checklistIndex = 0
    return zip(paragraphs, rows).compactMap { paragraph, row in
      guard paragraph.list != .none, !paragraph.continuation else { return nil }
      let number: Int? = paragraph.list == .number
        ? { ordinals[paragraph.group ?? -1, default: 0] += 1; return ordinals[paragraph.group ?? -1] }() : nil
      let index: Int? = paragraph.list == .check ? checklistIndex : nil
      if index != nil { checklistIndex += 1 }
      let fragment: CGRect
      if row.range.location < storage.length {
        let glyph = manager.glyphIndexForCharacter(at: row.range.location)
        guard glyph < manager.numberOfGlyphs else { return nil }
        fragment = manager.lineFragmentUsedRect(forGlyphAt: glyph, effectiveRange: nil)
      } else {
        fragment = manager.extraLineFragmentUsedRect
      }
      let indent = size * (1.35 * CGFloat(paragraph.depth))
      let originX = paragraph.alignment == .left ? indent
        : max(indent, fragment.minX - size * (paragraph.list == .check ? 1.45 : 1.25))
      let rect = CGRect(x: originX, y: fragment.minY + size * 0.22, width: size * 0.95, height: size * 0.95)
      return Marker(rect: rect, glyph: number.map { "\($0)." } ?? "•",
                    checklistIndex: index, checked: paragraph.checked, label: paragraph.runs.map(\.text).joined())
    }
  }

  static func drawMarkers(_ markers: [Marker], typography: BoardNoteTypography, at origin: CGPoint) {
    let ink = typography.ink
    let accent = typography.palette.map { UIColor($0.accent) } ?? .systemBlue
    for marker in markers {
      let rect = marker.rect.offsetBy(dx: origin.x, dy: origin.y)
      if marker.checklistIndex != nil {
        let outline = UIBezierPath(roundedRect: rect.insetBy(dx: 0.75, dy: 0.75), cornerRadius: typography.size * 0.25)
        outline.lineWidth = 1.5
        if marker.checked {
          accent.setFill()
          outline.fill()
          let tick = UIBezierPath()
          tick.move(to: CGPoint(x: rect.minX + rect.width * 0.22, y: rect.midY))
          tick.addLine(to: CGPoint(x: rect.minX + rect.width * 0.43, y: rect.minY + rect.height * 0.68))
          tick.addLine(to: CGPoint(x: rect.minX + rect.width * 0.77, y: rect.minY + rect.height * 0.3))
          tick.lineWidth = max(1.2, typography.size * 0.11)
          tick.lineCapStyle = .round
          tick.lineJoinStyle = .round
          UIColor.white.setStroke()
          tick.stroke()
        } else {
          typography.themeInk.withAlphaComponent(0.55).setStroke()
          outline.stroke()
        }
      } else {
        (marker.glyph as NSString).draw(at: CGPoint(x: rect.minX, y: rect.minY - typography.size * 0.11),
                                       withAttributes: [.font: UIFont.systemFont(ofSize: typography.size), .foregroundColor: ink])
      }
    }
  }
}

struct BoardNoteGlyphs: UIViewRepresentable {
  let layout: BoardNoteLayout

  func makeUIView(context: Context) -> Surface {
    let view = Surface()
    view.backgroundColor = .clear
    view.isOpaque = false
    view.isUserInteractionEnabled = false
    return view
  }

  func updateUIView(_ view: Surface, context: Context) {
    view.layout = layout
    view.setNeedsDisplay()
  }

  final class Surface: UIView {
    var layout: BoardNoteLayout?

    override func draw(_ rect: CGRect) {
      guard let layout else { return }
      BoardNoteGlyphs.draw(layout, in: bounds)
    }
  }

  /// Draws into the current UIKit context, whose origin is the text's top-left corner.
  static func draw(_ layout: BoardNoteLayout, in bounds: CGRect) {
    let manager = layout.manager
    let glyphs = manager.glyphRange(forBoundingRect: bounds, in: layout.container)
    manager.drawBackground(forGlyphRange: glyphs, at: .zero)
    manager.drawGlyphs(forGlyphRange: glyphs, at: .zero)
    BoardNoteLayout.drawMarkers(layout.markers, typography: layout.typography, at: .zero)
  }
}

/// A view backed by UIKit is blank in `ImageRenderer`, so exports draw the same layout
/// through a canvas. Theme colours resolve for the exported appearance, not the app's.
struct BoardNoteExportGlyphs: View {
  @Environment(\.colorScheme) private var colorScheme
  let layout: BoardNoteLayout
  let size: CGSize

  var body: some View {
    let traits = UITraitCollection(userInterfaceStyle: colorScheme == .dark ? .dark : .light)
    Canvas { context, canvasSize in
      context.withCGContext { cg in
        traits.performAsCurrent {
          UIGraphicsPushContext(cg)
          BoardNoteGlyphs.draw(layout, in: CGRect(origin: .zero, size: canvasSize))
          UIGraphicsPopContext()
        }
      }
    }
    .frame(width: size.width, height: size.height)
  }
}
