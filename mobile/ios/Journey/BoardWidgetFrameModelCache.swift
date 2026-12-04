import Foundation

/// The rendered model changes with source data and time, independent of drag previews.
final class BoardWidgetFrameModelCache {
  private struct Key: Equatable {
    let dependencies: JSON
    let minute: Int
    let kind: JSON
    let size: JSON
    let linkedActivity: JSON
    let deviceTimeZone: String
  }

  private var previous: Key?
  private var cached: JSON = .null

  func model(snapshot: JSON, item: JSON, now: Date) -> JSON {
    let deviceTimeZone = TimeZone.current.identifier
    let key = Key(dependencies: BoardWidgetRules.dependencies(snapshot, item),
                  minute: Int(floor(now.timeIntervalSince1970 / 60)),
                  kind: item["content"]["kind"], size: item["style"]["size"],
                  linkedActivity: item["linkedActivityId"], deviceTimeZone: deviceTimeZone)
    if key != previous {
      cached = BoardWidgetRules.model(snapshot, item, now: now, deviceTimeZone: deviceTimeZone)
      previous = key
    }
    return cached
  }
}
