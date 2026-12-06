import SwiftUI

enum BoardPinTarget: Equatable {
  case activity(String)
  case day(String)
  case favorite(String)
  case expense

  var choice: BoardWidgetChoice {
    switch self {
    case .activity(let id):
      BoardWidgetChoice("日程", kind: "activity", size: "M", sourceKey: "activityId", source: .string(id))
    case .day(let id):
      BoardWidgetChoice("这一天", kind: "day", size: "M", sourceKey: "dayId", source: .string(id))
    case .favorite(let id):
      BoardWidgetChoice("地点", kind: "place", size: "S", sourceKey: "favoriteId", source: .string(id))
    case .expense:
      BoardWidgetChoice("费用", kind: "expense", size: "M")
    }
  }

  var accessibilityID: String {
    switch self {
    case .activity(let id): "board.pin.activity." + id
    case .day(let id): "board.pin.day." + id
    case .favorite(let id): "board.pin.favorite." + id
    case .expense: "board.pin.expense"
    }
  }
}

/// The web's pinWidgetToBoard uses snapshot order, independently of the switcher's order.
enum BoardPinning {
  static func boardID(in objects: [JSON]) -> String {
    objects.first { $0["kind"].string == "board" && $0["state"].string == "active" }?.id
      ?? BoardList.defaultID
  }

  static func item(for target: BoardPinTarget) -> JSON {
    var item = target.choice.item
    item["frame"]["x"] = .number(200)
    item["frame"]["y"] = .number(150)
    item["z"] = .number(1)
    return item
  }
}

private struct BoardPinActionKey: EnvironmentKey {
  static let defaultValue: (BoardPinTarget) -> Void = { _ in }
}

extension EnvironmentValues {
  var boardPinAction: (BoardPinTarget) -> Void {
    get { self[BoardPinActionKey.self] }
    set { self[BoardPinActionKey.self] = newValue }
  }
}

struct BoardPinButton: View {
  @Environment(\.boardPinAction) private var pin
  @EnvironmentObject private var store: JourneyStore
  let target: BoardPinTarget
  var afterTap: () -> Void = {}

  var body: some View {
    Button("贴到白板", systemImage: "note.text") {
      afterTap()
      pin(target)
    }
    .disabled(store.busy)
    .accessibilityIdentifier(target.accessibilityID)
  }
}
