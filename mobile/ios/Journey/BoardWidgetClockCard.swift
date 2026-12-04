import SwiftUI

struct BoardWidgetClockCard: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
  @AppStorage("journey.reducedMotion") private var motion = "system"
  let item: JSON
  let model: JSON
  private var reduceMotion: Bool { motion == "true" || (motion == "system" && systemReduceMotion) }
  private var medium: Bool { model["size"].string == "M" }
  private var variant: String { item["style"]["variant"].string }

  var body: some View {
    TimelineView(.periodic(from: .now, by: 1)) { context in
      let time = localTime(context.date)
      let hour = Double(time.hour ?? 0) + Double(time.minute ?? 0) / 60
      let sky = BoardWidgetGeometry.sky(hour)
      ZStack(alignment: .topLeading) {
        background
        if variant == "digital" {
          VStack(alignment: .leading, spacing: 4) {
            Text(model["destination"].string).font(.system(size: 12.5, weight: .bold)).foregroundStyle(color("#7fd1ff"))
            HStack(alignment: .firstTextBaseline, spacing: 0) {
              Text(digits(time.hour)).tracking(-1)
              Text(":").opacity(reduceMotion || (time.second ?? 0) % 2 == 0 ? 1 : 0.25)
              Text(digits(time.minute)).tracking(-1)
              if !reduceMotion { Text(digits(time.second)).font(.system(size: 15, weight: .medium)).opacity(0.55).padding(.leading, 4) }
            }.font(.system(size: medium ? 64 : 46, weight: .light)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
            Text(model["diffStr"].string).font(.system(size: 11.5)).opacity(0.6)
          }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading).padding(.horizontal, 18).padding(.vertical, 16)
        } else if variant == "sky" {
          GeometryReader { geometry in
            ZStack(alignment: .bottomLeading) {
              LinearGradient(colors: [color(sky["a"].string), color(sky["b"].string)], startPoint: .topLeading, endPoint: .bottomTrailing)
              Circle().fill(color(sky["orb"].string)).frame(width: 34, height: 34)
                .shadow(color: .white.opacity(0.4), radius: 15)
                .position(x: geometry.size.width * sky["x"].number / 100, y: geometry.size.height * sky["y"].number / 100)
              VStack(alignment: .leading, spacing: 6) {
                Text(digital(time)).font(.system(size: medium ? 60 : 44, weight: .bold)).monospacedDigit()
                Text("\(sky["night"].bool ? "夜晚" : hour < 11 ? "早上" : hour < 17 ? "白天" : "傍晚") · \(model["destination"].string)")
                  .font(.system(size: 12, weight: .semibold)).opacity(0.9)
              }.padding(.horizontal, 18).padding(.vertical, 16)
            }
          }
        } else {
          analog(time).frame(width: 148, height: 148).offset(x: 10, y: 10)
          if medium {
            VStack(alignment: .leading, spacing: 2) {
              Text(model["destination"].string + " 当地时间").font(.system(size: 12.5, weight: .bold))
                .foregroundStyle(color(variant == "minimal" ? "#e0533e" : "#ffb648"))
              Text(digital(time)).font(.system(size: 44, weight: .light)).tracking(-1).monospacedDigit().lineLimit(1)
              Text(model["diffStr"].string).font(.system(size: 11.5)).opacity(0.6).padding(.top, 5)
            }.frame(width: 160, height: 168, alignment: .leading).offset(x: 176)
          }
        }
      }
      .foregroundStyle(variant == "minimal" ? color("#22252a") : .white)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("时钟小组件，\(model["destination"].string) \(digital(time))")
    }
  }

  @ViewBuilder private var background: some View {
    switch variant {
    case "minimal": color("#f4f3ef")
    case "digital": LinearGradient(colors: [color("#1d2a3a"), color("#0d141d")], startPoint: .topLeading, endPoint: .bottomTrailing)
    default: LinearGradient(colors: [color("#2a2d33"), color("#111316")], startPoint: .topLeading, endPoint: .bottomTrailing)
    }
  }

  private func analog(_ time: DateComponents) -> some View {
    let minimal = variant == "minimal"
    let hour = Double(time.hour ?? 0), minute = Double(time.minute ?? 0), second = Double(time.second ?? 0)
    let hand = minimal ? color("#22252a") : .white
    let secondColor = color(minimal ? "#e0533e" : "#ffa62b")
    return ZStack {
      Circle().fill(minimal ? .white : color("#1b1d21"))
        .overlay { Circle().strokeBorder(minimal ? .black.opacity(0.06) : .white.opacity(0.13), lineWidth: 1.48) }
      Canvas { context, size in
        let center = CGPoint(x: size.width / 2, y: size.height / 2)
        let count = minimal ? 12 : 60
        for index in 0..<count {
          let major = minimal ? index % 3 == 0 : index % 5 == 0
          let degrees = Double(index) * (minimal ? 30 : 6)
          let outer = minimal ? (major ? 43.0 : 42) : (major ? 47.0 : 45.5)
          let inner = minimal ? (major ? 35.0 : 38) : (major ? 42.0 : 43.5)
          let angle = degrees * .pi / 180
          let factor = size.width / 100
          var line = Path()
          line.move(to: CGPoint(x: center.x + sin(angle) * inner * factor, y: center.y - cos(angle) * inner * factor))
          line.addLine(to: CGPoint(x: center.x + sin(angle) * outer * factor, y: center.y - cos(angle) * outer * factor))
          context.stroke(line, with: .color(hand.opacity(major ? 0.9 : minimal ? 0.4 : 0.35)), style: StrokeStyle(lineWidth: (minimal ? major ? 2 : 1.2 : major ? 1.2 : 0.6) * factor, lineCap: .round))
        }
      }
      if !minimal {
        ForEach(1...12, id: \.self) { number in
          let radians = Double(number) * .pi / 6
          Text(String(number)).font(.system(size: 14, weight: .semibold)).monospacedDigit()
            .position(x: 74 + 49.58 * sin(radians), y: 74 - 49.58 * cos(radians))
        }
        Text(model["destination"].string).font(.system(size: 10, weight: .bold)).opacity(0.5)
          .position(x: 74, y: 47.36)
      }
      needle(angle: (hour.truncatingRemainder(dividingBy: 12)) * 30 + minute / 2, length: minimal ? 32.56 : 34.04,
             tail: minimal ? 5.92 : 2.96, width: minimal ? 5.33 : 5.03, color: hand)
      needle(angle: minute * 6 + second / 10, length: minimal ? 50.32 : 54.76,
             tail: minimal ? 7.4 : 4.44, width: 3.55, color: hand)
      if !reduceMotion {
        needle(angle: second * 6, length: minimal ? 54.76 : 59.2, tail: minimal ? 11.84 : 13.32,
               width: minimal ? 1.48 : 1.33, color: secondColor)
      }
      Circle().fill(secondColor).frame(width: minimal ? 7.1 : 6.5, height: minimal ? 7.1 : 6.5)
      if !minimal { Circle().fill(color("#1b1d21")).frame(width: 2.66, height: 2.66) }
    }
  }

  private func needle(angle: Double, length: CGFloat, tail: CGFloat, width: CGFloat, color: Color) -> some View {
    Capsule().fill(color).frame(width: width, height: length + tail)
      .offset(y: -(length - tail) / 2).rotationEffect(.degrees(angle))
  }

  private func localTime(_ date: Date) -> DateComponents {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: model["timezone"].string) ?? TimeZone(identifier: "Asia/Shanghai")!
    return calendar.dateComponents([.hour, .minute, .second], from: date)
  }
  private func digits(_ value: Int?) -> String { String(format: "%02d", value ?? 0) }
  private func digital(_ time: DateComponents) -> String { digits(time.hour) + ":" + digits(time.minute) }
  private func color(_ value: String) -> Color { BoardWidgetAppearance.color(value, palette: palette) }
}
