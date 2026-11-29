import Foundation

struct MapFilter: Equatable {
  enum Layer: String, CaseIterable {
    case all = "全部"
    case itinerary = "行程"
    case favorites = "收藏"
  }

  enum Category: String, CaseIterable {
    case all = "全部"
    case food = "餐饮"
    case sight = "景点"
    case lodging = "住宿"
    case transport = "交通"
    case other = "其他"

    static func of(_ place: JSON) -> Self {
      let value = place["category"].string
      if value.range(of: "餐|食|咖啡|茶", options: .regularExpression) != nil { return .food }
      if value.range(of: "住宿|酒店", options: .regularExpression) != nil { return .lodging }
      if value.range(of: "景|公园|博物|文化", options: .regularExpression) != nil { return .sight }
      if value.range(of: "交通|机场|车站", options: .regularExpression) != nil { return .transport }
      return .other
    }
  }

  enum Arrangement: String, CaseIterable {
    case all = "全部"
    case arranged = "已安排"
    case unarranged = "未安排"
  }

  var layer: Layer = .all
  var category: Category = .all
  var arrangement: Arrangement = .all
  var mark: String?

  var isActive: Bool { self != MapFilter() }
}

struct MapLegendEntry: Identifiable {
  let id: String
  let preset: JSON
  let count: Int
}

struct MapFilterResult {
  struct Activity {
    let object: JSON
    let order: Int
    var place: JSON { object["payload"]["place"] }
  }

  let favorites: [JSON]
  let presets: [JSON]
  let legend: [MapLegendEntry]
  let mark: String?
  let visibleFavorites: [JSON]
  let activities: [Activity]
  let favoritePins: [JSON]
  let routes: [JSON]
  let fitPlaces: [JSON]
  private let arrangedPlaces: Set<JSON>

  init(filter: MapFilter, objects: [JSON], days: [JSON]) {
    let active = objects.filter { $0["state"].string == "active" }
    let favorites = active.filter { $0["kind"].string == "favorite" }
    let presets = active.filter { $0["kind"].string == "markPreset" }
      .sorted { $0["payload"]["order"].number < $1["payload"]["order"].number }
    let counts = favorites.reduce(into: [String: Int]()) { counts, favorite in
      let mark = favorite["payload"]["mark"]
      if !mark.isNull { counts[FavoriteMark.key(mark), default: 0] += 1 }
    }
    let mark = filter.mark.flatMap { key in
      presets.contains { FavoriteMark.key($0["payload"]) == key } ? key : nil
    }
    self.favorites = favorites
    self.presets = presets
    self.mark = mark
    self.legend = presets.compactMap { preset in
      let key = FavoriteMark.key(preset["payload"])
      return counts[key].map { MapLegendEntry(id: key, preset: preset, count: $0) }
    }

    let activeDayIDs = Set(active.filter { $0["kind"].string == "day" }.map(\.id))
    let arrangedPlaces = Set(active.compactMap { object -> JSON? in
      guard object["kind"].string == "activity",
        activeDayIDs.contains(object["payload"]["dayId"].string)
      else { return nil }
      let place = object["payload"]["place"]
      return place.isNull ? nil : Self.placeKey(place)
    })
    self.arrangedPlaces = arrangedPlaces
    let visibleFavorites = favorites.filter { favorite in
      let place = favorite["payload"]
      let explicitMark = place["mark"]
      return (mark == nil || (!explicitMark.isNull && FavoriteMark.key(explicitMark) == mark))
        && (filter.category == .all || MapFilter.Category.of(place) == filter.category)
        && (filter.arrangement == .all
          || arrangedPlaces.contains(Self.placeKey(place)) == (filter.arrangement == .arranged))
    }
    self.visibleFavorites = visibleFavorites

    let orderedDays = days.map { ActivityOrder.ordered(objects, dayID: $0.id) }
    self.fitPlaces = (orderedDays.flatMap { $0.map { $0["payload"]["place"] } }
      + favorites.map { $0["payload"] }).filter(Self.isLocated)
    let activities: [Activity] =
      filter.layer == .favorites || filter.arrangement == .unarranged
      ? []
      : orderedDays.flatMap { day in
        day.enumerated().compactMap { index, object in
          let activity = Activity(object: object, order: index + 1)
          return filter.category == .all || MapFilter.Category.of(activity.place) == filter.category
            ? activity : nil
        }
      }
    self.activities = activities
    let activityPlaces = Set(activities.map { Self.placeKey($0.place) })
    self.favoritePins = filter.layer == .itinerary ? [] : visibleFavorites.filter {
      Self.isLocated($0["payload"]) && !activityPlaces.contains(Self.placeKey($0["payload"]))
    }

    let locatedActivityIDs = Set(activities.filter { Self.isLocated($0.place) }.map { $0.object.id })
    let firstRoutes = Dictionary(active.lazy.filter { $0["kind"].string == "route" }.map { route in
      let payload = route["payload"]
      return (RouteEndpoints(from: payload["fromId"].string, to: payload["toId"].string), route)
    }, uniquingKeysWith: { first, _ in first })
    self.routes = orderedDays.flatMap { day in
      zip(day, day.dropFirst()).compactMap { from, to in
        guard locatedActivityIDs.contains(from.id), locatedActivityIDs.contains(to.id),
          let route = firstRoutes[RouteEndpoints(from: from.id, to: to.id)],
          route["payload"]["path"].array.count > 1,
          RouteSignature.isCurrent(route, objects: objects)
        else { return nil }
        return route
      }
    }
  }

  func isArranged(_ place: JSON) -> Bool { arrangedPlaces.contains(Self.placeKey(place)) }

  static func isLocated(_ place: JSON) -> Bool {
    guard case .number(let lng) = place["lng"], case .number(let lat) = place["lat"] else {
      return false
    }
    return lng.isFinite && lat.isFinite
  }

  static func placeKey(_ place: JSON) -> JSON {
    let providerID = place["providerPlaceId"].string
    return providerID.isEmpty
      ? .array([place["name"], place["address"], place["lng"], place["lat"]])
      : .string("amap:\(providerID)")
  }

  private struct RouteEndpoints: Hashable {
    let from: String
    let to: String
  }
}
