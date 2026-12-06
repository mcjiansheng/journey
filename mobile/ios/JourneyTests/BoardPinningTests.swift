import Testing

@testable import Journey

struct BoardPinningTests {
  @Test func pinUsesTheFirstActiveSnapshotBoardInsteadOfSwitcherSortOrder() {
    let deleted = board("old", state: "deleted", order: -10)
    let first = board("first", order: 5)
    let sortedFirst = board("sorted-first", order: 0)
    let objects = [deleted, first, sortedFirst]
    #expect(BoardList.active(objects).first?.id == "sorted-first")
    #expect(BoardPinning.boardID(in: objects) == "first")
    #expect(BoardPinning.boardID(in: [deleted]) == BoardList.defaultID)
    #expect(BoardPinning.boardID(in: []) == BoardList.defaultID)
  }

  @Test func theFourPageEntrypointsUseThePinnedWebContentAndFrame() {
    let examples: [(BoardPinTarget, JSON, String, Double)] = [
      (.activity("a"), .object(["type": .string("widget"), "kind": .string("activity"), "activityId": .string("a")]), "M", 352),
      (.day("d"), .object(["type": .string("widget"), "kind": .string("day"), "dayId": .string("d")]), "M", 352),
      (.favorite("f"), .object(["type": .string("widget"), "kind": .string("place"), "favoriteId": .string("f")]), "S", 168),
      (.expense, .object(["type": .string("widget"), "kind": .string("expense")]), "M", 352),
    ]
    for (target, content, size, width) in examples {
      let item = BoardPinning.item(for: target)
      #expect(item == .object([
        "content": content, "style": .object(["size": .string(size)]),
        "frame": .object(["x": .number(200), "y": .number(150), "w": .number(width), "h": .number(168), "scale": .number(1)]),
        "z": .number(1),
      ]))
    }
  }

  private func board(_ id: String, state: String = "active", order: Double) -> JSON {
    .object([
      "id": .string(id), "kind": .string("board"), "state": .string(state),
      "payload": .object(["order": .number(order)]),
    ])
  }
}
