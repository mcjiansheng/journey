import Foundation

extension BoardWidgetRules {
  static func dependencies(_ snapshot: JSON, _ item: JSON) -> JSON {
    guard snapshot != .null else { return .string("") }
    let objects = snapshot["objects"].array
    let content = item["content"]
    let size = jsText(value(item, "style", "size"))
    func find(_ id: JSON) -> JSON? { objects.first { $0["id"] == id } }
    switch content["kind"].string {
    case "activity":
      guard let activity = find(content["activityId"]) else { return .string("missing") }
      let dayID = activity["payload"]["dayId"]
      let order = JSRules.truthy(dayID) ? ActivityOrder.ordered(objects, dayID: dayID.string).map(\.id).joined(separator: ",") : ""
      let leg = objects.first { $0["kind"].string == "route" && $0["payload"]["toId"] == activity["id"] && $0["state"].string == "active" }
      return .string("\(jsText(value(activity, "id"))):\(jsText(value(activity, "state"))):\(jsText(value(activity, "generation"))):\(order):\(jsText(or(leg?["generation"] ?? .null, .integer(0)))):\(size)")
    case "day", "route":
      let day = find(content["dayId"])
      let dayActs = JSRules.truthy(content["dayId"]) ? ActivityOrder.ordered(objects, dayID: content["dayId"].string).map { activity in
        [value(activity, "id"), value(activity, "state"), value(activity, "payload", "title"),
         value(activity, "payload", "time", "start"), value(activity, "payload", "place", "lng")].map(jsText).joined(separator: ":")
      }.joined(separator: "|") : ""
      let routes = objects.filter { $0["kind"].string == "route" }.map { route in
        [value(route, "id"), value(route, "state"), value(route, "payload", "minutes")].map(jsText).joined(separator: ":")
      }.joined(separator: "|")
      return .string("\(jsText(value(day, "id"))):\(jsText(value(day, "state"))):\(dayActs):\(routes):\(size)")
    case "place":
      let favorite = JSRules.truthy(content["favoriteId"]) ? find(content["favoriteId"]) : nil
      let linked = JSRules.truthy(item["linkedActivityId"]) ? find(item["linkedActivityId"]) : nil
      let linkedDay = JSRules.truthy(linked?["payload"]["dayId"]) ? find(linked!["payload"]["dayId"]) : nil
      return .string([value(favorite, "id"), value(favorite, "state"), value(favorite, "generation"),
                      value(linked, "id"), value(linked, "state"), value(linkedDay, "id"), value(linkedDay, "state")]
        .map(jsText).joined(separator: ":") + ":" + size)
    case "places":
      let mark = or(content["mark"], .object([:]))
      let favorites = objects.filter { $0["kind"].string == "favorite" && sameMark(or($0["payload"]["mark"], defaultMark), mark) }
        .map { favorite in
          [value(favorite, "id"), value(favorite, "state"), value(favorite, "generation"), value(favorite, "payload", "lng"), value(favorite, "payload", "name")]
            .map(jsText).joined(separator: ":")
        }.joined(separator: "|")
      let preset = objects.first { $0["kind"].string == "markPreset" && sameMark($0["payload"], mark) }
      return .string("\(favorites):\(jsText(value(preset, "payload", "name"))):\(jsText(value(preset, "state"))):\(size)")
    case "countdown":
      let count = objects.filter { $0["kind"].string == "activity" && $0["state"].string == "active" }.count
      return .string("\(jsText(value(snapshot, "trip", "startDate"))):\(jsText(value(snapshot, "trip", "dayCount"))):\(count):\(size)")
    case "clock":
      return .string("\(jsText(value(snapshot, "trip", "timezone"))):\(jsText(value(snapshot, "trip", "destination"))):\(size)")
    case "expense":
      let expenses = objects.filter { $0["kind"].string == "expense" }.map { expense in
        [value(expense, "id"), value(expense, "state"), value(expense, "payload", "payment", "status"), value(expense, "payload", "payment", "amountMinor")]
          .map(jsText).joined(separator: ":")
      }.joined(separator: "|")
      let members: JSON? = snapshot.dictionary["members"].flatMap { if case .array(let list) = $0 { return .integer(list.count) }; return nil }
      return .string("\(expenses):\(jsText(members)):\(size)")
    default: return .string("")
    }
  }

  static func sameMark(_ a: JSON, _ b: JSON) -> Bool {
    JSRules.truthy(a) && JSRules.truthy(b) && a.dictionary["icon"] == b.dictionary["icon"] && a.dictionary["color"] == b.dictionary["color"]
  }

  static func markColor(_ mark: JSON, fallback: String) -> String {
    guard let index = FavoriteMark.colors.firstIndex(of: mark["color"].string) else { return fallback }
    return "#" + FavoriteMark.hex[index]
  }

  static func markPath(_ mark: JSON) -> String { markPaths[mark["icon"].string] ?? markPaths["star"]! }

  static func or(_ value: JSON, _ fallback: JSON) -> JSON { JSRules.truthy(value) ? value : fallback }

  /// Missing properties stay distinct from null inside the web dependency strings.
  static func value(_ object: JSON?, _ keys: String...) -> JSON? {
    keys.reduce(object) { $0?.dictionary[$1] }
  }

  static func jsText(_ value: JSON?) -> String {
    switch value {
    case nil: return "undefined"
    case .null?: return "null"
    case .string(let text)?: return text
    case .number(let number)?:
      if number == 0 { return "0" }
      return number.rounded() == number && abs(number) < 1e21 ? String(format: "%.0f", number) : String(number)
    case .bool(let bool)?: return bool ? "true" : "false"
    case .array(let array)?: return array.map { $0 == .null ? "" : jsText($0) }.joined(separator: ",")
    case .object?: return "[object Object]"
    }
  }

  static func finiteNumber(_ value: JSON) -> Double? {
    if case .number(let number) = value, number.isFinite { return number }
    return nil
  }

  static func legRoute(_ objects: [JSON], from: String, to: String) -> JSON? {
    let matches = objects.filter { $0["kind"].string == "route" && $0["payload"]["fromId"].string == from && $0["payload"]["toId"].string == to }
    return matches.first { $0["state"].string == "active" } ?? matches.first { $0["state"].string != "deleted" }
  }

  static func timeLabel(_ payload: JSON) -> String {
    let time = payload["time"]
    if time["mode"].string != "precise" {
      let period = time["period"].string
      return ["morning": "上午", "afternoon": "下午", "evening": "晚上", "anytime": "", "unsorted": ""][period] ?? period
    }
    let start = time["start"].string
    if start.isEmpty { return "" }
    let end = time["end"].string
    let offset = time["endDayOffset"].number
    return start + (end.isEmpty ? "" : "–" + (offset == 0 ? "" : offset == 1 ? "次日" : "\(jsText(.number(offset)))天后") + end)
  }

  static func departure(previous: JSON, target: JSON, route: JSON) -> String? {
    let time = target["payload"]["time"]
    let start = time["start"].string
    guard time["mode"].string == "precise", start.range(of: #"^[0-9]{2}:[0-9]{2}$"#, options: .regularExpression) != nil,
          let minutes = finiteNumber(route["payload"]["minutes"]) else { return nil }
    let parts = start.split(separator: ":").map { Double($0)! }
    let departure = parts[0] * 60 + parts[1] - target["payload"]["buffers"]["before"].number - minutes
    let normalized = (departure.truncatingRemainder(dividingBy: 1440) + 1440).truncatingRemainder(dividingBy: 1440)
    let hour = String(format: "%02.0f", floor(normalized / 60))
    let minute = jsText(.number(normalized.truncatingRemainder(dividingBy: 60)))
    let paddedMinute = minute.count < 2 ? "0" + minute : minute
    return (departure < 0 ? "前一天 " : departure >= 1440 ? "次日 " : "") + hour + ":" + paddedMinute
  }

  static func formatMD(_ date: String) -> String {
    let parts = date.split(separator: "-")
    guard parts.count == 3 else { return "" }
    return "\(Int(parts[1]) ?? 0)/\(Int(parts[2]) ?? 0)"
  }

  static func weekday(_ date: String) -> String {
    ["周日", "周一", "周二", "周三", "周四", "周五", "周六"][JourneyDate.calendar.component(.weekday, from: JourneyDate.date(date)) - 1]
  }

  static func dayLabel(_ day: JSON, trip: JSON) -> String {
    let start = trip["startDate"].string
    let date = day["payload"]["date"].string
    let ordinal = !start.isEmpty && !date.isEmpty
      ? floor(JourneyDate.date(date).timeIntervalSince(JourneyDate.date(start)) / 86400 + 0.5) + 1
      : day["payload"]["ordinal"].number
    return "第\(jsText(.number(ordinal)))天"
  }

  static func visibleDays(_ snapshot: JSON) -> [JSON] {
    guard snapshot["trip"] != .null else { return [] }
    let trip = snapshot["trip"]
    let start = trip["startDate"].string
    let count = trip["dayCount"].number
    let end = start.isEmpty ? "" : JourneyDate.string(JourneyDate.calendar.date(byAdding: .day, value: Int(count), to: JourneyDate.date(start))!)
    return snapshot["objects"].array.filter { object in
      guard object["kind"].string == "day", object["state"].string == "active" else { return false }
      let payload = object["payload"]
      return start.isEmpty ? !JSRules.truthy(payload["date"]) && payload["ordinal"].number >= 1 && payload["ordinal"].number <= count
        : payload["date"].string >= start && payload["date"].string < end
    }.sorted { a, b in start.isEmpty ? a["payload"]["ordinal"].number < b["payload"]["ordinal"].number : a["payload"]["date"].string < b["payload"]["date"].string }
  }
}
