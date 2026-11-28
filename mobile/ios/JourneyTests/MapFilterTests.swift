import XCTest

@testable import Journey

final class MapFilterTests: XCTestCase {
  func testLayerCategoryArrangementAndMarkCombineLikeWeb() throws {
    let day = object("day", "day")
    let closed = object("closed", "day", state: "deleted")
    let cafe = place("咖啡馆", "咖啡;酒店", providerID: "poi-cafe")
    let museum = place("博物院", "博物")
    let later = place("午餐", "餐饮")
    let tour = activity("tour", day: day.id, order: 1, place: cafe)
    let visit = activity("visit", day: day.id, order: 2, place: museum)
    let lunch = activity("lunch", day: day.id, order: 3, place: later)
    let savedCafe = favorite("saved-cafe", place("改过名字", "咖啡", providerID: "poi-cafe"), mark: red)
    let savedMuseum = favorite("saved-museum", museum, mark: red)
    let unscheduled = favorite("saved-restaurant", place("晚餐", "餐饮"), mark: red)
    let unscheduledBlue = favorite("saved-tea", place("喝茶", "茶"), mark: blue)
    let deletedDayFavorite = favorite("deleted-day-park", place("公园", "公园"), mark: red)
    let route = try connection("route", tour, visit)
    let nextRoute = try connection("next-route", visit, lunch)
    let hop = try connection("nonadjacent", tour, lunch)
    var outdated = try connection("outdated", tour, visit)
    outdated["payload"]["inputSignature"] = .string("stale")
    let objects = [
      day, closed, tour, visit, lunch, savedCafe, savedMuseum, unscheduled, unscheduledBlue,
      deletedDayFavorite, activity("park", day: closed.id, order: 1, place: deletedDayFavorite["payload"]),
      preset("red", red), preset("blue", blue), route, nextRoute, hop, outdated,
    ]
    func result(_ filter: MapFilter) -> MapFilterResult {
      MapFilterResult(filter: filter, objects: objects, days: [day])
    }

    let all = result(MapFilter())
    XCTAssertEqual(all.activities.map(\.object.id), [tour.id, visit.id, lunch.id])
    XCTAssertEqual(all.favoritePins.map(\.id), [unscheduled.id, unscheduledBlue.id, deletedDayFavorite.id])
    XCTAssertEqual(all.routes.map(\.id), [route.id, nextRoute.id])
    XCTAssertFalse(all.isArranged(deletedDayFavorite["payload"]))

    let filtered = result(MapFilter(category: .food, arrangement: .arranged, mark: "triangle:coral"))
    XCTAssertEqual(filtered.activities.map(\.object.id), [tour.id, lunch.id])
    XCTAssertEqual(filtered.activities.map(\.order), [1, 3])
    XCTAssertEqual(filtered.visibleFavorites.map(\.id), [savedCafe.id])
    XCTAssertTrue(filtered.favoritePins.isEmpty)
    XCTAssertTrue(filtered.routes.isEmpty)

    let favoritesOnly = result(MapFilter(layer: .favorites, category: .food, arrangement: .arranged, mark: "triangle:coral"))
    XCTAssertEqual(favoritesOnly.favoritePins.map(\.id), [savedCafe.id])
    XCTAssertTrue(favoritesOnly.activities.isEmpty)
    XCTAssertTrue(favoritesOnly.routes.isEmpty)

    let unarranged = result(MapFilter(category: .food, arrangement: .unarranged, mark: "triangle:coral"))
    XCTAssertEqual(unarranged.favoritePins.map(\.id), [unscheduled.id])
    XCTAssertTrue(unarranged.activities.isEmpty)
    XCTAssertTrue(unarranged.routes.isEmpty)

    let itineraryOnly = result(MapFilter(layer: .itinerary, mark: "square:blue"))
    XCTAssertEqual(itineraryOnly.activities.map(\.object.id), [tour.id, visit.id, lunch.id])
    XCTAssertTrue(itineraryOnly.favoritePins.isEmpty)
    XCTAssertEqual(itineraryOnly.routes.map(\.id), [route.id, nextRoute.id])
  }

  func testUsesFirstActiveRouteBeforeCheckingSignature() throws {
    let day = object("day", "day")
    let from = activity("from", day: day.id, order: 1, place: place("出发", "交通"))
    let to = activity("to", day: day.id, order: 2, place: place("到达", "景点"))
    let first = try connection("first", from, to)
    let second = try connection("second", from, to)
    var stale = first
    stale["payload"]["inputSignature"] = .string("stale")
    var deleted = first
    deleted["state"] = .string("deleted")

    func routes(_ routes: [JSON]) -> [String] {
      MapFilterResult(filter: MapFilter(), objects: [day, from, to] + routes, days: [day])
        .routes.map(\.id)
    }
    XCTAssertEqual(routes([first, second]), ["first"])
    XCTAssertTrue(routes([stale, second]).isEmpty)
    XCTAssertEqual(routes([deleted, second]), ["second"])
  }

  func testLegendUsesActiveExplicitMarksAndGlobalCounts() {
    let spot = place("同名地点", "交通")
    let star = JSON.object(["icon": .string("star"), "color": .string("amber")])
    var unlocated = place("没有坐标", "住宿")
    unlocated["lng"] = .null
    let objects = [
      preset("red", red, order: 30), preset("blue", blue, order: 10),
      preset("star", star, order: 20),
      preset("unused", .object(["icon": .string("heart"), "color": .string("rose")]), order: 0),
      preset("expired", .object(["icon": .string("flag"), "color": .string("purple")]), state: "deleted"),
      favorite("red-one", spot, mark: red), favorite("red-two", unlocated, mark: red),
      favorite("blue-one", spot, mark: blue), favorite("red-deleted", spot, mark: red, state: "deleted"),
      favorite("star-one", spot, mark: star), favorite("unset", spot, mark: .null),
    ]
    let result = MapFilterResult(
      filter: MapFilter(layer: .favorites, category: .lodging, mark: "triangle:coral"),
      objects: objects, days: [])
    XCTAssertEqual(result.legend.map(\.id), ["square:blue", "star:amber", "triangle:coral"])
    XCTAssertEqual(result.legend.map(\.count), [1, 1, 2])
    XCTAssertEqual(result.visibleFavorites.map(\.id), ["red-two"])
    XCTAssertTrue(result.favoritePins.isEmpty)

    let expired = MapFilterResult(filter: MapFilter(mark: "flag:purple"), objects: objects, days: [])
    XCTAssertNil(expired.mark)
    XCTAssertEqual(expired.visibleFavorites.map(\.id), ["red-one", "red-two", "blue-one", "star-one", "unset"])
    let unused = MapFilterResult(filter: MapFilter(mark: "heart:rose"), objects: objects, days: [])
    XCTAssertEqual(unused.mark, "heart:rose")
    XCTAssertTrue(unused.visibleFavorites.isEmpty)
  }

  func testArrangedPlaceUsesWebIdentityAndAllActiveDays() {
    let inRange = object("regular", "day")
    let outOfRange = object("outside", "day")
    let arrangedManual = place("东门", "景点")
    var otherAddress = arrangedManual
    otherAddress["address"] = .string("另一条街")
    let objects = [
      inRange, outOfRange, activity("outside-activity", day: outOfRange.id, order: 1, place: arrangedManual),
      favorite("original", arrangedManual, mark: .null),
      favorite("other-address", otherAddress, mark: .null),
    ]
    let result = MapFilterResult(
      filter: MapFilter(arrangement: .arranged), objects: objects, days: [inRange])
    XCTAssertTrue(result.activities.isEmpty)
    XCTAssertEqual(result.favoritePins.map(\.id), ["original"])
    XCTAssertFalse(result.isArranged(otherAddress))
  }

  func testCategoryUsesWebTermsAndPriority() {
    for (category, expected) in [
      ("茶馆;酒店", MapFilter.Category.food), ("住宿;风景区", .lodging),
      ("文化场馆;车站", .sight), ("机场", .transport), ("会展中心", .other), ("", .other),
    ] {
      XCTAssertEqual(MapFilter.Category.of(place("地点", category)), expected)
    }
  }

  private let red: JSON = .object(["icon": .string("triangle"), "color": .string("coral")])
  private let blue: JSON = .object(["icon": .string("square"), "color": .string("blue")])

  private func object(_ id: String, _ kind: String, _ payload: JSON = .object([:]), state: String = "active") -> JSON {
    .object(["id": .string(id), "kind": .string(kind), "state": .string(state), "payload": payload])
  }

  private func activity(_ id: String, day: String, order: Int, place: JSON) -> JSON {
    object(id, "activity", .object(["dayId": .string(day), "order": .integer(order), "place": place]))
  }

  private func favorite(_ id: String, _ place: JSON, mark: JSON, state: String = "active") -> JSON {
    var payload = place
    payload["mark"] = mark
    return object(id, "favorite", payload, state: state)
  }

  private func preset(_ id: String, _ mark: JSON, order: Int = 0, state: String = "active") -> JSON {
    var payload = mark
    payload["name"] = .string(id)
    payload["order"] = .integer(order)
    return object(id, "markPreset", payload, state: state)
  }

  private func place(_ name: String, _ category: String, providerID: String? = nil) -> JSON {
    .object(["name": .string(name), "address": .string("南京"), "category": .string(category),
      "providerPlaceId": .text(providerID), "lng": .number(118.8), "lat": .number(32.05)])
  }

  private func connection(_ id: String, _ from: JSON, _ to: JSON) throws -> JSON {
    object(id, "route", .object([
      "fromId": .string(from.id), "toId": .string(to.id), "mode": .string("walking"),
      "path": .array([.array([.number(118.8), .number(32.05)]), .array([.number(118.82), .number(32.07)])]),
      "inputSignature": .string(try RouteSignature.signature(from: from, to: to, mode: "walking")),
    ]))
  }
}
