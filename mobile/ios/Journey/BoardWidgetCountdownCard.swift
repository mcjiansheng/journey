import SwiftUI

struct BoardWidgetCountdownCard: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let model: JSON
  private var variant: String { item["style"]["variant"].string }
  private var medium: Bool { model["size"].string == "M" }
  private var number: String { BoardWidgetAppearance.text(model["number"]) }
  private var calendar: Bool { variant == "calendar" }

  var body: some View {
    GeometryReader { geometry in
      ZStack(alignment: .topLeading) {
        background
        if variant.isEmpty || variant == "plain" {
          Canvas { context, _ in
            for radius in stride(from: 17.0, through: 110, by: 18) {
              context.stroke(Path(ellipseIn: CGRect(x: geometry.size.width - 50 - radius, y: 50 - radius, width: radius * 2, height: radius * 2)), with: .color(.white.opacity(0.08)), lineWidth: 1)
            }
          }
        }
        if medium {
          HStack(spacing: 18) {
            face.frame(width: calendar ? 168 : 136)
            details.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
          }
          .padding(EdgeInsets(top: calendar ? 0 : 15, leading: calendar ? 0 : 16, bottom: calendar ? 0 : 15, trailing: 16))
        } else {
          face.padding(calendar ? 0 : 15)
        }
      }
    }.foregroundStyle(calendar ? BoardWidgetAppearance.color("#2b2621", palette: palette) : .white)
  }

  @ViewBuilder private var background: some View {
    switch variant {
    case "flip": LinearGradient(colors: [color("#26292f"), color("#121418")], startPoint: .topLeading, endPoint: .bottomTrailing)
    case "calendar": color("#f6f2ea")
    case "ring": RadialGradient(colors: [color("#2b5c4c"), color("#13342b")], center: .topLeading, startRadius: 0, endRadius: 230)
    default: RadialGradient(colors: [palette.widgetBrandA, palette.widgetBrandB], center: .topTrailing, startRadius: 0, endRadius: 230)
    }
  }

  @ViewBuilder private var face: some View {
    switch variant {
    case "calendar": calendarFace
    case "ring": ringFace
    case "flip": flipFace
    default:
      VStack(alignment: .leading, spacing: 0) {
        label
        Spacer(minLength: 0)
        HStack(alignment: .firstTextBaseline, spacing: 4) {
          Text(number).font(.system(size: 68, weight: .heavy)).tracking(-3.4).monospacedDigit()
          Text(model["unit"].string).font(.system(size: 17, weight: .bold)).opacity(0.9)
        }.lineLimit(1).minimumScaleFactor(0.6).shadow(color: .black.opacity(0.25), radius: 7, y: 2)
        destination(showDate: true).padding(.top, 5)
      }
    }
  }

  private var label: some View {
    Text(model["label"].string).font(.system(size: 12.5, weight: .semibold)).opacity(0.85)
  }

  private func destination(showDate: Bool) -> some View {
    HStack(spacing: 5) {
      Image(systemName: "airplane").font(.system(size: 12))
      Text(model["destination"].string + (showDate && !model["startDateLabel"].string.isEmpty ? " · " + model["startDateLabel"].string + " 出发" : ""))
        .lineLimit(2)
    }.font(.system(size: 12.5)).opacity(0.9)
  }

  private var flipFace: some View {
    VStack(alignment: .leading, spacing: 0) {
      label
      Spacer(minLength: 0)
      HStack(alignment: .bottom, spacing: 4) {
        ForEach(Array(number.enumerated()), id: \.offset) { _, digit in
          Text(String(digit)).font(.system(size: 40, weight: .heavy)).monospacedDigit().foregroundStyle(color("#fdf6e3"))
            .frame(width: 40, height: 58)
            .background(LinearGradient(stops: [.init(color: color("#3a3e46"), location: 0.5), .init(color: color("#30343b"), location: 0.5)], startPoint: .top, endPoint: .bottom), in: RoundedRectangle(cornerRadius: 8))
            .overlay { Rectangle().fill(.black.opacity(0.6)).frame(height: 1) }
            .shadow(color: .black.opacity(0.4), radius: 5, y: 4)
        }
        if !model["unit"].string.isEmpty {
          Text(model["unit"].string).font(.system(size: 13, weight: .bold)).opacity(0.8).padding(.bottom, 6)
        }
      }.minimumScaleFactor(0.5)
      destination(showDate: false).padding(.top, 5)
    }
  }

  private var calendarFace: some View {
    VStack(spacing: 0) {
      Text(model["label"].string).font(.system(size: 13, weight: .bold)).tracking(1)
        .foregroundStyle(.white).frame(maxWidth: .infinity).frame(height: 42)
        .background(LinearGradient(colors: [color("#e0533e"), color("#c6402c")], startPoint: .top, endPoint: .bottom))
        .overlay(alignment: .top) {
          HStack { binder; Spacer(); binder }.padding(.horizontal, 40).offset(y: -6)
        }
      Text(number).font(.system(size: 70, weight: .heavy)).tracking(-2.8).monospacedDigit().padding(.top, 10)
        .lineLimit(1).minimumScaleFactor(0.5)
      Text((model["unit"].string.isEmpty ? "　" : model["unit"].string) + " · " + model["destination"].string)
        .font(.system(size: 12)).foregroundStyle(color("#7a7064")).lineLimit(1).padding(.top, 6).frame(maxWidth: 150)
      Spacer(minLength: 0)
    }
  }

  private var binder: some View {
    RoundedRectangle(cornerRadius: 4).fill(LinearGradient(colors: [color("#d9d4cb"), color("#a59f95")], startPoint: .top, endPoint: .bottom))
      .frame(width: 8, height: 16).shadow(color: .black.opacity(0.25), radius: 1, y: 1)
  }

  private var ringFace: some View {
    ZStack {
      Circle().strokeBorder(.white.opacity(0.13), lineWidth: 9.7)
      Circle().trim(from: 0, to: fraction).stroke(color("#9be3b8"), style: StrokeStyle(lineWidth: 9.7, lineCap: .round)).rotationEffect(.degrees(-90)).padding(4.8)
      VStack(spacing: 1) {
        Text(model["label"].string).font(.system(size: 11)).opacity(0.8)
        Text(number).font(.system(size: 40, weight: .heavy)).monospacedDigit().lineLimit(1)
        Text(model["unit"].string).font(.system(size: 11)).opacity(0.8)
      }
    }.frame(width: 116, height: 116).frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  private var fraction: CGFloat {
    guard case .number(let value) = model["number"] else { return 0 }
    if model["label"].string == "距出发" { return max(0, min(1, 1 - value / 30)) }
    if model["label"].string == "旅途中" { return min(1, model["progress"].number / max(1, model["totalDays"].number)) }
    return 1
  }

  private var details: some View {
    VStack(alignment: .leading, spacing: 9) {
      Text("\(model["startDateLabel"].string) \(model["startWd"].string) – \(model["endMd"].string) \(model["endWd"].string)")
        .font(.system(size: 15, weight: .bold)).lineLimit(2)
      HStack(spacing: 6) {
        ForEach(Array(model["days"].array.enumerated()), id: \.offset) { _, day in
          Capsule().fill(day["ordinal"].number <= model["progress"].number ? (calendar ? color("#c6402c") : .white) : (calendar ? color("#2b2621").opacity(0.13) : .white.opacity(0.22)))
            .frame(height: 7)
        }
      }
      Text(model["sub"].string.isEmpty ? "共 \(Int(model["totalDays"].number)) 天 · 已排 \(Int(model["activityCount"].number)) 项安排" : model["sub"].string)
        .font(.system(size: 11.5)).opacity(0.78).lineLimit(3)
    }
  }

  private func color(_ hex: String) -> Color { BoardWidgetAppearance.color(hex, palette: palette) }
}
