import SwiftUI

struct BoardSelectionOverlay: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
  let selection: BoardSelectionShape?
  let viewport: BoardViewport
  let marquee: CGRect?
  let preview: BoardTransformPreview
  let items: [JSON]
  let transforming: Bool

  var body: some View {
    ZStack(alignment: .topLeading) {
      Canvas { context, _ in
        if let selection {
          let corners = BoardEditGeometry.frameCorners(selection.frame).map(viewport.toScreen)
          let outline = Path { path in
            path.addLines(corners)
            path.closeSubpath()
          }
          context.stroke(outline, with: .color(palette.accent), lineWidth: 1.5)
          if selection.anchors.contains("rotate") {
            let top = viewport.toScreen(selection.point(for: "side-n", zoom: viewport.k))
            let handle = viewport.toScreen(selection.point(for: "rotate", zoom: viewport.k))
            context.stroke(Path { path in
              path.move(to: top)
              path.addLine(to: handle)
            }, with: .color(palette.accent), lineWidth: 1.5)
          }
        }
        if let marquee {
          let rect = CGRect(origin: viewport.toScreen(marquee.origin),
                            size: CGSize(width: marquee.width * viewport.k, height: marquee.height * viewport.k))
          let path = Path(rect)
          context.fill(path, with: .color(palette.accent.opacity(0.12)))
          context.stroke(path, with: .color(palette.accent), style: StrokeStyle(lineWidth: 1, dash: [5, 3]))
        }
        for guide in preview.guides {
          let a = guide.axis == "x" ? CGPoint(x: guide.pos, y: guide.from) : CGPoint(x: guide.from, y: guide.pos)
          let b = guide.axis == "x" ? CGPoint(x: guide.pos, y: guide.to) : CGPoint(x: guide.to, y: guide.pos)
          context.stroke(Path { $0.move(to: viewport.toScreen(a)); $0.addLine(to: viewport.toScreen(b)) },
                         with: .color(palette.accent), lineWidth: 1)
        }
      }
      .accessibilityHidden(true)

      if let selection {
        ForEach(selection.anchors, id: \.self) { anchor in
          let point = viewport.toScreen(selection.point(for: anchor, zoom: viewport.k))
          handle(anchor)
            .position(point)
        }
        if transforming {
          let point = viewport.toScreen(CGPoint(x: selection.bounds.midX, y: selection.bounds.maxY))
          Text(annotation(selection.frame))
            .font(.caption.monospacedDigit().weight(.semibold))
            .foregroundStyle(palette.text)
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(palette.surface, in: Capsule())
            .position(x: point.x, y: point.y + 23)
            .accessibilityHidden(true)
        }
      }
    }
  }

  private func handle(_ anchor: String) -> some View {
    let side = anchor.hasPrefix("side-")
    let wide = anchor == "side-n" || anchor == "side-s"
    return RoundedRectangle(cornerRadius: anchor == "rotate" ? 7 : 3)
      .fill(palette.surface)
      .overlay { RoundedRectangle(cornerRadius: anchor == "rotate" ? 7 : 3).strokeBorder(palette.accent, lineWidth: 1.5) }
      .frame(width: side && !wide ? 7 : 13, height: side && wide ? 7 : 13)
      .frame(width: 44, height: 44)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(handleTitle(anchor))
      .accessibilityIdentifier("board.handle." + anchor)
      .accessibilityHidden(voiceOver)
  }

  private func handleTitle(_ anchor: String) -> String {
    switch anchor {
    case "rotate": "旋转手柄"
    case "nw": "左上缩放手柄"
    case "ne": "右上缩放手柄"
    case "sw": "左下缩放手柄"
    case "se": "右下缩放手柄"
    case "side-n": "上边大小手柄"
    case "side-s": "下边大小手柄"
    case "side-w": "左边大小手柄"
    default: "右边大小手柄"
    }
  }

  private func annotation(_ frame: BoardEditFrame) -> String {
    if let angle = preview.angle { return "\(Int(BoardEditGeometry.round(angle)))°" }
    if let item = items.first, items.count == 1 {
      switch item["content"]["type"].string {
      case "text":
        return "\(Int(BoardEditGeometry.round(frame.scale * 100)))%"
      case "gallery":
        let ratio = preview.galleryRatios[item.id] ?? item["style"]["ratio"].string
        return "\(ratio) · \(Int(BoardEditGeometry.round(frame.w))) × \(Int(BoardEditGeometry.round(frame.h)))"
      case "widget":
        var resized = item
        resized["frame"] = frame.json
        if let size = preview.widgetSizes[item.id] { resized["style"]["size"] = .string(size) }
        let percent = Int(BoardEditGeometry.round(BoardEditGeometry.widgetScale(resized) * 100))
        return "\(BoardWidgetResize.title(BoardDisplay.widgetSize(resized))) · \(percent)%"
      default: break
      }
    }
    return "\(Int(BoardEditGeometry.round(frame.w))) × \(Int(BoardEditGeometry.round(frame.h)))"
  }
}
