import SwiftUI

struct BoardWidgetFrame<Content: View>: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let model: JSON
  @ViewBuilder var content: () -> Content

  private var size: CGSize {
    let values = BoardDisplay.widgetSizes[BoardDisplay.widgetSize(item)] ?? [168, 168]
    return CGSize(width: values[0], height: values[1])
  }
  private var scale: CGFloat { item["frame"]["w"].number == 0 ? 1 : item["frame"]["w"].number / size.width }
  private var map: Bool { ["place", "places", "route"].contains(item["content"]["kind"].string) }
  private var variant: String { item["style"]["variant"].string }
  private var radius: CGFloat { map && variant == "flat" ? 14 : map && variant == "polaroid" ? 6 : 30 }
  private var receipt: Bool { item["content"]["kind"].string == "expense" && variant == "receipt" }

  var body: some View {
    let gone = model["gone"].bool
    ZStack(alignment: .topLeading) {
      content()
        .fontDesign(.rounded)
        .foregroundStyle(.white)
        .frame(width: size.width, height: size.height, alignment: .topLeading)
        .clipShape(RoundedRectangle(cornerRadius: receipt ? 0 : radius))
        .overlay {
          if !receipt {
            RoundedRectangle(cornerRadius: radius).strokeBorder(.white.opacity(0.08), lineWidth: 1)
          }
          if map && variant == "polaroid" {
            RoundedRectangle(cornerRadius: radius).strokeBorder(Color(red: 1, green: 253 / 255, blue: 247 / 255), lineWidth: 9)
          } else if map && variant == "outline" {
            RoundedRectangle(cornerRadius: radius).strokeBorder(palette.accent, lineWidth: 3)
          } else if map && variant == "flat" {
            RoundedRectangle(cornerRadius: radius).strokeBorder(palette.text.opacity(0.16), lineWidth: 1)
          }
        }
        .overlay(alignment: .topTrailing) {
          if gone {
            Text("已移除").font(.system(size: 11.5, weight: .semibold)).foregroundStyle(.white)
              .padding(.horizontal, 9).frame(height: 22).background(.black.opacity(0.67), in: Capsule())
              .padding(12)
          }
        }
        .saturation(gone ? 0 : 1)
        .contrast(gone ? 0.85 : 1)
        .brightness(gone ? -0.08 : 0)
        .shadow(color: .black.opacity(receipt ? 0.2 : 0.13), radius: receipt ? 12 : 2, y: receipt ? 8 : 1)
        .shadow(color: .black.opacity(receipt || (map && variant == "flat") ? 0 : 0.24), radius: 15, y: 12)
        .overlay {
          if gone {
            RoundedRectangle(cornerRadius: radius + 3)
              .strokeBorder(palette.muted, style: StrokeStyle(lineWidth: 2, dash: [6, 4]))
              .padding(-5)
          }
        }
        .scaleEffect(scale, anchor: .topLeading)
    }
    .frame(width: size.width * scale, height: item["frame"]["h"].number == 0 ? size.height * scale : item["frame"]["h"].number,
           alignment: .topLeading)
    .allowsHitTesting(false)
  }
}

struct BoardWidgetPill: View {
  let text: String

  var body: some View {
    Text(text).font(.system(size: 11.5, weight: .semibold)).tracking(0.2)
      .lineLimit(1).padding(.horizontal, 9).frame(height: 22)
      .background(.white.opacity(0.18), in: Capsule())
  }
}
