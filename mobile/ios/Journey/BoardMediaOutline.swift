import SwiftUI

struct BoardMediaOutline: Shape {
  var frameStyle: String
  var gallery: Bool

  func path(in rect: CGRect) -> Path {
    var path = Path()
    if frameStyle == "circle" && !gallery {
      path.addEllipse(in: rect)
      return path
    }
    let radius: CGFloat
    switch frameStyle {
    case "polaroid": radius = 4
    case "tape": radius = 2
    case "stamp", "sticker": radius = 0
    case "card": radius = gallery ? 18 : 16
    default: radius = gallery ? 14 : 12
    }
    path.addRoundedRect(in: rect, cornerSize: CGSize(width: radius, height: radius))
    if frameStyle == "stamp" && !gallery {
      for x in stride(from: CGFloat(0), through: rect.width, by: 12) {
        path.addEllipse(in: CGRect(x: x - 5, y: -5, width: 10, height: 10))
        path.addEllipse(in: CGRect(x: x - 5, y: rect.height - 5, width: 10, height: 10))
      }
      for y in stride(from: CGFloat(12), to: rect.height, by: 12) {
        path.addEllipse(in: CGRect(x: -5, y: y - 5, width: 10, height: 10))
        path.addEllipse(in: CGRect(x: rect.width - 5, y: y - 5, width: 10, height: 10))
      }
    }
    return path
  }
}
