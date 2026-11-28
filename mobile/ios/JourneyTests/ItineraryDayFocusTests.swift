import XCTest

@testable import Journey

final class ItineraryDayFocusTests: XCTestCase {
  private let april5: JSON = .object([
    "id": .string("apr5"), "payload": .object(["date": .string("2026-04-05")]),
  ])
  private let april6: JSON = .object([
    "id": .string("apr6"), "payload": .object(["date": .string("2026-04-06")]),
  ])

  func testTodayAndClockUseTheDestinationAcrossMidnight() {
    let instant = ISO8601DateFormatter().date(from: "2026-04-06T04:05:00Z")!
    let evening = activity("evening", start: "20:30", end: "21:05")
    let la = ItineraryDayFocus(
      days: [april5, april6], current: april5, activities: [evening],
      timezone: "America/Los_Angeles", now: instant)
    XCTAssertEqual(la.today?.id, "apr5")
    XCTAssertEqual(la.nextActivity?.id, "evening")

    let shanghai = ItineraryDayFocus(
      days: [april5, april6], current: april5, activities: [evening],
      timezone: "Asia/Shanghai", now: instant)
    XCTAssertEqual(shanghai.today?.id, "apr6")
    XCTAssertNil(shanghai.nextActivity)
  }

  func testNextSkipsFlexibleAndEndedActivitiesInDisplayOrder() {
    let instant = ISO8601DateFormatter().date(from: "2026-04-06T04:05:59Z")!
    let activities = [
      activity("flexible", mode: "flexible", start: "23:00"),
      activity("ended", start: "11:00", end: "12:04"),
      activity("boundary", start: "11:30", end: "12:05"),
      activity("later", start: "13:00"),
    ]
    let focus = ItineraryDayFocus(
      days: [april6], current: april6, activities: activities, timezone: "Asia/Shanghai", now: instant)
    XCTAssertEqual(focus.nextActivity?.id, "boundary")

    let afterBoundary = ItineraryDayFocus(
      days: [april6], current: april6, activities: activities,
      timezone: "Asia/Shanghai", now: instant.addingTimeInterval(1))
    XCTAssertEqual(afterBoundary.nextActivity?.id, "later")
  }

  func testOvernightEndAndNoEndTimeFollowTheWebRules() {
    let instant = ISO8601DateFormatter().date(from: "2026-04-06T15:45:00Z")!
    let focus = ItineraryDayFocus(
      days: [april6], current: april6,
      activities: [activity("start-only", start: "23:44"), activity("overnight", start: "23:30", end: "01:00", offset: 1)],
      timezone: "Asia/Shanghai", now: instant)
    XCTAssertEqual(focus.nextActivity?.id, "overnight")

    let noPlanToday = ItineraryDayFocus(
      days: [april5], current: april5, activities: [], timezone: "Asia/Shanghai", now: instant)
    XCTAssertNil(noPlanToday.today)
    XCTAssertNil(noPlanToday.nextActivity)
  }

  private func activity(
    _ id: String, mode: String = "precise", start: String, end: String? = nil, offset: Int = 0
  ) -> JSON {
    .object([
      "id": .string(id), "payload": .object(["time": .object([
        "mode": .string(mode), "start": .string(start), "end": .text(end), "endDayOffset": .integer(offset),
      ])]),
    ])
  }
}
