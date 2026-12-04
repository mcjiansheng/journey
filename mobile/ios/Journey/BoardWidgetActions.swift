import SwiftUI

enum BoardWidgetDestination: Equatable {
  case activity(String)
  case day(String)
  case map(favoriteID: String?)
  case ledger

  init?(_ item: JSON) {
    let content = item["content"]
    guard content["type"].string == "widget" else { return nil }
    switch content["kind"].string {
    case "activity": self = .activity(content["activityId"].string)
    case "day", "route": self = .day(content["dayId"].string)
    case "place": self = .map(favoriteID: content["favoriteId"].isNull ? nil : content["favoriteId"].string)
    case "places": self = .map(favoriteID: nil)
    case "expense": self = .ledger
    default: return nil
    }
  }

  var title: String {
    switch self {
    case .activity, .day: "在行程中查看"
    case .map: "在地图查看"
    case .ledger: "打开账本"
    }
  }
}

enum BoardWidgetScheduling {
  // A separate undated day sits outside every dated or ordinal trip plan.
  static let undatedOrdinal = 366

  static func canSchedule(_ item: JSON) -> Bool {
    item["content"]["type"].string == "widget" && item["content"]["kind"].string == "place"
      && item["linkedActivityId"].string.isEmpty && !BoardEditContent.isLocked(item)
  }

  static func activityPatch(_ item: JSON, objects: [JSON], dayID: String) -> JSON {
    let content = item["content"]
    let source = content["place"].isNull
      ? objects.first { $0.id == content["favoriteId"].string && $0["kind"].string == "favorite" }?["payload"] ?? .null
      : content["place"]
    var patch: JSON = .object(["dayId": .string(dayID), "order": .number(999), "title": .string("安排")])
    if !source.isNull {
      let name: JSON = source["name"].string.isEmpty ? .string("新地点") : source["name"]
      patch["title"] = name
      patch["place"] = .object([
        "name": name, "address": .string(source["address"].string),
        "lng": source["lng"], "lat": source["lat"], "provider": source["provider"],
        "providerPlaceId": source["providerPlaceId"], "category": .string(source["category"].string),
        "sourceUrl": .string(source["sourceUrl"].string), "fetchedAt": source["fetchedAt"],
        "coordSystem": source["coordSystem"].string.isEmpty ? .string("GCJ-02") : source["coordSystem"],
      ])
    }
    return patch
  }

  @MainActor static func schedule(_ item: JSON, chosenDayID: String?, journey: JourneyStore,
                                  boards: BoardStore, tripID: String, accountID: String) async throws {
    guard let current = boards.activeItems.first(where: { $0.id == item.id }), canSchedule(current) else { return }
    let dayID: String
    if let chosenDayID {
      dayID = chosenDayID
    } else {
      dayID = JourneyDate.dayID(trip: tripID, date: "", ordinal: undatedOrdinal)
      if let destination = journey.objects.first(where: { $0.id == dayID }),
         destination["state"].string == "deleted" {
        throw APIError(message: "暂不定日期的计划日已删除，请先恢复")
      }
      if !journey.objects.contains(where: { $0.id == dayID }) {
        try await journey.mutate(kind: "create", type: "day",
                                 patch: .object(["date": .null, "ordinal": .number(Double(undatedOrdinal))]),
                                 id: dayID, expectedTrip: tripID, expectedAccount: accountID)
      }
    }
    let activityID = UUID().uuidString.lowercased()
    try await journey.mutate(kind: "create", type: "activity",
                             patch: activityPatch(current, objects: journey.objects, dayID: dayID),
                             id: activityID, expectedTrip: tripID, expectedAccount: accountID)
    _ = try await boards.patch(current.id, .object(["linkedActivityId": .string(activityID)]))
  }
}

struct BoardWidgetScheduleSheet: View {
  @Environment(\.dismiss) private var dismiss
  let days: [JSON]
  let trip: JSON
  let choose: (String?) -> Void

  var body: some View {
    NavigationStack {
      List {
        ForEach(days) { day in
          Button(dayTitle(day, trip: trip)) { choose(day.id); dismiss() }
            .accessibilityIdentifier("board.widget.schedule." + day.id)
        }
        Button("暂不定日期") { choose(nil); dismiss() }
          .accessibilityIdentifier("board.widget.schedule.undated")
      }
      .navigationTitle("加入行程")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } } }
    }
    .presentationDetents([.medium, .large])
  }
}
