import CoreGraphics
import Testing

@testable import Journey

struct BoardWidgetActionTests {
  @Test func scheduleCopiesThePlaceDetailsAndKeepsTheExistingActivitySchema() {
    let source: JSON = .object([
      "id": .string("cafe"), "kind": .string("favorite"),
      "payload": .object([
        "name": .string("午餐"), "address": .string("南京路"),
        "lng": .number(118.799), "lat": .number(32.048), "provider": .string("amap"),
        "providerPlaceId": .string("a-1"), "category": .string("餐饮"),
        "sourceUrl": .string("https://example.com/cafe"), "fetchedAt": .number(1760000000000),
        "coordSystem": .string("GCJ-02"), "mark": .object(["icon": .string("star"), "color": .string("amber")]),
      ]),
    ])
    let choice = BoardWidgetChoice("添加地点", kind: "place", size: "S", sourceKey: "favoriteId", source: .string(source.id))
    let patch = BoardWidgetScheduling.activityPatch(choice.item, objects: [source], dayID: "day-2")
    #expect(patch["title"].string == "午餐")
    #expect(patch["dayId"].string == "day-2")
    #expect(patch["place"]["providerPlaceId"].string == "a-1")
    #expect(patch["place"]["lng"].number == 118.799)
    #expect(patch["place"]["sourceUrl"].string == "https://example.com/cafe")
    #expect(patch["place"].dictionary["mark"] == nil)
    #expect(BoardWidgetScheduling.canSchedule(choice.item))
    var linked = choice.item
    linked["linkedActivityId"] = .string("activity")
    #expect(BoardWidgetScheduling.canSchedule(linked) == false)
  }

  @Test func aPlaceScheduledWithoutADateDisplaysTheUndatedLabel() {
    let choice = BoardWidgetChoice("添加地点", kind: "place", size: "S")
    var item = choice.item
    item["linkedActivityId"] = .string("activity")
    let activity: JSON = .object([
      "id": .string("activity"), "kind": .string("activity"), "state": .string("active"),
      "payload": .object(["dayId": .string("day")]),
    ])
    let day: JSON = .object([
      "id": .string("day"), "kind": .string("day"), "state": .string("active"),
      "payload": .object(["ordinal": .integer(BoardWidgetScheduling.undatedOrdinal), "date": .null]),
    ])
    let snapshot: JSON = .object(["objects": .array([activity, day])])
    #expect(BoardWidgetRules.model(snapshot, item)["scheduled"]["dayLabel"].string == "暂不定日期")
  }

  @Test func widgetOpensTheSourceTabAndTheCorrectTarget() {
    let choices: [(String, String, BoardWidgetDestination?)] = [
      ("activity", "activityId", .activity("source")),
      ("day", "dayId", .day("source")), ("route", "dayId", .day("source")),
      ("place", "favoriteId", .map(favoriteID: "source")), ("places", "mark", .map(favoriteID: nil)),
      ("expense", "", .ledger), ("countdown", "", nil), ("clock", "", nil),
    ]
    for (kind, key, result) in choices {
      let choice = BoardWidgetChoice(kind, kind: kind, size: "S", sourceKey: key, source: .string("source"))
      #expect(BoardWidgetDestination(choice.item) == result)
    }
  }

  @Test func switchingAWidgetKeepsItsScaleAndOppositeEdge() {
    let choice = BoardWidgetChoice("这一天", kind: "day", size: "S")
    var item = choice.item
    let start = BoardEditFrame(x: 50, y: 20, w: 210, h: 210)
    item["frame"] = start.json
    let draft = BoardWidgetResize.drag(item, frame: start, point: CGPoint(x: -150, y: 125), edge: "w", previous: nil)
    #expect(draft.size == "M")
    #expect(draft.frame.w == 440)
    #expect(draft.frame.h == 210)
    #expect(draft.frame.x + draft.frame.w == start.x + start.w)
    let patch = BoardObjectTransform.patch(item, frame: draft.frame, rotation: false, fixedTextWidth: false, widgetSize: draft.size)
    #expect(patch["frame"]["w"].number == 440)
    #expect(patch["style"]["size"].string == "M")
  }
}
