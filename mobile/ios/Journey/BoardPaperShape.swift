import SwiftUI

struct BoardPaperShape: Shape {
  let variant: String

  func path(in rect: CGRect) -> Path {
    if variant == "torn" {
      var path = Path()
      path.move(to: .zero)
      path.addLine(to: CGPoint(x: rect.width, y: 0))
      path.addLine(to: CGPoint(x: rect.width, y: rect.height - 5))
      var x = rect.width
      while x > 0 {
        path.addLine(to: CGPoint(x: max(0, x - 7), y: rect.height))
        path.addLine(to: CGPoint(x: max(0, x - 14), y: rect.height - 5))
        x -= 14
      }
      path.addLine(to: .zero)
      path.closeSubpath()
      return path
    }
    let corner: CGFloat = variant == "kraft" ? 3 : variant == "tape" ? 2 : 6
    return UnevenRoundedRectangle(
      topLeadingRadius: corner, bottomLeadingRadius: corner,
      bottomTrailingRadius: corner == 6 ? 20 : corner, topTrailingRadius: corner
    ).path(in: rect)
  }
}
