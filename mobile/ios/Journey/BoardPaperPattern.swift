import SwiftUI

struct BoardPaperPattern: View {
  @Environment(\.journeyPalette) private var palette
  let variant: String
  var spacing: CGFloat = 23.2

  var body: some View {
    Canvas { context, size in
      if variant == "lined" || variant == "grid" || variant == "paper" {
        let step: CGFloat = variant == "grid" ? 18 : variant == "paper" ? 30 : spacing
        let start: CGFloat = variant == "grid" ? 7 : variant == "paper" ? 48 : 16 + step
        var lines = Path()
        for y in stride(from: start, through: size.height, by: step) {
          lines.move(to: CGPoint(x: 0, y: y))
          lines.addLine(to: CGPoint(x: size.width, y: y))
        }
        if variant == "grid" {
          for x in stride(from: CGFloat(7), through: size.width, by: step) {
            lines.move(to: CGPoint(x: x, y: 0))
            lines.addLine(to: CGPoint(x: x, y: size.height))
          }
        }
        context.stroke(lines, with: .color(palette.text.opacity(variant == "lined" ? 0.16 : 0.1)), lineWidth: 1)
        if variant == "lined" {
          var margin = Path()
          margin.move(to: CGPoint(x: 10, y: 0))
          margin.addLine(to: CGPoint(x: 10, y: size.height))
          context.stroke(margin, with: .color(palette.inkRed.opacity(0.45)), lineWidth: 1)
        }
      } else {
        context.fill(Path(CGRect(origin: .zero, size: size)), with: .linearGradient(
          Gradient(colors: [.white.opacity(0.18), .clear, .black.opacity(0.04)]),
          startPoint: .zero, endPoint: CGPoint(x: size.width * 0.3, y: size.height)))
        if variant == "kraft" {
          for y in stride(from: CGFloat(3), through: size.height, by: 11) {
            for x in stride(from: CGFloat(2), through: size.width, by: 9) {
              context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1.5, height: 1.5)), with: .color(.white.opacity(0.12)))
            }
          }
        }
      }
    }.allowsHitTesting(false).accessibilityHidden(true)
  }
}
