import Foundation
import SwiftUI

struct ItineraryDayFocus {
  var today: JSON?
  var nextActivity: JSON?

  init(days: [JSON], current: JSON?, activities: [JSON], timezone: String, now: Date) {
    guard let zone = TimeZone(identifier: timezone) else { return }
    let parts = TripCreationDate.calendar(timezone: zone)
      .dateComponents([.year, .month, .day, .hour, .minute], from: now)
    let date = String(format: "%04d-%02d-%02d", parts.year!, parts.month!, parts.day!)
    let clock = String(format: "%02d:%02d", parts.hour!, parts.minute!)
    today = days.first { $0["payload"]["date"].string == date }
    guard current?["payload"]["date"].string == date else { return }
    nextActivity = activities.first { activity in
      let time = activity["payload"]["time"]
      let end = time["end"].string
      return time["mode"].string == "precise"
        && (time["endDayOffset"].number > 0 || (end.isEmpty ? time["start"].string : end) >= clock)
    }
  }
}

struct ItineraryDayDeletion: View {
  @EnvironmentObject private var store: JourneyStore
  let day: JSON

  var body: some View {
    if store.isOwner || (store.trip["teamMode"].string == "admin" && store.canManage) {
      Button("删除这一天", systemImage: "trash", role: .destructive) {
        store.deleteWithUndo(day)
      }.accessibilityIdentifier("itinerary.deleteDay")
    } else {
      let indicated = day["expressions"].array.first { $0["userId"].string == store.user.id }?["wishDelete"].bool ?? false
      Button(indicated ? "撤回删除意见" : "希望删除", systemImage: "trash") {
        store.perform {
          try await store.mutate(
            object: day, kind: "express", expression: .object(["wishDelete": .bool(!indicated)]))
        }
      }.accessibilityIdentifier("itinerary.expressDayDeletion")
    }
  }
}
