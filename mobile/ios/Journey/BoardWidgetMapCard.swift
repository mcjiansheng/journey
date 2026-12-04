import SwiftUI

struct BoardWidgetMapCard: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let model: JSON
  let zoom: CGFloat
  let baseURL: String

  private var kind: String { item["content"]["kind"].string }
  private var large: Bool { model["size"].string == "L" }
  private var small: Bool { model["size"].string == "S" }
  private var markColor: Color { Self.color(model["markColorHex"].string, fallback: .orange) }
  private var stops: [JSON] { model["stops"].array }
  private var style: String { item["style"]["mapStyle"].string }
  private var dayTitle: String {
    [model["dayLabel"].string, model["dateLabel"].string].filter { !$0.isEmpty }.joined(
      separator: " · ")
  }
  private var timeTitle: String {
    guard !model["legs"].array.isEmpty else { return "只有一站" }
    return model["minutes"].number > 0
      ? "路上约 \(BoardWidgetGeometry.fixed(model["minutes"].number)) 分钟" : "路程未估算"
  }

  private var lookText: Color {
    style == "dark" ? Self.color("#e6ecf1", fallback: palette.text) : palette.text
  }
  private var lookMuted: Color {
    style == "dark" ? Self.color("#a1adb9", fallback: palette.muted) : palette.muted
  }
  private var lookSelected: Color {
    style == "dark" ? Self.color("#263844", fallback: palette.selected) : palette.selected
  }
  private var lookAccent: Color {
    style == "dark" ? Self.color("#8fcbb0", fallback: palette.accent) : palette.accent
  }
  private var lookSurface: Color {
    style == "dark" ? Self.color("#18212b", fallback: palette.surface) : palette.surface
  }
  private var lookMapLand: Color {
    style == "dark"
      ? Self.color("#232f45", fallback: palette.mapLand)
      : style == "light" ? Self.color("#f3f3f0", fallback: palette.mapLand) : palette.mapLand
  }

  var body: some View {
    Group {
      switch kind {
      case "place": place
      case "places": places
      default: route
      }
    }
    .foregroundStyle(lookText).fontDesign(.rounded).allowsHitTesting(false)
  }

  private var place: some View {
    let position = CGPoint(x: 84, y: small ? 67 : 91)
    let location: [Double]? =
      model["lng"].isNull || model["lat"].isNull ? nil : [model["lng"].number, model["lat"].number]
    return ZStack(alignment: .topLeading) {
      BoardWidgetMapSurface(
        seed: model["favoriteId"].string.isEmpty
          ? model["name"].string : model["favoriteId"].string,
        width: 168, height: 168, stops: [], legs: [], box: nil, location: location,
        anchor: position, style: style, zoom: zoom, baseURL: baseURL)
      Ellipse().fill(
        RadialGradient(
          colors: [markColor.opacity(0.45), .clear], center: .center, startRadius: 0, endRadius: 27)
      )
      .frame(width: 54, height: 22).position(position)
      pin.position(x: position.x, y: position.y - 24)
      if small {
        VStack(alignment: .leading, spacing: 2) {
          Text(model["name"].string).font(.system(size: 16, weight: .bold)).lineLimit(1)
            .strikethrough(model["gone"].bool)
          Text(model["gone"].bool ? "已从收藏移除" : model["address"].string).font(.system(size: 11.5))
            .foregroundStyle(lookMuted).lineLimit(1)
        }.padding(EdgeInsets(top: 26, leading: 14, bottom: 12, trailing: 14)).frame(
          width: 168, alignment: .leading
        )
        .background(
          LinearGradient(
            colors: [lookMapLand.opacity(0), lookMapLand.opacity(0.92)], startPoint: .top,
            endPoint: .bottom)
        )
        .frame(width: 168, height: 168, alignment: .bottom)
        if !model["category"].string.isEmpty && !model["gone"].bool {
          pill(model["category"].string).offset(x: 12, y: 12)
        }
        if !model["scheduled"].isNull && !model["gone"].bool {
          Text("✓ " + model["scheduled"]["dayLabel"].string).font(
            .system(size: 11, weight: .semibold)
          ).foregroundStyle(.white)
            .padding(.horizontal, 7).frame(height: 22).background(markColor, in: Capsule()).frame(
              width: 144, alignment: .trailing
            ).offset(x: 12, y: 12)
        }
      } else {
        VStack(alignment: .leading, spacing: 3) {
          Text(model["category"].string.isEmpty ? "收藏地点" : model["category"].string).font(
            .system(size: 11, weight: .bold)
          ).foregroundStyle(markColor)
          Text(model["name"].string).font(.system(size: 18, weight: .bold)).lineLimit(2)
            .strikethrough(model["gone"].bool)
          Text(model["address"].string).font(.system(size: 11.5)).foregroundStyle(lookMuted)
            .lineLimit(2)
          Spacer(minLength: 0)
          Text(
            model["gone"].bool
              ? "已从收藏移除，恢复后这里会复原"
              : model["scheduled"].isNull
                ? "还没排进行程" : "✓ 已安排 · " + model["scheduled"]["dayLabel"].string
          )
          .font(.system(size: 12, weight: model["scheduled"].isNull ? .regular : .bold))
          .foregroundStyle(model["scheduled"].isNull ? lookMuted : markColor)
        }.padding(EdgeInsets(top: 16, leading: 16, bottom: 14, trailing: 16)).frame(
          width: 184, height: 168, alignment: .leading
        )
        .background(lookSurface).offset(x: 168)
      }
    }.frame(width: small ? 168 : 352, height: 168, alignment: .topLeading).background(
      lookMapLand)
  }

  private var pin: some View {
    ZStack(alignment: .top) {
      BoardWidgetPinShape().fill(markColor)
      BoardWidgetPinShape().stroke(.white, lineWidth: 2.5)
      Image(systemName: FavoriteMark.symbol(model["mark"])).font(.system(size: 17, weight: .bold))
        .foregroundStyle(.white).offset(y: 9)
    }.frame(width: 38, height: 48).shadow(color: .black.opacity(0.3), radius: 4, y: 5)
  }

  private var places: some View {
    let mapHeight: Double = large ? 200 : 168
    let box =
      large
      ? CGRect(x: 26, y: 40, width: 300, height: 140)
      : CGRect(x: 168, y: 22, width: 162, height: 124)
    let seed = "places-\(model["mark"]["icon"].string)-\(model["mark"]["color"].string)"
    return ZStack(alignment: .topLeading) {
      BoardWidgetMapSurface(
        seed: seed, width: 352, height: mapHeight, stops: stops, legs: [], box: box, location: nil,
        anchor: nil, style: style, zoom: zoom, baseURL: baseURL)
      if model["located"].number == 0 {
        empty(stops.isEmpty ? "这类收藏已全部移除" : "这类地点还没有坐标")
          .frame(width: large ? 352 : 182, height: mapHeight).offset(x: large ? 0 : 170)
      }
      if large {
        pill(
          model["title"].string + " · \(stops.count)", symbol: FavoriteMark.symbol(model["mark"])
        ).offset(x: 12, y: 12)
        VStack(spacing: 3) {
          ForEach(Array(stops.prefix(6).enumerated()), id: \.offset) { _, stop in
            HStack(spacing: 7) {
              stopNumber(stop, color: markColor)
              Text(stop["title"].string).font(.system(size: 12, weight: .bold)).lineLimit(1)
              Spacer(minLength: 2)
              Text(stop["located"].bool ? stop["address"].string : "未定位").font(.system(size: 10))
                .foregroundStyle(lookMuted).lineLimit(1)
            }.frame(height: 18).opacity(stop["located"].bool ? 1 : 0.55)
          }
          if stops.count > 6 {
            Text("还有 \(stops.count-6) 个地点").font(.system(size: 10)).foregroundStyle(lookMuted)
          }
          Spacer(minLength: 0)
        }.padding(.horizontal, 16).padding(.vertical, 10).frame(
          width: 352, height: 152, alignment: .topLeading
        ).background(lookSurface).offset(y: 200)
      } else {
        VStack(alignment: .leading, spacing: 5) {
          pill(model["title"].string, symbol: FavoriteMark.symbol(model["mark"]))
          HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text("\(stops.count)").font(.system(size: 30, weight: .heavy)).monospacedDigit()
            Text("个地点").font(.system(size: 12, weight: .semibold))
          }.padding(.top, 3)
          ForEach(Array(stops.prefix(3).enumerated()), id: \.offset) { _, stop in
            HStack(spacing: 5) {
              Text(BoardWidgetGeometry.fixed(stop["n"].number)).font(
                .system(size: 10, weight: .bold)
              ).foregroundStyle(markColor)
              Text(stop["title"].string).font(.system(size: 11)).lineLimit(1)
            }
          }
          if stops.count > 3 {
            Text("还有 \(stops.count-3) 个").font(.system(size: 10)).foregroundStyle(lookMuted)
          }
        }.padding(12).frame(width: 148, height: 148, alignment: .topLeading)
          .background(lookSurface.opacity(0.88), in: RoundedRectangle(cornerRadius: 21)).offset(
            x: 10, y: 10)
      }
    }.frame(width: 352, height: large ? 352 : 168, alignment: .topLeading).background(
      lookMapLand)
  }

  private var route: some View {
    let box =
      large
      ? CGRect(x: 34, y: 46, width: 284, height: 100)
      : CGRect(x: 182, y: 26, width: 146, height: 116)
    return ZStack(alignment: .topLeading) {
      BoardWidgetMapSurface(
        seed: "route-" + item["content"]["dayId"].string, width: 352, height: 168,
        stops: stops, legs: model["legs"].array, box: box, location: nil, anchor: nil, style: style,
        zoom: zoom, baseURL: baseURL)
      if !stops.contains(where: { $0["located"].bool }) {
        empty(stops.isEmpty ? "这天还没有安排" : "这天的安排还没有地点")
          .frame(width: large ? 352 : 170, height: 168).offset(x: large ? 0 : 170)
      }
      if large {
        pill(dayTitle + " · 路线").offset(x: 12, y: 12)
        VStack(alignment: .leading, spacing: 3) {
          ForEach(Array(stops.prefix(4).enumerated()), id: \.offset) { index, stop in
            if index > 0, model["legs"].array.indices.contains(index - 1) {
              let leg = model["legs"].array[index - 1]
              Text(
                leg["minutes"].isNull
                  ? "路程未估算" : "约 \(BoardWidgetGeometry.fixed(leg["minutes"].number)) 分钟"
              )
              .font(.system(size: 10.5)).foregroundStyle(lookMuted).padding(.leading, 28)
            }
            HStack(spacing: 9) {
              stopNumber(stop, color: Self.color(stop["sky"]["c"].string, fallback: lookAccent))
              Text(stop["title"].string).font(.system(size: 12, weight: .bold)).lineLimit(1)
                .strikethrough(model["gone"].bool)
              Spacer(minLength: 0)
              Text(stop["located"].bool ? stop["timeText"].string : "未定位").font(.system(size: 10))
                .foregroundStyle(lookMuted).lineLimit(1)
            }.frame(height: 22)
          }
          if stops.isEmpty {
            Text("这天还没有安排").font(.system(size: 13)).foregroundStyle(lookMuted)
          }
          Spacer(minLength: 0)
          Text(routeSummary).font(.system(size: 10)).foregroundStyle(lookMuted).lineLimit(2)
        }.padding(EdgeInsets(top: 11, leading: 16, bottom: 11, trailing: 16)).frame(
          width: 352, height: 184, alignment: .topLeading
        ).background(lookSurface).offset(y: 168)
      } else {
        VStack(alignment: .leading, spacing: 0) {
          pill(dayTitle)
          Spacer(minLength: 3)
          HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text("\(stops.count)").font(.system(size: 38, weight: .heavy)).monospacedDigit()
            Text("站").font(.system(size: 14, weight: .bold))
          }
          Label(timeTitle, systemImage: "point.topleft.down.curvedto.point.bottomright.up").font(
            .system(size: 12, weight: .semibold)
          ).foregroundStyle(lookAccent).padding(.top, 6)
          Text(routeEndpoints).font(.system(size: 11)).foregroundStyle(lookMuted).lineLimit(1)
            .strikethrough(model["gone"].bool).padding(.top, 3)
        }.padding(EdgeInsets(top: 12, leading: 13, bottom: 12, trailing: 13)).frame(
          width: 148, height: 148, alignment: .topLeading
        )
        .background(lookSurface.opacity(0.84), in: RoundedRectangle(cornerRadius: 21)).offset(
          x: 10, y: 10)
      }
    }.frame(width: 352, height: large ? 352 : 168, alignment: .topLeading).background(
      lookMapLand)
  }

  private var routeEndpoints: String {
    guard let first = stops.first else { return "" }
    guard stops.count > 1, let last = stops.last else { return first["title"].string }
    return first["title"].string + " → " + last["title"].string
  }
  private var routeSummary: String {
    var text = "\(stops.count) 站 · " + timeTitle
    if !model["distance"].isNull {
      text += " · \(BoardWidgetGeometry.fixed(model["distance"].number/1000,digits:1)) 公里"
    }
    if model["missing"].number > 0 && model["minutes"].number > 0 {
      text += " · \(BoardWidgetGeometry.fixed(model["missing"].number)) 段未估算"
    }
    if stops.count > 4 { text += " · 还有 \(stops.count-4) 站未列出" }
    return text
  }
  private func empty(_ title: String) -> some View {
    Text(title).font(.system(size: 12)).foregroundStyle(lookMuted).multilineTextAlignment(
      .center
    ).padding(12)
  }
  private func pill(_ title: String, symbol: String? = nil) -> some View {
    HStack(spacing: 4) {
      if let symbol { Image(systemName: symbol).font(.system(size: 10)) }
      Text(title).lineLimit(1)
    }.font(.system(size: 11.5, weight: .semibold)).padding(.horizontal, 8).frame(height: 22)
      .background(lookSelected.opacity(0.86), in: Capsule()).foregroundStyle(lookAccent)
  }
  private func stopNumber(_ stop: JSON, color: Color) -> some View {
    Text(BoardWidgetGeometry.fixed(stop["n"].number)).font(.system(size: 10, weight: .heavy))
      .foregroundStyle(Color.black.opacity(0.85))
      .frame(width: 20, height: 20).background(color, in: Circle())
  }
  static func color(_ hex: String, fallback: Color) -> Color {
    let raw = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
    guard raw.count == 6, let number = UInt32(raw, radix: 16) else { return fallback }
    return Color(
      red: Double((number >> 16) & 255) / 255, green: Double((number >> 8) & 255) / 255,
      blue: Double(number & 255) / 255)
  }
}

private struct BoardWidgetPinShape: Shape {
  func path(in rect: CGRect) -> Path {
    var path = Path()
    path.move(to: CGPoint(x: 19, y: 47))
    path.addCurve(
      to: CGPoint(x: 3, y: 18), control1: CGPoint(x: 19, y: 47), control2: CGPoint(x: 3, y: 30))
    path.addArc(
      center: CGPoint(x: 19, y: 18), radius: 16, startAngle: .degrees(180), endAngle: .degrees(0),
      clockwise: false)
    path.addCurve(
      to: CGPoint(x: 19, y: 47), control1: CGPoint(x: 35, y: 30), control2: CGPoint(x: 19, y: 47))
    path.closeSubpath()
    return path.applying(CGAffineTransform(scaleX: rect.width / 38, y: rect.height / 48))
  }
}
