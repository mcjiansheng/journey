import Foundation
import Testing

@testable import Journey

struct BoardWidgetRulesTests {
  @Test func everySharedWidgetCaseUsesItsNativeImplementation() throws {
    let file = try Fixtures.load("board-widgets")
    let cases = file["cases"].array
    #expect(cases.count == 217)
    var executed: [String: Int] = [:]
    for (index, example) in cases.enumerated() {
      let name = example["fn"].string
      let args = example["args"].array.map { argument -> JSON in
        if case .string(let key) = argument, key.hasPrefix("$") { return file[String(key.dropFirst())] }
        return argument
      }
      let actual: JSON
      switch name {
      case "widgetSize": actual = .string(BoardDisplay.widgetSize(args[0]))
      case "widgetScale": actual = .number(Double(BoardEditGeometry.widgetScale(args[0])))
      case "widgetEdgeHandles": actual = .array(BoardWidgetRules.edgeHandles(args[0]).map(JSON.string))
      case "widgetDeps": actual = BoardWidgetRules.dependencies(args[0], args[1])
      case "widgetModel":
        let options = args[2]
        actual = BoardWidgetRules.model(args[0], args[1], now: Date(timeIntervalSince1970: options["now"].number / 1000),
                                        deviceTimeZone: options["deviceTimeZone"].string)
      case "placeGroups": actual = .array(BoardWidgetRules.placeGroups(args[0]))
      case "markGroupName": actual = .string(BoardWidgetRules.markGroupName(args[0]))
      case "pickWidgetSize":
        actual = .string(BoardWidgetRules.pickWidgetSize(kind: args[0].string, liveW: args[1].number,
                                                        liveH: args[2].number, previous: args[3].string, axis: args[4].string))
      default:
        Issue.record("No native implementation for widget fixture \(index): \(name)")
        continue
      }
      executed[name, default: 0] += 1
      #expect(Fixtures.same(example["result"], actual), "fixture \(index) \(name), expected \(example["result"]), actual \(actual)")
    }
    #expect(executed == ["widgetSize": 30, "widgetScale": 30, "widgetEdgeHandles": 30, "widgetDeps": 30,
                         "widgetModel": 88, "placeGroups": 2, "markGroupName": 2, "pickWidgetSize": 5])
  }

  @Test func sizeChangesRespectTheHysteresisBoundariesAndAllowedForms() {
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 165, liveH: 100, previous: "S", axis: "x") == "S")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 166, liveH: 100, previous: "S", axis: "x") == "M")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 135, liveH: 100, previous: "M", axis: "x") == "M")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 134, liveH: 100, previous: "M", axis: "x") == "S")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "route", liveW: 100, liveH: 100, previous: "M", axis: "x") == "M")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "activity", liveW: 100, liveH: 100, previous: "M", axis: "y") == "M")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 145, liveH: 100, previous: "M", axis: "y") == "M")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 144, liveH: 100, previous: "M", axis: "y") == "L")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 175, liveH: 100, previous: "L", axis: "y") == "L")
    #expect(BoardWidgetRules.pickWidgetSize(kind: "day", liveW: 176, liveH: 100, previous: "L", axis: "y") == "M")
  }

  @Test func routeMatchingChecksBothEndpointsAndPrefersAnActiveRoute() throws {
    let file = try Fixtures.load("board-widgets")
    var snapshot = file["snapshot"]
    var routes = snapshot["objects"].array
    var preferred = try #require(routes.first { $0.id == "route-1" })
    preferred["id"] = .string("new-route")
    preferred["payload"]["minutes"] = .number(7)
    routes = routes.map { route in
      guard route.id == "route-1" else { return route }
      var old = route
      old["state"] = .string("wishDelete")
      return old
    }
    routes.append(preferred)
    snapshot["objects"] = .array(routes)
    let model = BoardWidgetRules.model(snapshot, widget("route", target: "dayId", id: "day-1"))
    #expect(model["legs"].array[0]["hasRoute"] == .bool(false))
    #expect(model["legs"].array[1]["minutes"] == .number(7))
    #expect(model["minutes"] == .number(7))
  }

  @Test func clockUsesDestinationTimeAndJavaScriptRoundingForHalfHourDifferences() {
    let now = Date(timeIntervalSince1970: 1_796_095_800)
    let snapshot: JSON = .object(["trip": .object(["timezone": .string("Asia/Kolkata"), "destination": .string("德里")])])
    let result = BoardWidgetRules.model(snapshot, widget("clock"), now: now, deviceTimeZone: "Asia/Shanghai")
    #expect(result["timeStr"] == .string("09:00"))
    #expect(result["diffStr"] == .string("比你这里慢 2 小时"))
    #expect(result["timezone"] == .string("Asia/Kolkata"))
  }

  private func widget(_ kind: String, target: String? = nil, id: String = "") -> JSON {
    var content: JSON = .object(["type": .string("widget"), "kind": .string(kind)])
    if let target { content[target] = .string(id) }
    return .object(["content": content, "style": .object(["size": .string("M")])])
  }
}
