import SwiftUI

struct BoardWidgetDayCard: View {
  @Environment(\.journeyPalette) private var palette
  let model: JSON
  private var size: String { model["size"].string }
  private var events: [JSON] { model["items"].array }

  var body: some View {
    Group {
      if size == "M" {
        HStack(alignment: .top, spacing: 14) {
          VStack(alignment: .leading, spacing: 6) {
            dateNumber(56)
            metadata
            Spacer(minLength: 0)
            count
          }.frame(width: 92, alignment: .leading)
          rows(limit: 3).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
        }
      } else {
        VStack(alignment: .leading, spacing: 0) {
          HStack(alignment: .bottom, spacing: 9) {
            dateNumber(42)
            metadata
            if size == "L" { Spacer(minLength: 0); count }
          }
          if size == "L" {
            timeline.padding(.top, 14)
          } else {
            rows(limit: 2).padding(.top, 10)
          }
          Spacer(minLength: 0)
        }
      }
    }
    .padding(.horizontal, 15).padding(.vertical, 14)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    .background(LinearGradient(colors: [palette.widgetInkA, palette.widgetInkB], startPoint: .topLeading, endPoint: .bottomTrailing))
  }

  private func dateNumber(_ fontSize: CGFloat) -> some View {
    Text(model["dateNumber"].isNull ? "–" : BoardWidgetAppearance.text(model["dateNumber"]))
      .font(.system(size: fontSize, weight: .light)).tracking(-2).monospacedDigit().lineLimit(1)
  }

  private var metadata: some View {
    VStack(alignment: .leading, spacing: 1) {
      Text(model["weekday"].string).fontWeight(.bold).foregroundStyle(palette.widgetBrandHi)
      Text(model["dayLabel"].string).opacity(0.6)
    }.font(.system(size: 11.5)).padding(.bottom, 2)
  }

  private var count: some View {
    Text(model["count"].number == 0 ? "" : "\(Int(model["count"].number)) 项安排")
      .font(.system(size: 11)).opacity(0.55).padding(.bottom, 3)
  }

  @ViewBuilder private func rows(limit: Int) -> some View {
    if events.isEmpty {
      Text("这天还没有安排").font(.system(size: 13)).opacity(0.5)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    } else {
      VStack(alignment: .leading, spacing: 5) {
        ForEach(Array(events.prefix(limit).enumerated()), id: \.offset) { _, event in
          eventRow(event)
        }
        if events.count > limit { more(events.count - limit) }
      }
    }
  }

  private func eventRow(_ event: JSON) -> some View {
    let color = BoardWidgetAppearance.color(event["sky"]["c"].string, palette: palette)
    let detail = [event["timeText"].string, event["placeName"].string].filter { !$0.isEmpty }.joined(separator: " · ")
    return VStack(alignment: .leading, spacing: 1) {
      Text(event["title"].string).font(.system(size: 13, weight: .bold)).lineLimit(1)
      Text(detail.isEmpty ? "时间地点未定" : detail).font(.system(size: 11)).opacity(0.85).lineLimit(1)
    }
    .padding(EdgeInsets(top: 5, leading: 11, bottom: 5, trailing: 8))
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(color.opacity(0.26), in: RoundedRectangle(cornerRadius: 7))
    .overlay(alignment: .leading) { RoundedRectangle(cornerRadius: 2).fill(color).frame(width: 3).padding(.vertical, 5).padding(.leading, 4) }
  }

  private var timeline: some View {
    VStack(alignment: .leading, spacing: 0) {
      if events.isEmpty {
        Text("这天还没有安排").font(.system(size: 13)).opacity(0.5)
      } else {
        ForEach(Array(events.prefix(4).enumerated()), id: \.offset) { index, event in
          if index > 0 {
            HStack(spacing: 5) {
              if !event["legIn"].isNull {
                Image(systemName: "point.bottomleft.forward.to.point.topright.scurvepath")
                Text(event["legIn"].string).lineLimit(1)
              }
            }.font(.system(size: 10.5)).opacity(0.6)
              .padding(.leading, 21).frame(height: event["legIn"].isNull ? 10 : 25, alignment: .leading)
              .overlay(alignment: .leading) { DashedTimelineLine().stroke(.white.opacity(0.22), style: StrokeStyle(lineWidth: 2, dash: [2, 3])).frame(width: 1).padding(.leading, 10) }
          }
          let color = BoardWidgetAppearance.color(event["sky"]["c"].string, palette: palette)
          HStack(alignment: .top, spacing: 10) {
            Text(String(index + 1)).font(.system(size: 11.5, weight: .heavy))
              .foregroundStyle(Color(red: 16 / 255, green: 21 / 255, blue: 26 / 255))
              .frame(width: 22, height: 22).background(color, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
              Text([event["timeText"].string.isEmpty ? "时间待定" : event["timeText"].string, event["placeName"].string].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.system(size: 11)).lineLimit(1).foregroundStyle(color)
              Text(event["title"].string).font(.system(size: 14, weight: .bold)).lineLimit(1)
            }
          }.padding(.bottom, 4)
        }
        if events.count > 4 { more(events.count - 4).padding(.top, 6) }
      }
    }
  }

  private func more(_ number: Int) -> some View {
    Text("还有 \(number) 项").font(.system(size: 11)).opacity(0.5).padding(.leading, 4)
  }

  private struct DashedTimelineLine: Shape {
    func path(in rect: CGRect) -> Path { Path { $0.move(to: CGPoint(x: rect.midX, y: rect.minY)); $0.addLine(to: CGPoint(x: rect.midX, y: rect.maxY)) } }
  }
}
