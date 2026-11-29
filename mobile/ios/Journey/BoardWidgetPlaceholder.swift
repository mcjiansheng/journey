import SwiftUI

struct BoardWidgetPlaceholder: View {
  @Environment(\.journeyPalette) private var palette
  let item: JSON
  let size: CGSize
  var unknown = false

  private var title: String {
    if unknown { return "未知对象" }
    let names = ["activity": "日程", "day": "这一天", "place": "地点", "places": "地点分类", "route": "当日路线", "countdown": "倒计时", "clock": "当地时间", "expense": "费用"]
    return names[item["content"]["kind"].string] ?? "未知小组件"
  }
  private var sizeName: String {
    let names = ["S": "小号", "M": "中号", "L": "大号"]
    return names[BoardDisplay.widgetSize(item)] ?? "小号"
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      Image(systemName: unknown ? "square.dashed" : "square.grid.2x2")
        .font(.system(size: 24)).foregroundStyle(palette.accent)
      Spacer(minLength: 0)
      Text(title).font(.system(size: 17, weight: .bold, design: .rounded))
      if !unknown { Text(sizeName).font(.system(size: 12, weight: .medium)).foregroundStyle(palette.muted) }
    }.padding(16)
      .frame(width: size.width, height: size.height, alignment: .topLeading)
      .background(palette.surface, in: RoundedRectangle(cornerRadius: 30))
      .overlay { RoundedRectangle(cornerRadius: 30).strokeBorder(palette.border, style: StrokeStyle(lineWidth: 1, dash: [6, 4])) }
      .foregroundStyle(palette.text)
      .clipped()
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(unknown ? title : "\(title)小组件，\(sizeName)")
  }
}
