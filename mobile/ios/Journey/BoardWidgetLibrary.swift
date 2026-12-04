import SwiftUI

struct BoardWidgetChoice: Identifiable {
  let title: String
  let content: JSON
  let size: String
  let id: String

  init(_ title: String, kind: String, size: String, sourceKey: String? = nil, source: JSON = .null) {
    self.title = title
    self.size = size
    id = kind + (source.isNull ? "" : "." + (source["icon"].string.isEmpty
      ? source.string : source["icon"].string + "." + source["color"].string)) + "." + size
    var values: [String: JSON] = ["type": .string("widget"), "kind": .string(kind)]
    if let sourceKey { values[sourceKey] = source }
    content = .object(values)
  }

  var item: JSON {
    let base = BoardDisplay.widgetSizes[size] ?? [168, 168]
    return .object([
      "content": content, "style": .object(["size": .string(size)]),
      "frame": .object(["w": .number(Double(base[0])), "h": .number(Double(base[1])), "scale": .number(1)]),
    ])
  }
}

struct BoardWidgetLibrary: View {
  @EnvironmentObject private var journey: JourneyStore
  @State private var query = ""
  let baseURL: String
  let choose: (BoardWidgetChoice) -> Void

  var body: some View {
    List {
      if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        Section("概览") {
          preview(BoardWidgetChoice("倒计时", kind: "countdown", size: "S"))
          preview(BoardWidgetChoice("当地时间", kind: "clock", size: "S"))
          preview(BoardWidgetChoice("费用", kind: "expense", size: "S"))
        }
      }
      let groups = BoardWidgetRules.placeGroups(journey.snapshot)
      if !groups.isEmpty {
        Section("收藏地点") {
          ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
            let name = BoardWidgetRules.markGroupName(group)
            let favorites = group["favorites"].array.filter {
              matches(name, $0["payload"]["name"].string, $0["payload"]["address"].string)
            }
            if !favorites.isEmpty {
              DisclosureGroup(name) {
                if group["preset"].bool && query.isEmpty {
                  preview(BoardWidgetChoice("整类加入：\(name)", kind: "places", size: "M", sourceKey: "mark", source: group["mark"]))
                }
                ForEach(favorites) { favorite in
                  add(BoardWidgetChoice("添加地点：\(favorite["payload"]["name"].string)", kind: "place", size: "S",
                                        sourceKey: "favoriteId", source: .string(favorite.id)), icon: "mappin")
                }
              }
            }
          }
        }
      }
      ForEach(journey.days) { day in
        let title = dayTitle(day, trip: journey.trip)
        let activities = ActivityOrder.ordered(journey.objects, dayID: day.id)
        let searchResults = activities.filter { matches(title, $0["payload"]["title"].string, $0["payload"]["place"]["name"].string) }
        if matches(title) || !searchResults.isEmpty {
          Section(title) {
            if matches(title) {
              preview(BoardWidgetChoice("添加\(title)概览", kind: "day", size: "M", sourceKey: "dayId", source: .string(day.id)))
              if activities.filter({ !$0["payload"]["place"]["lng"].isNull && !$0["payload"]["place"]["lat"].isNull }).count >= 2 {
                preview(BoardWidgetChoice("添加\(title)路线", kind: "route", size: "M", sourceKey: "dayId", source: .string(day.id)))
              }
            }
            ForEach(searchResults) { activity in
              let name = activity["payload"]["title"].string
              Menu {
                ForEach(["S", "M"], id: \.self) { size in
                  let choice = BoardWidgetChoice("\(BoardWidgetResize.title(size)) · \(name)", kind: "activity", size: size,
                                                 sourceKey: "activityId", source: .string(activity.id))
                  Button(choice.title) { choose(choice) }
                    .accessibilityIdentifier("board.widget.add." + choice.id)
                }
              } label: { Label(name, systemImage: "calendar") }
                .accessibilityIdentifier("board.widget.activity." + activity.id)
            }
          }
        }
      }
    }
    .navigationTitle("小组件")
    .navigationBarTitleDisplayMode(.inline)
    .searchable(text: $query, prompt: "搜索活动、地点或第几天")
  }

  private func matches(_ candidates: String...) -> Bool {
    let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
    return term.isEmpty || candidates.contains { $0.localizedCaseInsensitiveContains(term) }
  }

  private func add(_ choice: BoardWidgetChoice, icon: String) -> some View {
    Button { choose(choice) } label: { Label(choice.title, systemImage: icon) }
      .accessibilityIdentifier("board.widget.add." + choice.id)
  }

  private func preview(_ choice: BoardWidgetChoice) -> some View {
    let base = BoardDisplay.widgetSizes[choice.size] ?? [168, 168]
    let w = Double(base[0]) * 0.5, h = Double(base[1]) * 0.5
    var item = choice.item
    item["frame"]["w"] = .number(w)
    item["frame"]["h"] = .number(h)
    return Button {
      choose(choice)
    } label: {
      HStack(spacing: 12) {
        BoardWidgetView(item: item, snapshot: journey.snapshot, zoom: 1, baseURL: baseURL)
          .frame(width: w, height: h)
          .accessibilityHidden(true)
        Text(choice.title)
      }
    }
    .accessibilityLabel(choice.title)
    .accessibilityIdentifier("board.widget.add." + choice.id)
  }
}
