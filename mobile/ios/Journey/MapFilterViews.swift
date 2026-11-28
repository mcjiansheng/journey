import SwiftUI

struct MapFilterMenu: View {
  @Binding var filter: MapFilter
  let legend: [MapLegendEntry]

  var body: some View {
    Menu {
      Menu("图层 · \(filter.layer.rawValue)") {
        Picker("图层", selection: $filter.layer) {
          ForEach(MapFilter.Layer.allCases, id: \.self) { Text($0.rawValue).tag($0) }
        }
      }
      Menu("类别 · \(filter.category.rawValue)") {
        Picker("类别", selection: $filter.category) {
          ForEach(MapFilter.Category.allCases, id: \.self) { Text($0.rawValue).tag($0) }
        }
      }
      Menu("安排状态 · \(filter.arrangement.rawValue)") {
        Picker("安排状态", selection: $filter.arrangement) {
          ForEach(MapFilter.Arrangement.allCases, id: \.self) { Text($0.rawValue).tag($0) }
        }
      }
      if !legend.isEmpty {
        let selectedMark = legend.first { $0.id == filter.mark }.map(legendName) ?? "全部"
        Menu("标记 · \(selectedMark)") {
          Picker("标记", selection: $filter.mark) {
            Text("全部").tag(String?.none)
            ForEach(legend) { entry in
              let name = legendName(entry)
              let duplicate = legend.contains { $0.id != entry.id && legendName($0) == name }
              let description = legendMarkDescription(entry)
              Label(duplicate ? "\(name) · \(description)" : name,
                systemImage: FavoriteMark.symbol(entry.preset["payload"]))
                .accessibilityLabel(Text("\(name)，\(description)"))
                .tag(Optional(entry.id))
            }
          }
        }
      }
      if filter.isActive {
        Button("清除筛选", systemImage: "arrow.counterclockwise") { filter = MapFilter() }
      }
    } label: {
      Label(
        "筛选地点",
        systemImage: filter.isActive ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
    }
    .accessibilityValue(filter.isActive ? "已筛选" : "")
    .accessibilityIdentifier("map.filter")
  }
}

struct MapLegendSheet: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.dismiss) private var dismiss
  @Binding var mark: String?
  let entries: [MapLegendEntry]

  var body: some View {
    NavigationStack {
      JourneyList {
        if entries.isEmpty {
          Text("还没有正在使用的标记预设").foregroundStyle(palette.muted)
        }
        ForEach(entries) { entry in
          let selected = mark == entry.id
          Button {
            mark = selected ? nil : entry.id
            dismiss()
          } label: {
            HStack {
              FavoriteMarkBadge(mark: entry.preset["payload"]).accessibilityHidden(true)
              Text(legendName(entry))
              Spacer()
              Text("\(entry.count)").monospacedDigit().foregroundStyle(palette.muted)
              if selected {
                Image(systemName: "checkmark").foregroundStyle(palette.accent)
                  .accessibilityHidden(true)
              }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
          }
          .accessibilityLabel(Text("\(legendName(entry))，\(legendMarkDescription(entry))"))
          .accessibilityValue("\(entry.count) 个收藏")
          .accessibilityAddTraits(selected ? .isSelected : [])
          .accessibilityIdentifier("map.legend.\(entry.id)")
        }
      }
      .navigationTitle("标记图例")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { Button("完成") { dismiss() } }
    }
    .presentationDetents([.medium, .large])
  }
}

private func legendName(_ entry: MapLegendEntry) -> String {
  let name = entry.preset["payload"]["name"].string
  return name.isEmpty ? "未命名" : name
}

private func legendMarkDescription(_ entry: MapLegendEntry) -> String {
  let mark = entry.preset["payload"]
  let shapes = [
    "circle": "圆形", "triangle": "三角形", "square": "方形", "diamond": "菱形",
    "hexagon": "六边形", "star": "星形", "heart": "心形", "flag": "旗形",
  ]
  let colors = [
    "blue": "海图蓝", "green": "森林绿", "coral": "珊瑚红", "amber": "琥珀",
    "purple": "梅紫", "rose": "玫红", "sky": "天蓝", "graphite": "石墨",
  ]
  return [colors[mark["color"].string], shapes[mark["icon"].string]].compactMap { $0 }.joined()
}
