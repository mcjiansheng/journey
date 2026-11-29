import SwiftUI

struct BoardPatternView: View {
  @Environment(\.journeyPalette) private var palette
  let background: String
  let viewport: BoardViewport

  var body: some View {
    Canvas { context, size in
      guard background != "plain" else { return }
      let sparse = viewport.k < 0.4
      let step = (sparse ? 48 : 24) * viewport.k
      let offsetX = viewport.x.truncatingRemainder(dividingBy: step)
      let offsetY = viewport.y.truncatingRemainder(dividingBy: step)
      var pattern = Path()
      if background == "grid" {
        for x in stride(from: offsetX, through: size.width, by: step) {
          pattern.move(to: CGPoint(x: x, y: 0))
          pattern.addLine(to: CGPoint(x: x, y: size.height))
        }
        for y in stride(from: offsetY, through: size.height, by: step) {
          pattern.move(to: CGPoint(x: 0, y: y))
          pattern.addLine(to: CGPoint(x: size.width, y: y))
        }
        context.stroke(pattern, with: .color(palette.text.opacity(0.08)), lineWidth: 1)
      } else {
        let radius: CGFloat = sparse ? 1 : 1.2
        for x in stride(from: offsetX - step / 2, through: size.width + radius, by: step) {
          for y in stride(from: offsetY - step / 2, through: size.height + radius, by: step) {
            pattern.addEllipse(in: CGRect(x: x - radius, y: y - radius, width: 2 * radius, height: 2 * radius))
          }
        }
        context.fill(pattern, with: .color(palette.text.opacity(sparse ? 0.10 : 0.18)))
      }
    }
    .accessibilityHidden(true)
    .allowsHitTesting(false)
  }
}
