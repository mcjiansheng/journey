import Foundation

/// Widget data follows app/src/board-widgets.js at the published web baseline.
enum BoardWidgetRules {
  static let defaultMark: JSON = .object(["icon": .string("star"), "color": .string("amber")])
  static let modeNames = ["walking": "步行", "driving": "驾车", "bicycling": "骑行", "transit": "公共交通"]
  static let iconNames = ["circle": "圆", "triangle": "三角", "square": "方块", "diamond": "菱形", "hexagon": "六边形", "star": "星", "heart": "心", "flag": "旗"]
  static let colorNames = ["blue": "海图蓝", "green": "森林绿", "coral": "珊瑚红", "amber": "琥珀", "purple": "梅紫", "rose": "玫红", "sky": "天蓝", "graphite": "石墨"]
  static let markPaths = [
    "circle": "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Z",
    "triangle": "M12 3 22 21H2Z",
    "square": "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z",
    "diamond": "m12 2 10 10-10 10L2 12Z",
    "hexagon": "m12 2 9 5v10l-9 5-9-5V7Z",
    "star": "m12 2 3.1 6.3L22 9.3l-5 4.9 1.2 6.9L12 17.8l-6.2 3.3L7 14.2 2 9.3l6.9-1Z",
    "heart": "M12 21 3.2 12.2A5.6 5.6 0 0 1 12 5.4a5.6 5.6 0 0 1 8.8 6.8Z",
    "flag": "M4 2h2v1c5-3 8 4 15 0v12c-7 4-10-3-15 0v7H4Z",
  ]

  static func model(_ snapshot: JSON, _ item: JSON, now: Date = .now,
                    deviceTimeZone: String = TimeZone.current.identifier) -> JSON {
    switch item["content"]["kind"].string {
    case "activity": return activityModel(snapshot, item)
    case "day": return dayModel(snapshot, item)
    case "place": return placeModel(snapshot, item)
    case "places": return placesModel(snapshot, item)
    case "route": return routeModel(snapshot, item)
    case "countdown": return countdownModel(snapshot, item, now: now)
    case "clock": return clockModel(snapshot, item, now: now, deviceTimeZone: deviceTimeZone)
    case "expense": return expenseModel(snapshot, item, now: now)
    default:
      var value: JSON = .object(["size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(false)])
      if let kind = item["content"].dictionary["kind"] { value["kind"] = kind }
      return value
    }
  }

  static func placeGroups(_ snapshot: JSON) -> [JSON] {
    let objects = snapshot["objects"].array
    let presets = objects.filter { $0["kind"].string == "markPreset" && $0["state"].string == "active" }
      .sorted { $0["payload"]["order"].number < $1["payload"]["order"].number }
    var groups = presets.map { preset -> JSON in
      let payload = preset["payload"]
      return .object([
        "key": .string(FavoriteMark.key(payload)),
        "mark": .object(["icon": payload["icon"], "color": payload["color"]]),
        "name": or(payload["name"], .string("")), "preset": .bool(true), "favorites": .array([]),
      ])
    }
    var unsorted: [JSON] = []
    for favorite in objects where favorite["kind"].string == "favorite" && favorite["state"].string == "active" {
      let mark = or(favorite["payload"]["mark"], defaultMark)
      if let index = groups.firstIndex(where: { sameMark($0["mark"], mark) }) {
        groups[index]["favorites"] = .array(groups[index]["favorites"].array + [favorite])
      } else { unsorted.append(favorite) }
    }
    groups.removeAll { $0["favorites"].array.isEmpty }
    if !unsorted.isEmpty {
      groups.append(.object(["key": .string("unsorted"), "mark": .null, "name": .string("未分类"),
                             "preset": .bool(false), "favorites": .array(unsorted)]))
    }
    return groups
  }

  static func markGroupName(_ group: JSON) -> String {
    if group["preset"] == .bool(false) { return "未分类" }
    let name = group["name"].string
    return name.isEmpty ? (colorNames[group["mark"]["color"].string] ?? "") + (iconNames[group["mark"]["icon"].string] ?? "标记") : name
  }

  static func pickWidgetSize(kind: String, liveW: Double, liveH: Double, previous: String, axis: String) -> String {
    let allowed = BoardDisplay.widgetKinds[kind] ?? ["S"]
    let ratio = liveW / max(1, liveH)
    if axis == "x" {
      if previous == "S", allowed.contains("M"), ratio > 1.65 { return "M" }
      if previous == "M", allowed.contains("S"), ratio < 1.35 { return "S" }
    } else {
      if previous == "M", allowed.contains("L"), ratio < 1.45 { return "L" }
      if previous == "L", allowed.contains("M"), ratio > 1.75 { return "M" }
    }
    return previous
  }

  static func edgeHandles(_ item: JSON) -> [String] {
    let allowed = BoardDisplay.widgetKinds[item["content"]["kind"].string] ?? ["S"]
    let size = BoardDisplay.widgetSize(item)
    var handles: [String] = []
    if allowed.contains("S"), allowed.contains("M"), size != "L" { handles += ["e", "w"] }
    if allowed.contains("L"), size == "M" || size == "L" { handles.append("s") }
    return handles
  }

  static func activityModel(_ snapshot: JSON, _ item: JSON) -> JSON {
    let objects = snapshot["objects"].array
    let target = objects.first { $0.id == item["content"]["activityId"].string && $0["kind"].string == "activity" }
    let day = target.flatMap { target in objects.first { $0.id == target["payload"]["dayId"].string && $0["kind"].string == "day" } }
    let gone = target == nil || target?["state"].string == "deleted" || day == nil || day?["state"].string == "deleted"
    let payload = target?["payload"] ?? .object([
      "title": .string("日程"), "time": .object(["mode": .string("flexible"), "period": .string("")]),
      "place": .null, "buffers": .object([:]), "notes": .string(""),
    ])
    let ordered = day?["state"].string == "active" ? ActivityOrder.ordered(objects, dayID: day!.id) : []
    let position = !gone ? ordered.firstIndex { $0.id == target?.id } : nil
    let label = timeLabel(payload)
    let parts = label.components(separatedBy: "–")
    let start = parts[0]
    let end = parts.count > 1 ? parts[1] : ""
    var legText = ""
    if let position, position > 0, let target {
      let previous = ordered[position - 1]
      if let leg = legRoute(objects, from: previous.id, to: target.id), let minutes = finiteNumber(leg["payload"]["minutes"]) {
        legText = "\(modeNames[leg["payload"]["mode"].string] ?? "路上")约 \(jsText(.number(minutes))) 分钟"
        if let depart = departure(previous: previous, target: target, route: leg) { legText += " · 建议 \(depart) 出发" }
      }
    }
    let hour = BoardWidgetGeometry.hourOf(payload)
    return .object([
      "kind": .string("activity"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(gone),
      "title": payload["title"], "dayLabel": .string(day.map { dayLabel($0, trip: snapshot["trip"]) } ?? ""),
      "dateLabel": .string(day.map { formatMD($0["payload"]["date"].string) } ?? ""),
      "index": position.map { .integer($0 + 1) } ?? .null,
      "time": .object(["text": .string(label.isEmpty ? "时间待定" : label), "start": start.isEmpty ? .null : .string(start),
                         "end": end.isEmpty ? .null : .string("至 " + end), "precise": .bool(payload["time"]["mode"].string == "precise")]),
      "placeName": or(payload["place"]["name"], .string("")), "bufferBefore": payload["buffers"]["before"],
      "legText": .string(legText), "notes": or(payload["notes"], .string("")),
      "hour": hour.map(JSON.number) ?? .null, "sky": BoardWidgetGeometry.sky(hour),
    ])
  }

  static func dayModel(_ snapshot: JSON, _ item: JSON) -> JSON {
    let objects = snapshot["objects"].array
    let target = objects.first { $0.id == item["content"]["dayId"].string && $0["kind"].string == "day" }
    let payload = target?["payload"] ?? .object(["ordinal": .integer(1), "date": .null])
    let acts = target?["state"].string == "active" ? ActivityOrder.ordered(objects, dayID: target!.id) : []
    let date = payload["date"].string
    let rows = acts.enumerated().map { index, activity -> JSON in
      let p = activity["payload"]
      let hour = BoardWidgetGeometry.hourOf(p)
      var legIn: JSON = .null
      if index > 0, let route = legRoute(objects, from: acts[index - 1].id, to: activity.id),
         let minutes = finiteNumber(route["payload"]["minutes"]) {
        legIn = .string("\(modeNames[route["payload"]["mode"].string] ?? "路程")约 \(jsText(.number(minutes))) 分钟")
      }
      return .object(["id": activity["id"], "title": p["title"], "timeText": .string(timeLabel(p)),
                       "placeName": or(p["place"]["name"], .string("")), "hour": hour.map(JSON.number) ?? .null,
                       "sky": BoardWidgetGeometry.sky(hour), "legIn": legIn])
    }
    return .object([
      "kind": .string("day"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(target == nil || target?["state"].string == "deleted"),
      "dateNumber": date.isEmpty ? payload["ordinal"] : .integer(Int(date.suffix(2)) ?? 0),
      "weekday": .string(date.isEmpty ? "未定日期" : weekday(date)),
      "dayLabel": .string(target.map { dayLabel($0, trip: snapshot["trip"]) } ?? ""),
      "count": .integer(acts.count), "items": .array(rows),
    ])
  }

  static func placeModel(_ snapshot: JSON, _ item: JSON) -> JSON {
    let objects = snapshot["objects"].array
    let content = item["content"]
    var place: JSON = .object(["name": .string("地点"), "address": .string(""), "lng": .null, "lat": .null, "category": .string("")])
    var gone = false
    var mark = defaultMark
    if JSRules.truthy(content["favoriteId"]) {
      let favorite = objects.first { $0.id == content["favoriteId"].string && $0["kind"].string == "favorite" }
      gone = favorite == nil || favorite?["state"].string == "deleted"
      if let payload = favorite?["payload"], JSRules.truthy(payload) { place = payload; mark = or(payload["mark"], defaultMark) }
    } else if JSRules.truthy(content["place"]) { place = content["place"] }
    var scheduled: JSON = .null
    if JSRules.truthy(item["linkedActivityId"]),
       let activity = objects.first(where: { $0.id == item["linkedActivityId"].string && $0["kind"].string == "activity" && $0["state"].string == "active" }),
       let day = objects.first(where: { $0.id == activity["payload"]["dayId"].string && $0["kind"].string == "day" && $0["state"].string == "active" }) {
      let undated = day["payload"]["date"].isNull
        && day["payload"]["ordinal"].number == Double(BoardWidgetScheduling.undatedOrdinal)
      let label = undated ? "暂不定日期" : dayLabel(day, trip: snapshot["trip"])
      scheduled = .object(["dayLabel": .string(label)])
    }
    var result: [String: JSON] = [
      "kind": .string("place"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(gone),
      "name": or(place["name"], .string("地点")), "address": or(place["address"], .string("")), "category": or(place["category"], .string("")),
      "mark": mark, "markColorHex": .string(markColor(mark, fallback: "#ffa000")), "markPath": .string(markPath(mark)),
      "scheduled": scheduled, "favoriteId": or(content["favoriteId"], .null),
    ]
    result["lng"] = place.dictionary["lng"]
    result["lat"] = place.dictionary["lat"]
    return .object(result)
  }

  static func placesModel(_ snapshot: JSON, _ item: JSON) -> JSON {
    let mark = or(item["content"]["mark"], defaultMark)
    let group = placeGroups(snapshot).first { $0["preset"].bool && sameMark($0["mark"], mark) }
    let favorites = group?["favorites"].array ?? []
    let color = markColor(mark, fallback: "#b7791f")
    let stops = favorites.enumerated().map { index, favorite -> JSON in
      let p = favorite["payload"]
      var row: [String: JSON] = ["id": favorite["id"], "n": .integer(index + 1), "title": p["name"],
                                 "address": or(p["address"], .string("")), "located": .bool(!p["lng"].isNull && !p["lat"].isNull),
                                 "sky": .object(["c": .string(color)])]
      row["lng"] = p.dictionary["lng"]
      row["lat"] = p.dictionary["lat"]
      return .object(row)
    }
    return .object([
      "size": .string(BoardDisplay.widgetSize(item)), "title": .string(markGroupName(group ?? .object(["mark": mark]))),
      "mark": mark, "markColorHex": .string(color), "markPath": .string(markPath(mark)), "stops": .array(stops),
      "located": .integer(stops.filter { $0["located"].bool }.count), "gone": .bool(favorites.isEmpty),
    ])
  }

  static func routeModel(_ snapshot: JSON, _ item: JSON) -> JSON {
    let objects = snapshot["objects"].array
    let day = objects.first { $0.id == item["content"]["dayId"].string && $0["kind"].string == "day" }
    let acts = day?["state"].string == "active" ? ActivityOrder.ordered(objects, dayID: day!.id) : []
    let legs = zip(acts, acts.dropFirst()).map { from, to -> JSON in
      let route = legRoute(objects, from: from.id, to: to.id)
      return .object([
        "fromId": from["id"], "toId": to["id"], "mode": or(route?["payload"]["mode"] ?? .null, .string("walking")),
        "minutes": route?["payload"]["minutes"] ?? .null, "distance": route?["payload"]["distance"] ?? .null,
        "path": or(route?["payload"]["path"] ?? .null, .array([])), "hasRoute": .bool(route != nil),
      ])
    }
    let stops = acts.enumerated().map { index, activity -> JSON in
      let p = activity["payload"]
      let hour = BoardWidgetGeometry.hourOf(p)
      return .object([
        "n": .integer(index + 1), "id": activity["id"], "title": p["title"], "timeText": .string(timeLabel(p)),
        "located": .bool(!p["place"]["lng"].isNull && !p["place"]["lat"].isNull),
        "lng": p["place"]["lng"], "lat": p["place"]["lat"], "hour": hour.map(JSON.number) ?? .null,
        "sky": BoardWidgetGeometry.sky(hour),
      ])
    }
    let known = legs.filter { !$0["minutes"].isNull }
    let distance: JSON = !legs.isEmpty && legs.allSatisfy { !$0["distance"].isNull }
      ? .number(legs.reduce(0) { $0 + $1["distance"].number }) : .null
    return .object([
      "kind": .string("route"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(day == nil || day?["state"].string == "deleted"),
      "dayLabel": .string(day.map { dayLabel($0, trip: snapshot["trip"]) } ?? ""),
      "dateLabel": .string(day.map { formatMD($0["payload"]["date"].string) } ?? ""), "stops": .array(stops), "legs": .array(legs),
      "minutes": .number(known.reduce(0) { $0 + $1["minutes"].number }), "missing": .integer(legs.count - known.count), "distance": distance,
    ])
  }
}
