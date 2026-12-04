import SwiftUI

struct BoardWidgetView: View {
  @State private var modelCache = BoardWidgetFrameModelCache()
  let item: JSON
  let snapshot: JSON
  let zoom: CGFloat
  let baseURL: String

  var body: some View {
    TimelineView(.periodic(from: .now, by: 60)) { context in
      let model = modelCache.model(snapshot: snapshot, item: item, now: context.date)
      BoardWidgetFrame(item: item, model: model) {
        switch item["content"]["kind"].string {
        case "activity": BoardWidgetActivityCard(item: item, model: model)
        case "day": BoardWidgetDayCard(model: model)
        case "countdown": BoardWidgetCountdownCard(item: item, model: model)
        case "clock": BoardWidgetClockCard(item: item, model: model)
        case "expense": BoardWidgetExpenseCard(item: item, model: model)
        case "place", "places", "route":
          BoardWidgetMapCard(item: item, model: model, zoom: zoom, baseURL: baseURL)
        default:
          Text("未知小组件").font(.system(size: 14)).padding(16)
        }
      }
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(BoardWidgetAppearance.label(model, kind: item["content"]["kind"].string))
    }
  }
}

enum BoardWidgetAppearance {
  static func color(_ value: String, palette: DesignTokens.Colors) -> Color {
    switch value {
    case "var(--widget-brand-a)": return palette.widgetBrandA
    case "var(--widget-brand-b)": return palette.widgetBrandB
    case "var(--widget-brand-hi)": return palette.widgetBrandHi
    case "var(--accent)", "var(--map-route)": return palette.accent
    default:
      let source = value.trimmingCharacters(in: CharacterSet(charactersIn: "#"))
      guard let hex = UInt64(source, radix: 16), source.count == 6 || source.count == 8 else { return .white }
      let rgb = source.count == 8 ? hex >> 8 : hex
      let alpha = source.count == 8 ? Double(hex & 255) / 255 : 1
      return Color(red: Double((rgb >> 16) & 255) / 255, green: Double((rgb >> 8) & 255) / 255,
                   blue: Double(rgb & 255) / 255, opacity: alpha)
    }
  }

  static func text(_ value: JSON) -> String {
    if case .number(let number) = value { return number.formatted(.number.grouping(.never).precision(.fractionLength(0...3))) }
    return value.string
  }

  static func label(_ model: JSON, kind: String) -> String {
    let gone = model["gone"].bool ? "，已移除" : ""
    switch kind {
    case "activity": return "日程小组件，\(model["title"].string)，\(model["time"]["text"].string)\(gone)"
    case "day": return "日程概览小组件，\(model["dayLabel"].string)，\(Int(model["count"].number)) 项安排\(gone)"
    case "place": return "地点小组件，\(model["name"].string)\(gone)"
    case "places": return "地点分类小组件，\(model["title"].string)\(gone)"
    case "route": return "路线小组件，\(model["dayLabel"].string)，\(model["stops"].array.count) 站\(gone)"
    case "countdown": return "倒计时小组件，\(model["label"].string) \(text(model["number"]))\(model["unit"].string)"
    case "clock": return "时钟小组件，\(model["destination"].string) \(model["timeStr"].string)"
    case "expense": return "费用小组件，已支付 \(model["formattedTotal"].string)"
    default: return "未知小组件"
    }
  }
}
