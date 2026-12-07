import Foundation
import SwiftUI
import Testing
import XCTest

@testable import Journey

/// 白板在线提示 (B8): the rules of web main `3d5a2e4` (board-sync.js `sendPresence` and the
/// presence listener, Board.jsx `remoteLive` / `peerSelections` / `onPeersChange`) on a
/// controlled clock.
///
/// Serialized: the tests all run on the main actor and gain nothing from running side by
/// side. Started all at once in CI's parallel run, they were in the queue that other suites'
/// real-time tests wait in, and BoardMediaTests' GIF playback ran out of its 3 s three times
/// in a row (docs/实施记录/2026-12-06-原生B8-ios.md).
@MainActor @Suite(.serialized) struct BoardPresenceTests {
  @Test func liveFramesWaitEightyMillisecondsAndOnlyTheLatestIsSent() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    presence.select(["n1"], editing: nil)
    await world.settle()
    #expect(world.sent.count == 1)

    presence.move(["n1": frame(x: 10)])
    await world.settle()
    #expect(world.sent.count == 1, "Within 80 ms of the last send the frames wait")
    await world.advance(by: 0.03)
    presence.move(["n1": frame(x: 20)])
    presence.move(["n1": frame(x: 30)])
    await world.advance(by: 0.049)
    #expect(world.sent.count == 1)
    await world.advance(by: 0.001)
    #expect(world.sent.count == 2)
    let body = world.sent[1].json
    #expect(body["live"]["n1"]["x"] == .number(30))
    #expect(body["selected"] == .array([.string("n1")]), "The selection stays in every later body")
    #expect(body["editing"] == .null)
    #expect(body["deviceId"] == .string("d-me"))
    #expect(world.sent[1].tripID == "t" && world.sent[1].boardID == "b")
    await world.advance(by: 1)
    #expect(world.sent.count == 2, "Nothing else was waiting")
  }

  @Test func selectionEditingAndTheEndOfAGestureGoOutAtOnce() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    presence.move(["n1": frame(x: 1)])
    await world.settle()
    presence.move(["n1": frame(x: 2)])
    await world.settle()
    #expect(world.sent.count == 1)
    // Entering editing does not wait for the throttle and carries the frames still waiting.
    presence.select(["n1"], editing: "n1")
    await world.settle()
    #expect(world.sent.count == 2)
    #expect(world.sent[1].json["editing"] == .string("n1"))
    #expect(world.sent[1].json["live"]["n1"]["x"] == .number(2))
    presence.endMove()
    await world.settle()
    #expect(world.sent.count == 3)
    #expect(world.sent[2].json["live"] == .null)
    #expect(world.sent[2].json["selected"] == .array([.string("n1")]))
    presence.endMove()
    await world.settle()
    #expect(world.sent.count == 3, "live: null is sent once")
  }

  @Test func sendsGoOutOneAtATimeAndKeepTheLatestBody() async {
    let world = PresenceWorld()
    let presence = world.presence
    world.holding = true
    presence.attach(trip: "t", board: "b")
    presence.select(["a"], editing: nil)
    await world.spin()
    #expect(world.sent.count == 1)
    presence.select(["b"], editing: nil)
    presence.select(["c"], editing: "c")
    await world.spin()
    #expect(world.sent.count == 1, "The next body waits for the request in flight")
    world.holding = false
    world.release()
    await world.settle()
    #expect(world.sent.count == 2)
    #expect(world.sent[1].json["selected"] == .array([.string("c")]))
    #expect(world.sent[1].json["editing"] == .string("c"))
  }

  @Test func rateLimitedBodiesAreDroppedAndThreeOtherFailuresMeanOffline() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    world.results = [
      APIError(message: "操作过于频繁", code: "PRESENCE_RATE", status: 429),
      APIError(message: "无法连接", code: "NETWORK"),
      APIError(message: "无法连接", code: "NETWORK"),
      APIError(message: "操作过于频繁", code: "PRESENCE_RATE", status: 429),
      APIError(message: "无法连接", code: "NETWORK"),
      nil,
    ]
    var online: [Bool] = []
    for index in 0..<6 {
      presence.select(["n\(index)"], editing: nil)
      await world.settle()
      online.append(presence.online)
    }
    #expect(world.sent.count == 6, "A rate-limited body is not sent again")
    #expect(online == [true, true, true, true, false, true])
  }

  @Test func theHeartbeatRunsEveryFiveSecondsWhileTheBoardIsOpenInFront() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    presence.select(["n1"], editing: nil)
    await world.settle()
    await world.advance(by: 4.9)
    #expect(world.sent.count == 1)
    await world.advance(by: 0.1)
    #expect(world.sent.count == 2)
    #expect(world.sent[1].json["selected"] == .array([.string("n1")]), "The heartbeat repeats the state")
    world.active = false
    await world.advance(by: 5)
    #expect(world.sent.count == 2, "No heartbeat in the background or while the board loads")
    world.active = true
    await world.advance(by: 5)
    #expect(world.sent.count == 3)
    presence.beat()
    await world.settle()
    #expect(world.sent.count == 4, "The board having loaded sends one at once")
    presence.detach(trip: "t", board: "b")
    await world.settle()
    #expect(world.sent.count == 5)
    await world.advance(by: 20)
    #expect(world.sent.count == 5, "No heartbeat after leaving")
  }

  @Test func leavingSendsLeaveWithoutTheSelectionAndIsNeverReplaced() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b1")
    presence.select(["x"], editing: "x")
    await world.settle()
    presence.move(["x": frame(x: 5)])
    // Switching boards: the new screen can appear before the old one goes away.
    presence.attach(trip: "t", board: "b2")
    presence.select(["y"], editing: nil)
    presence.detach(trip: "t", board: "b1")
    await world.advance(by: 1)
    #expect(world.sent.map(\.boardID) == ["b1", "b1", "b2"])
    #expect(world.sent[1].json == .object([
      "deviceId": .string("d-me"), "selected": .array([]), "editing": .null, "live": .null,
      "leave": .bool(true),
    ]))
    #expect(world.sent[2].json["selected"] == .array([.string("y")]))
    #expect(presence.target?.board == "b2", "The old screen going away leaves the new board attached")
  }

  @Test func peersAreKeptPerDeviceAndShownForTheOpenBoard() {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u1", "deviceId": "d1", "displayName": "林小满", "colorIndex": 1,
      "selected": ["n1", "n2"], "editing": "n1",
      "live": ["n2": ["x": 5, "y": 6, "w": 100, "h": 80, "rotation": 0, "scale": 1]], "at": 1,
    ]))
    #expect(presence.selections["n1"] == BoardPresence.Selection(name: "林小满", colorIndex: 1, editing: true))
    #expect(presence.selections["n2"] == BoardPresence.Selection(name: "林小满", colorIndex: 1, editing: false))
    #expect(presence.remoteLive["n2"] == BoardEditFrame(x: 5, y: 6, w: 100, h: 80))
    #expect(presence.boardPeers == ["u1": 1])

    // This device's own entry comes back when the stream reconnects: ignored.
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u-me", "deviceId": "d-me", "displayName": "我", "colorIndex": 0,
      "selected": ["n3"],
    ]))
    #expect(presence.selections["n3"] == nil)
    // The same account on another device is another peer.
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u-me", "deviceId": "d-web", "displayName": "", "colorIndex": 0,
      "selected": ["n1", "n3"], "editing": nil,
    ]))
    #expect(presence.selections["n1"]?.name == "林小满", "The first peer selecting an item names it")
    #expect(presence.selections["n3"] == BoardPresence.Selection(name: "同伴", colorIndex: 0, editing: false))
    // Peers on another board are kept but not shown here.
    presence.receive(trip: "t", event: event([
      "boardId": "other", "userId": "u2", "deviceId": "d2", "displayName": "阿周", "colorIndex": 2,
      "selected": ["n9"],
    ]))
    #expect(presence.selections["n9"] == nil)
    #expect(presence.boardPeers == ["u1": 1, "u-me": 0])
    #expect(presence.peers.count == 3)

    // Leaving another board keeps the entry for this one.
    presence.receive(trip: "t", event: event(["boardId": "other", "userId": "u1", "deviceId": "d1", "leave": true]))
    #expect(presence.boardPeers["u1"] == 1)
    presence.receive(trip: "t", event: event(["boardId": "b", "userId": "u1", "deviceId": "d1", "leave": true]))
    #expect(presence.boardPeers["u1"] == nil)
    #expect(presence.selections["n1"]?.name == "同伴")
    // Other events are not presence.
    presence.receive(trip: "t", event: ServerSentEvent(type: "change", data: #"{"cursor":3}"#))
    #expect(presence.peers.count == 2)
  }

  @Test func aLaterPeersLiveFrameWinsAndANewTripStartsEmpty() {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    for (user, x) in [("u1", 10), ("u2", 20)] {
      presence.receive(trip: "t", event: event([
        "boardId": "b", "userId": user, "deviceId": "d", "displayName": user, "colorIndex": 0,
        "selected": [], "live": ["n1": ["x": x, "y": 0, "w": 10, "h": 10, "rotation": 0, "scale": 1]],
      ]))
    }
    #expect(presence.remoteLive["n1"]?.x == 20)
    // An update keeps the peer's place: u1 is still first, u2 still wins.
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u1", "deviceId": "d", "displayName": "u1", "colorIndex": 0,
      "selected": [], "live": ["n1": ["x": 15, "y": 0, "w": 10, "h": 10, "rotation": 0, "scale": 1]],
    ]))
    #expect(presence.remoteLive["n1"]?.x == 20)
    presence.receive(trip: "t2", event: event([
      "boardId": "b", "userId": "u3", "deviceId": "d", "displayName": "u3", "colorIndex": 3, "selected": [],
    ]))
    #expect(presence.peers.map(\.userID) == ["u3"])
    presence.forgetPeers()
    #expect(presence.peers.isEmpty)
  }

  @Test func peersSilentForFifteenSecondsDisappearAtTheNextFiveSecondCheck() async {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u1", "deviceId": "d1", "displayName": "林小满", "colorIndex": 1, "selected": ["n1"],
      "at": 0,
    ]))
    await world.advance(by: 9)
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u2", "deviceId": "d2", "displayName": "阿周", "colorIndex": 2, "selected": [],
    ]))
    await world.advance(by: 6)
    #expect(presence.boardPeers == ["u1": 1, "u2": 2], "15 s is not yet over 15 s")
    await world.advance(by: 5)
    #expect(presence.boardPeers == ["u2": 2], "Checked every 5 s: gone at 20 s")
    await world.advance(by: 10)
    #expect(presence.peers.isEmpty)
    presence.detach(trip: "t", board: "b")
    await world.advance(by: 30)
    #expect(world.timers.isEmpty, "With no peers left and the board closed, nothing is scheduled")
  }

  @Test func aCommittedFrameEndsThePeersLiveFrameForThatItem() {
    let world = PresenceWorld()
    let presence = world.presence
    presence.attach(trip: "t", board: "b")
    let stored: [JSON] = [item("n1", x: 0), item("n2", x: 0)]
    presence.itemsChanged(stored)
    presence.receive(trip: "t", event: event([
      "boardId": "b", "userId": "u1", "deviceId": "d1", "displayName": "林小满", "colorIndex": 1,
      "selected": ["n1"], "live": [
        "n1": ["x": 40, "y": 0, "w": 100, "h": 80, "rotation": 0, "scale": 1],
        "n2": ["x": 50, "y": 0, "w": 100, "h": 80, "rotation": 0, "scale": 1],
      ],
    ]))
    presence.itemsChanged([item("n1", x: 0), item("n2", x: 0)])
    #expect(presence.remoteLive.keys.sorted() == ["n1", "n2"], "Unchanged frames keep the live frames")
    presence.itemsChanged([item("n1", x: 40), item("n2", x: 0)])
    #expect(presence.remoteLive.keys.sorted() == ["n2"])
    #expect(presence.selections["n1"] != nil, "The selection stays")
  }

  @Test func itemsNotYetOnTheServerAreLeftOutUntilTheirCreateIsAccepted() async {
    let world = PresenceWorld()
    let presence = world.presence
    world.unconfirmed = ["new"]
    presence.attach(trip: "t", board: "b")
    presence.select(["old", "new"], editing: "new")
    await world.settle()
    #expect(world.sent[0].json["selected"] == .array([.string("old")]))
    #expect(world.sent[0].json["editing"] == .null)
    presence.queueChanged()
    await world.settle()
    #expect(world.sent.count == 1, "Still queued: nothing to send again")
    world.unconfirmed = []
    presence.queueChanged()
    await world.settle()
    #expect(world.sent.count == 2)
    #expect(world.sent[1].json["selected"] == .array([.string("old"), .string("new")]))
    #expect(world.sent[1].json["editing"] == .string("new"))
    presence.queueChanged()
    await world.settle()
    #expect(world.sent.count == 2)
  }

  @Test func liveFramesAreTrimmedToWhatTheServerAccepts() {
    let odd = BoardEditFrame(.object([
      "x": .number(2_000_000), "y": .number(-5), "w": .number(9000), "h": .number(-3),
      "rotation": .number(270), "scale": .number(20), "extra": .number(1),
    ]))
    #expect(BoardPresence.uploadFrame(odd) == .object([
      "x": .number(1_000_000), "y": .number(-5), "w": .number(8000), "h": .number(0),
      "rotation": .number(-90), "scale": .number(8),
    ]))
    let plain = BoardEditFrame(.object(["x": .number(1), "y": .number(2), "w": .number(3), "h": .number(4)]))
    #expect(BoardPresence.uploadFrame(plain) == .object([
      "x": .number(1), "y": .number(2), "w": .number(3), "h": .number(4), "rotation": .number(0), "scale": .number(1),
    ]))
    #expect(BoardPresence.uploadFrame(BoardEditFrame(x: .nan, y: 0, w: 1, h: 1)) == nil)
    #expect(BoardPresence.uploadFrame(BoardEditFrame(x: 0, y: 0, w: 1, h: 1, rotation: -180, scale: 0.1))?["rotation"] == .number(-180))
    #expect(BoardPresence.uploadFrame(BoardEditFrame(x: 0, y: 0, w: 1, h: 1, rotation: 0, scale: 0.1))?["scale"] == .number(0.3))

    let many = Dictionary(uniqueKeysWithValues: (0..<250).map { (String(format: "i%03d", $0), frame(x: Double($0))) })
    let live = BoardPresence.liveJSON(many).dictionary
    #expect(live.count == BoardPresence.maxLive)
    #expect(live["i199"] != nil && live["i200"] == nil, "The first 200 by id")
  }

  @Test func atMostTwentySelectedItemsAreSent() async {
    let world = PresenceWorld()
    world.presence.attach(trip: "t", board: "b")
    world.presence.select((0..<30).map { "n\($0)" }, editing: nil)
    await world.settle()
    #expect(world.sent[0].json["selected"].array.count == 20)
    #expect(world.sent[0].json["selected"].array.first == .string("n0"))
  }

  @Test func aPeerResizingAStrokeShowsItsLineAtTheNewSize() {
    let stroke: JSON = .object([
      "id": .string("s"),
      "content": .object([
        "type": .string("stroke"),
        "points": .array([.array([.number(0), .number(0)]), .array([.number(50), .number(40)])]),
      ]),
      "frame": BoardEditFrame(x: 0, y: 0, w: 100, h: 80).json,
    ])
    let shown = BoardPresence.displayed(stroke, frame: BoardEditFrame(x: 10, y: 20, w: 200, h: 40))
    #expect(shown["frame"] == BoardEditFrame(x: 10, y: 20, w: 200, h: 40).json)
    #expect(shown["content"]["points"] == .array([.array([.number(0), .number(0)]), .array([.number(100), .number(20)])]))
    let moved = BoardPresence.displayed(stroke, frame: BoardEditFrame(x: 30, y: 0, w: 100, h: 80))
    #expect(moved["content"] == stroke["content"], "Moving keeps the points")
    let note = item("n", x: 0)
    #expect(BoardPresence.displayed(note, frame: BoardEditFrame(x: 9, y: 9, w: 10, h: 10))["content"] == note["content"])
  }

  @Test func voiceOverHearsWhoHasTheItem() {
    let peer = BoardPresence.Selection(name: "林小满", colorIndex: 1, editing: false)
    #expect(BoardObjectView.accessibilityValue(locked: false, peer: nil) == "")
    #expect(BoardObjectView.accessibilityValue(locked: true, peer: nil) == "已锁定")
    #expect(BoardObjectView.accessibilityValue(locked: false, peer: peer) == "林小满 已选中")
    #expect(BoardObjectView.accessibilityValue(
      locked: true, peer: BoardPresence.Selection(name: "林小满", colorIndex: 1, editing: true)) == "已锁定，林小满 正在编辑")
  }

  @Test func voiceOverReachesANoteWithoutChecklistAsOneElement() {
    func note(_ html: String, locked: Bool = false) -> JSON {
      .object([
        "id": .string("n"), "content": .object(["type": .string("note"), "html": .string(html)]),
        "style": .object(["color": .string("yellow"), "locked": .bool(locked)]),
      ])
    }
    let checklist = "<ul data-list=\"check\"><li data-checked=\"true\">订票</li></ul>"
    #expect(BoardObjectView.readsAsOneElement(note("<p>本机选中 C</p>")))
    #expect(BoardObjectView.readsAsOneElement(note("<ul><li>不是清单</li></ul>")))
    #expect(!BoardObjectView.readsAsOneElement(note(checklist)), "Its checklist items stay their own elements")
    #expect(BoardObjectView.readsAsOneElement(note(checklist, locked: true)), "A locked note shows no checklist control")
    #expect(BoardObjectView.readsAsOneElement(.object(["content": .object(["type": .string("stroke")])])))
    #expect(!BoardObjectView.readsAsOneElement(.object(["content": .object(["type": .string("todo")])])))
  }

  @Test func peerColorsFollowTheColorIndex() {
    let palette = DesignTokens.palette("forest")
    #expect(palette.peer(0) == palette.peer1)
    #expect(palette.peer(1) == palette.peer2)
    #expect(palette.peer(3) == palette.peer4)
    #expect(palette.peer(5) == palette.peer2)
    #expect(palette.peer(-1) == palette.peer4)
  }

  // MARK: - Helpers

  private func frame(x: Double) -> BoardEditFrame { BoardEditFrame(x: x, y: 0, w: 100, h: 80) }

  private func item(_ id: String, x: Double) -> JSON {
    .object([
      "id": .string(id), "content": .object(["type": .string("note"), "text": .string("")]),
      "frame": BoardEditFrame(x: x, y: 0, w: 100, h: 80).json,
    ])
  }

  private func event(_ data: [String: Any?]) -> ServerSentEvent {
    let json = try! JSONSerialization.data(withJSONObject: data.mapValues { $0 ?? NSNull() })
    return ServerSentEvent(type: "presence", data: String(decoding: json, as: UTF8.self))
  }
}

/// Against the local acceptance server, as BoardSyncTests.testBoardRoundTripWithTheLocalServer
/// (TEST_RUNNER_JOURNEY_TEST_BASE_URL, _IDENTIFIER, _PASSWORD and _TRIP_ID): two sessions of
/// the account, each with its own device id, see each other's selection, editing, live
/// frame and leave through the server's presence endpoint and event stream.
final class BoardPresenceServerTests: XCTestCase {
  @MainActor func testPresenceBetweenTwoDevicesWithTheLocalServer() async throws {
    let env = ProcessInfo.processInfo.environment
    guard let base = env["JOURNEY_TEST_BASE_URL"], let identifier = env["JOURNEY_TEST_IDENTIFIER"],
      let password = env["JOURNEY_TEST_PASSWORD"], let tripID = env["JOURNEY_TEST_TRIP_ID"]
    else { throw XCTSkip("JOURNEY_TEST_BASE_URL and the fixture account are not set") }
    let directory = FileManager.default.temporaryDirectory.appendingPathComponent("presence-" + UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: directory) }

    let store = JourneyStore(serverURL: base, storageDirectory: directory.appending(path: "a"))
    try await store.login(identifier: identifier, password: password, name: "", register: false)
    store.stopPolling()
    // As after the app's launch (`start()`): opening the trip opens its event stream.
    store.ready = true
    try await store.open(tripID)
    let boardID = store.currentBoardID(selected: nil)
    await store.boards.open(boardID)
    // As the app's note template does: the server refuses a note without a color (便签颜色不正确).
    let note = try await store.boards.add(.object([
      "content": .object(["type": .string("note"), "text": .string("在线提示单测")]),
      "style": .object(["color": .string("yellow")]),
      "frame": .object([
        "x": .number(900), "y": .number(900), "w": .number(200), "h": .number(160),
        "rotation": .number(0), "scale": .number(1),
      ]),
      "z": .number(1),
    ]))
    try await eventually("the note uploads", timeout: 15) {
      store.cache.queue.isEmpty && store.boards.pending.isEmpty
    }
    XCTAssertNil(store.error)

    // The second device: the same account with its own session and device id.
    let defaults = UserDefaults.standard
    let device = defaults.string(forKey: "journey.device")
    defaults.set("presence-peer-" + UUID().uuidString, forKey: "journey.device")
    let peer = JourneyStore(
      urlSession: URLSession(configuration: .ephemeral), serverURL: base,
      storageDirectory: directory.appending(path: "b"))
    defaults.set(device, forKey: "journey.device")
    XCTAssertNotEqual(peer.deviceID, store.deviceID)
    try await peer.login(identifier: identifier, password: password, name: "", register: false)
    peer.stopPolling()
    peer.ready = true
    let watching = peer.presence
    try await peer.open(tripID)
    await peer.boards.open(boardID)
    watching.attach(trip: tripID, board: boardID)

    let presence = store.presence
    presence.attach(trip: tripID, board: boardID)
    presence.select([note.id], editing: note.id)
    try await eventually("the other device sees the note being edited") {
      watching.selections[note.id]?.editing == true
    }
    XCTAssertEqual(watching.selections[note.id]?.name, store.user["displayName"].string)
    XCTAssertEqual(watching.boardPeers.keys.sorted(), [store.user.id])
    // A frame outside the server's ranges is trimmed, not refused.
    presence.move([note.id: BoardEditFrame(x: 120, y: 80, w: 9000, h: 160, rotation: 270, scale: 1)])
    try await eventually("the other device sees the live frame") { watching.remoteLive[note.id]?.x == 120 }
    XCTAssertEqual(watching.remoteLive[note.id]?.w, 8000)
    XCTAssertEqual(watching.remoteLive[note.id]?.rotation, -90)
    presence.endMove()
    try await eventually("live: null ends it") { watching.remoteLive.isEmpty }
    XCTAssertEqual(watching.selections[note.id]?.editing, true)
    presence.select([], editing: nil)
    try await eventually("the selection is cleared") { watching.selections.isEmpty }
    XCTAssertTrue(presence.online)
    presence.detach(trip: tripID, board: boardID)
    try await eventually("leave removes the device") { watching.boardPeers.isEmpty }
    watching.detach(trip: tripID, board: boardID)
    try await store.boards.delete(note.id)
    try await eventually("the note is deleted", timeout: 15) { store.cache.queue.isEmpty }
    XCTAssertNil(store.error)
    // Close both event streams, as going to the background does.
    store.setForeground(false)
    peer.setForeground(false)
  }

  @MainActor private func eventually(
    _ message: String, timeout: Double = 5, _ condition: () -> Bool
  ) async throws {
    let deadline = Date().addingTimeInterval(timeout)
    while !condition() {
      if Date() > deadline {
        XCTFail("Timed out: \(message)")
        return
      }
      try await Task.sleep(for: .milliseconds(10))
    }
  }
}

/// A clock, timers and a server for one BoardPresence.
@MainActor final class PresenceWorld {
  struct Timer {
    let at: TimeInterval
    let id: Int
    let action: @MainActor () -> Void
  }

  var time: TimeInterval = 100
  var timers: [Timer] = []
  var sent: [BoardPresence.Body] = []
  var results: [Error?] = []
  var active = true
  var unconfirmed: Set<String> = []
  var holding = false
  private var nextTimer = 0
  private var gates: [CheckedContinuation<Void, Never>] = []

  lazy var presence = BoardPresence(environment: BoardPresence.Environment(
    now: { [unowned self] in self.time },
    schedule: { [unowned self] delay, action in
      let id = self.nextTimer
      self.nextTimer += 1
      self.timers.append(Timer(at: self.time + delay, id: id, action: action))
      return { [weak self] in self?.timers.removeAll { $0.id == id } }
    },
    send: { [unowned self] body in
      self.sent.append(body)
      if self.holding { await withCheckedContinuation { self.gates.append($0) } }
      if !self.results.isEmpty, let error = self.results.removeFirst() { throw error }
    },
    deviceID: { "d-me" },
    accountID: { "u-me" },
    isActive: { [unowned self] _, _ in self.active },
    isUnconfirmed: { [unowned self] in self.unconfirmed.contains($0) }))

  /// Lets every send that can start finish.
  func settle() async {
    while let task = presence.sending { await task.value }
  }

  /// Lets started tasks run up to their first wait.
  func spin() async {
    for _ in 0..<10 { await Task.yield() }
  }

  func release() {
    let waiting = gates
    gates = []
    for gate in waiting { gate.resume() }
  }

  /// Moves the clock, running the timers that fall due in order.
  func advance(by seconds: TimeInterval) async {
    let end = time + seconds
    await settle()
    while let next = timers.min(by: { ($0.at, $0.id) < ($1.at, $1.id) }), next.at <= end + 1e-9 {
      timers.removeAll { $0.id == next.id }
      time = max(time, next.at)
      next.action()
      await settle()
    }
    time = end
  }
}
