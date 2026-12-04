import Foundation

extension BoardWidgetRules {
  static func countdownModel(_ snapshot: JSON, _ item: JSON, now: Date) -> JSON {
    let trip = snapshot["trip"]
    let timezone = or(trip["timezone"], .string("Asia/Shanghai")).string
    let today = TripCreationDate.string(now, timezone: TimeZone(identifier: timezone)!)
    let start = trip["startDate"].string
    let dayCount = or(trip["dayCount"], .integer(1)).number
    let days = visibleDays(snapshot)
    var label = "距出发"
    var number: JSON = .integer(0)
    var unit = "天"
    var progress = 0.0
    var sub = ""
    if start.isEmpty {
      label = "出发日期"
      number = .string("—")
      unit = ""
      sub = "还没定出发日期"
    } else {
      let diff = floor(JourneyDate.date(start).timeIntervalSince(JourneyDate.date(today)) / 86400 + 0.5)
      if diff > 0 { number = .number(diff) }
      else if diff > -dayCount {
        label = "旅途中"
        number = .number(1 - diff)
        unit = "/ \(jsText(.number(dayCount))) 天"
        progress = 1 - diff
      } else {
        label = "已结束"
        number = .number(-diff - dayCount + 1)
        unit = "天前"
        progress = dayCount
      }
    }
    let firstDate = days.first?["payload"]["date"].string ?? ""
    let lastDate = days.last?["payload"]["date"].string ?? ""
    let activityCount = snapshot["objects"].array.filter { $0["kind"].string == "activity" && $0["state"].string == "active" }.count
    return .object([
      "kind": .string("countdown"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(false),
      "label": .string(label), "number": number, "unit": .string(unit), "progress": .number(progress),
      "destination": or(trip["destination"], .string("旅程")),
      "startDateLabel": .string(firstDate.isEmpty ? "未定日期" : formatMD(firstDate)), "startWd": .string(firstDate.isEmpty ? "" : weekday(firstDate)),
      "endMd": .string(formatMD(lastDate)), "endWd": .string(lastDate.isEmpty ? "" : weekday(lastDate)), "totalDays": .number(dayCount),
      "activityCount": .integer(activityCount),
      "days": .array(days.map { .object(["id": $0["id"], "ordinal": $0["payload"]["ordinal"], "date": $0["payload"]["date"]]) }),
      "sub": .string(sub),
    ])
  }

  static func clockModel(_ snapshot: JSON, _ item: JSON, now: Date, deviceTimeZone: String) -> JSON {
    let trip = snapshot["trip"]
    let timezone = or(trip["timezone"], .string("Asia/Shanghai")).string
    let zone = TimeZone(identifier: timezone)!
    let deviceZone = TimeZone(identifier: deviceTimeZone)!
    let parts = TripCreationDate.calendar(timezone: zone).dateComponents([.hour, .minute, .second], from: now)
    let hours = parts.hour ?? 0
    let minutes = parts.minute ?? 0
    let seconds = parts.second ?? 0
    let difference = floor(Double(zone.secondsFromGMT(for: now) - deviceZone.secondsFromGMT(for: now)) / 3600 + 0.5)
    let diff: String
    if difference > 0 { diff = "比你这里快 \(jsText(.number(difference))) 小时" }
    else if difference < 0 { diff = "比你这里慢 \(jsText(.number(abs(difference)))) 小时" }
    else { diff = "与你这里同一时区" }
    return .object([
      "kind": .string("clock"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(false),
      "destination": or(trip["destination"], .string("当地")), "hours": .integer(hours), "minutes": .integer(minutes), "seconds": .integer(seconds),
      "timeStr": .string(String(format: "%02d:%02d", hours, minutes)), "diffStr": .string(diff), "timezone": .string(timezone),
    ])
  }

  static func expenseModel(_ snapshot: JSON, _ item: JSON, now: Date) -> JSON {
    let trip = snapshot["trip"]
    let objects = snapshot["objects"].array
    let currency = or(trip["currency"], .string("CNY")).string
    let expenses = objects.filter { $0["kind"].string == "expense" && $0["state"].string == "active" }
    let paid = expenses.filter { $0["payload"]["payment"]["status"].string == "paid" }
    let main = paid.filter { $0["payload"]["payment"]["currency"].string == currency }
    let total = main.reduce(0.0) { $0 + $1["payload"]["payment"]["amountMinor"].number }
    let memberCount = max(1, snapshot["members"].array.count)
    let per: JSON = memberCount > 1 ? .number(floor(total / Double(memberCount) + 0.5)) : .null
    let estimated = expenses.filter { $0["payload"]["payment"]["status"].string == "estimated" && $0["payload"]["payment"]["currency"].string == currency }
      .reduce(0.0) { $0 + $1["payload"]["payment"]["amountMinor"].number }
    var others: [String: JSON] = [:]
    for expense in paid {
      let payment = expense["payload"]["payment"]
      let other = payment["currency"].string
      if !other.isEmpty && other != currency { others[other] = .number((others[other]?.number ?? 0) + payment["amountMinor"].number) }
    }
    let days = visibleDays(snapshot)
    let perDay = days.map { day in
      main.filter { ExpensePresentation.date($0, objects: objects) == day["payload"]["date"].string }
        .reduce(0.0) { $0 + $1["payload"]["payment"]["amountMinor"].number }
    }
    let timezone = or(trip["timezone"], .string("Asia/Shanghai")).string
    let today = TripCreationDate.string(now, timezone: TimeZone(identifier: timezone)!)
    let todayIndex = days.firstIndex { $0["payload"]["date"].string == today }
    let maxValue = max(0, perDay.max() ?? 0)
    let highlighted = todayIndex ?? perDay.firstIndex(of: maxValue) ?? -1
    let firstDate = days.first?["payload"]["date"].string ?? ""
    let lastDate = days.last?["payload"]["date"].string ?? ""
    let top = main.sorted { $0["payload"]["payment"]["amountMinor"].number > $1["payload"]["payment"]["amountMinor"].number }
      .prefix(4).map { expense -> JSON in
        let date = ExpensePresentation.date(expense, objects: objects)
        var dayText = "未记日期"
        if let day = days.first(where: { $0["payload"]["date"].string == date }) { dayText = "第 \(jsText(day["payload"]["ordinal"])) 天" }
        else if !date.isEmpty && !firstDate.isEmpty && date < firstDate { dayText = "行前" }
        else if !date.isEmpty && !lastDate.isEmpty && date > lastDate { dayText = "行后" }
        let amount = expense["payload"]["payment"]["amountMinor"]
        return .object(["title": .string(ExpensePresentation.title(expense, objects: objects)), "dayText": .string(dayText),
                         "amount": amount, "formatted": .string(money(amount.number, currency: currency))])
      }
    return .object([
      "kind": .string("expense"), "size": .string(BoardDisplay.widgetSize(item)), "gone": .bool(false), "cur": .string(currency),
      "total": .number(total), "formattedTotal": .string(money(total, currency: currency)), "count": .integer(paid.count),
      "per": per, "formattedPer": per == .null ? .null : .string(money(per.number, currency: currency)),
      "est": .number(estimated), "formattedEst": estimated == 0 ? .null : .string(money(estimated, currency: currency)),
      "others": .object(others), "perDay": .array(perDay.map(JSON.number)), "hi": .integer(highlighted),
      "max": .number(maxValue), "top": .array(top),
    ])
  }

  static func money(_ minor: Double, currency: String) -> String {
    let formatter = NumberFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.numberStyle = .currency
    formatter.currencyCode = currency
    return formatter.string(from: NSNumber(value: minor / Money.factor(currency)))!
  }
}
