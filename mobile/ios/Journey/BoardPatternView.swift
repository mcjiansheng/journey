import SwiftUI

struct BoardPatternView: View {
  @Environment(\.journeyPalette) private var palette
  let viewport: BoardViewport

  var body: some View {
    Canvas { context, size in
      let sparse = viewport.k < 0.4
      let step = (sparse ? 48 : 24) * viewport.k
      let offsetX = viewport.x.truncatingRemainder(dividingBy: step)
      let offsetY = viewport.y.truncatingRemainder(dividingBy: step)
      var pattern = Path()
      let radius: CGFloat = sparse ? 1 : 1.2
      for x in stride(from: offsetX - step / 2, through: size.width + radius, by: step) {
        for y in stride(from: offsetY - step / 2, through: size.height + radius, by: step) {
          pattern.addEllipse(in: CGRect(x: x - radius, y: y - radius, width: 2 * radius, height: 2 * radius))
        }
      }
      context.fill(pattern, with: .color(palette.text.opacity(sparse ? 0.10 : 0.18)))
    }
    .accessibilityHidden(true)
    .allowsHitTesting(false)
  }
}
