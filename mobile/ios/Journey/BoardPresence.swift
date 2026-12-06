import Combine
import Foundation

/// 白板在线提示 (B8): what this device tells the trip's other members about the open board,
/// and what they tell it. Port of web main `3d5a2e4`:
/// - upstream `sendPresence` in app/src/board-sync.js: `{ deviceId, selected (≤ 20),
///   editing, live, leave? }` to `POST /api/trips/:id/boards/:boardId/presence`, at most one
///   throttled send per 80 ms keeping only the latest body, an immediate heartbeat every
///   5 s while the app is in front and the board is loaded, and `leave` when the board
///   closes. `PRESENCE_RATE` drops that one body; three other failures in a row count as
///   offline (not shown: web main has no offline hint).
/// - downstream, the `presence` events of the trip's stream (EventStream.swift): kept per
///   `userId:deviceId`, removed on `leave` or after 15 s without an update (checked every
///   5 s). Board.jsx turns them into `remoteLive`, `peerSelections` and `onPeersChange`.
///
/// Decisions beyond the web code (recorded in docs/实施记录/2026-12-06-原生B8-ios.md):
/// - Sends go out one at a time, so a later body never overtakes an earlier one.
/// - An item whose `create` is still queued is left out until the server has it (the
///   server rejects unknown ids), then the state is sent again.
/// - `leave` carries no selection, so a removed item cannot make it fail validation.
/// - Peers age by the time this device received them, not the server's `at`, so a device
///   clock that is off does not expire them early; this device's own entries, which the
///   server replays when the stream reconnects, are ignored.
/// - A peer's live frame for an item stops once this device reads a new committed frame
///   for it (as Android), besides `live: null`.
@MainActor final class BoardPresence: ObservableObject {
  static let throttle: TimeInterval = 0.08
  static let heartbeat: TimeInterval = 5
  static let sweepInterval: TimeInterval = 5
  static let expiry: TimeInterval = 15
  static let maxSelected = 20
  static let maxLive = 200

  /// One device of another member, as its latest `presence` event described it.
  struct Peer: Equatable {
    let boardID: String
    let userID: String
    let deviceID: String
    let name: String
    let colorIndex: Int
    let selected: [String]
    let editing: String?
    var live: [String: BoardEditFrame]
    let receivedAt: TimeInterval
    var key: String { userID + ":" + deviceID }
  }

  /// A peer's selection on one item (Board.jsx `peerSelections`): the first peer wins.
  struct Selection: Equatable {
    let name: String
    let colorIndex: Int
    let editing: Bool
  }

  /// One request body, addressed to the board it was made for.
  struct Body: Equatable {
    let tripID: String
    let boardID: String
    let accountID: String
    let json: JSON
    var immediate: Bool
    var leave: Bool { json["leave"].bool }
  }

  /// Everything outside the controller, injected so the timing can be tested.
  struct Environment {
    var now: @MainActor () -> TimeInterval
    /// Runs `action` after `delay` seconds; returns the call that cancels it.
    var schedule: @MainActor (_ delay: TimeInterval, _ action: @escaping @MainActor () -> Void) -> () -> Void
    var send: @MainActor (Body) async throws -> Void
    var deviceID: @MainActor () -> String
    var accountID: @MainActor () -> String
    /// The app is in front and `board` of `trip` is open and loaded.
    var isActive: @MainActor (_ trip: String, _ board: String) -> Bool
    /// The item's `create` is still waiting in the upload queue.
    var isUnconfirmed: @MainActor (_ itemID: String) -> Bool
  }

  @Published private(set) var peers: [Peer] = []
  private(set) var online = true
  private(set) var target: (trip: String, board: String, account: String)?
  /// The send in flight, for tests that wait for it.
  private(set) var sending: Task<Void, Never>?

  private let environment: Environment
  private var selected: [String] = []
  private var editing: String?
  private var live: [String: BoardEditFrame]?
  private var queue: [Body] = []
  private var lastSent = -TimeInterval.infinity
  private var failures = 0
  private var omitted = false
  private var cancelThrottle: (() -> Void)?
  private var cancelHeartbeat: (() -> Void)?
  private var cancelSweep: (() -> Void)?
  private var peersTrip: String?
  private var committedFrames: [String: JSON] = [:]
  private var observers: [AnyCancellable] = []

  init(environment: Environment) {
    self.environment = environment
  }

  /// The app's presence: posts through `journey`, listens to its trip stream, and forgets
  /// peers when the trip or the account changes.
  convenience init(journey: JourneyStore) {
    self.init(environment: .live(journey))
    // The store keeps this presence for its whole life (`JourneyStore.presence`), so the
    // subscription is never removed. `_ =`: Xcode 26's compiler refuses an unused function
    // value even with `@discardableResult`.
    _ = journey.onTripEvent { [weak self] trip, event in self?.receive(trip: trip, event: event) }
    journey.$selectedTrip.removeDuplicates().dropFirst()
      .sink { [weak self] _ in self?.forgetPeers() }.store(in: &observers)
    journey.$user.map(\.id).removeDuplicates().dropFirst()
      .sink { [weak self] _ in self?.forgetPeers() }.store(in: &observers)
    journey.boards.$items
      .sink { [weak self] items in self?.itemsChanged(items) }.store(in: &observers)
    // `$cache` announces a change before it is stored: look once it has been.
    journey.$cache.receive(on: DispatchQueue.main)
      .sink { [weak self] _ in self?.queueChanged() }.store(in: &observers)
  }

  // MARK: - Upstream

  /// The board screen appeared. Another board still attached is left first.
  func attach(trip: String, board: String) {
    let account = environment.accountID()
    if let target, target.trip == trip, target.board == board, target.account == account { return }
    if let target { detach(trip: target.trip, board: target.board) }
    // Peers already known for this board show at once.
    objectWillChange.send()
    target = (trip, board, account)
    selected = []
    editing = nil
    live = nil
    omitted = false
    armHeartbeat()
  }

  /// The board screen went away: tell the others at once. A screen that is no longer the
  /// attached one (its replacement appeared first) changes nothing.
  func detach(trip: String, board: String) {
    guard let target, target.trip == trip, target.board == board else { return }
    objectWillChange.send()
    enqueue(Body(
      tripID: trip, boardID: board, accountID: target.account,
      json: .object([
        "deviceId": .string(environment.deviceID()), "selected": .array([]), "editing": .null,
        "live": .null, "leave": .bool(true),
      ]),
      immediate: true))
    self.target = nil
    selected = []
    editing = nil
    live = nil
    omitted = false
    cancelHeartbeat?()
    cancelHeartbeat = nil
  }

  /// The selection or the item being edited changed: sent at once (doc 11 B8).
  func select(_ ids: [String], editing: String?) {
    guard target != nil else { return }
    selected = ids
    self.editing = editing
    send(immediate: true)
  }

  /// The frames of the items being dragged, resized or rotated: throttled to one send per
  /// 80 ms, the latest frames winning.
  func move(_ frames: [String: BoardEditFrame]) {
    guard target != nil, !frames.isEmpty else { return }
    live = frames
    send(immediate: false)
  }

  /// The gesture ended (after its frames were committed) or was cancelled: `live: null`.
  func endMove() {
    guard target != nil, live != nil else { return }
    live = nil
    send(immediate: true)
  }

  /// The heartbeat, also sent as soon as the board has loaded so the others see this
  /// device without waiting 5 s.
  func beat() {
    guard let target, environment.isActive(target.trip, target.board) else { return }
    send(immediate: true)
  }

  private func armHeartbeat() {
    cancelHeartbeat?()
    cancelHeartbeat = environment.schedule(Self.heartbeat) { [weak self] in
      guard let self, self.target != nil else { return }
      self.beat()
      self.armHeartbeat()
    }
  }

  private func send(immediate: Bool) {
    guard let target else { return }
    let unconfirmed = Set(stateIDs.filter { environment.isUnconfirmed($0) })
    omitted = !unconfirmed.isEmpty
    let selection = Array(selected.filter { !unconfirmed.contains($0) }.prefix(Self.maxSelected))
    let edited = editing.flatMap { unconfirmed.contains($0) ? nil : $0 }
    let frames = live.map { Self.liveJSON($0.filter { !unconfirmed.contains($0.key) }) }
    enqueue(Body(
      tripID: target.trip, boardID: target.board, accountID: target.account,
      json: .object([
        "deviceId": .string(environment.deviceID()),
        "selected": .array(selection.map(JSON.string)),
        "editing": edited.map(JSON.string) ?? .null,
        "live": frames ?? .null,
      ]),
      immediate: immediate))
  }

  /// Bodies for one board replace each other while they wait; a body for another board,
  /// or one after a `leave`, waits its turn.
  private func enqueue(_ body: Body) {
    if let last = queue.last, last.tripID == body.tripID, last.boardID == body.boardID,
      last.accountID == body.accountID, !last.leave
    {
      var merged = body
      merged.immediate = body.immediate || last.immediate
      queue[queue.count - 1] = merged
    } else {
      queue.append(body)
    }
    pump()
  }

  private func pump() {
    guard sending == nil, let next = queue.first else { return }
    cancelThrottle?()
    cancelThrottle = nil
    let wait = next.immediate ? 0 : Self.throttle - (environment.now() - lastSent)
    if wait > 1e-6 {
      cancelThrottle = environment.schedule(wait) { [weak self] in
        self?.cancelThrottle = nil
        self?.pump()
      }
      return
    }
    queue.removeFirst()
    lastSent = environment.now()
    let send = environment.send
    sending = Task { [weak self] in
      var failure: Error?
      do { try await send(next) } catch { failure = error }
      self?.finish(failure)
    }
  }

  private func finish(_ failure: Error?) {
    sending = nil
    if let failure {
      // 网页 main：限频的这一条直接丢弃，不重试，也不算失败。
      if (failure as? APIError)?.code != "PRESENCE_RATE" {
        failures += 1
        if failures >= 3 { online = false }
      }
    } else {
      failures = 0
      online = true
    }
    pump()
  }

  /// The upload queue changed: once every item left out has reached the server, send the
  /// state again.
  func queueChanged() {
    guard omitted, target != nil else { return }
    guard !stateIDs.contains(where: { environment.isUnconfirmed($0) }) else { return }
    send(immediate: true)
  }

  private var stateIDs: [String] {
    selected + (editing.map { [$0] } ?? []) + (live.map { Array($0.keys) } ?? [])
  }

  /// `live` as the server accepts it: at most 200 items, each frame strictly
  /// `{ x, y, w, h, rotation, scale }` within the server's ranges (model.mjs `frame`).
  static func liveJSON(_ frames: [String: BoardEditFrame]) -> JSON {
    var out: [String: JSON] = [:]
    for id in frames.keys.sorted() {
      guard out.count < maxLive, let frame = frames[id], let json = uploadFrame(frame) else { continue }
      out[id] = json
    }
    return .object(out)
  }

  static func uploadFrame(_ frame: BoardEditFrame) -> JSON? {
    func value(_ key: String) -> Double? {
      if case .number(let n) = frame.json[key], n.isFinite { return n }
      return nil
    }
    guard let x = value("x"), let y = value("y"), let w = value("w"), let h = value("h") else { return nil }
    let rotation = remainder(value("rotation") ?? 0, 360)
    return .object([
      "x": .number(min(1e6, max(-1e6, x))), "y": .number(min(1e6, max(-1e6, y))),
      "w": .number(min(8000, max(0, w))), "h": .number(min(8000, max(0, h))),
      "rotation": .number(rotation == 0 ? 0 : rotation),
      "scale": .number(min(8, max(0.3, value("scale") ?? 1))),
    ])
  }

  // MARK: - Downstream

  /// A trip event (JourneyStore.onTripEvent). Only `presence` matters here.
  func receive(trip: String, event: ServerSentEvent) {
    guard event.type == "presence",
      let data = try? JSONDecoder().decode(JSON.self, from: Data(event.data.utf8))
    else { return }
    if peersTrip != trip {
      peersTrip = trip
      if !peers.isEmpty { peers = [] }
    }
    let boardID = data["boardId"].string
    let userID = data["userId"].string
    let deviceID = data["deviceId"].string
    guard !userID.isEmpty, !deviceID.isEmpty else { return }
    if userID == environment.accountID() && deviceID == environment.deviceID() { return }
    let key = userID + ":" + deviceID
    if data["leave"].bool {
      // A peer moving to another board leaves the old one: its entry for the new board stays.
      peers.removeAll { $0.key == key && (boardID.isEmpty || $0.boardID == boardID) }
      return
    }
    let peer = Peer(
      boardID: boardID, userID: userID, deviceID: deviceID, name: data["displayName"].string,
      colorIndex: data["colorIndex"].isNull ? 0 : Int(data["colorIndex"].number),
      selected: data["selected"].array.map(\.string).filter { !$0.isEmpty },
      editing: data["editing"].string.isEmpty ? nil : data["editing"].string,
      live: Self.frames(data["live"]), receivedAt: environment.now())
    if let index = peers.firstIndex(where: { $0.key == key }) {
      peers[index] = peer
    } else {
      peers.append(peer)
    }
    armSweep()
  }

  static func frames(_ json: JSON) -> [String: BoardEditFrame] {
    var out: [String: BoardEditFrame] = [:]
    for (id, frame) in json.dictionary {
      func value(_ key: String) -> Double? {
        if case .number(let n) = frame[key], n.isFinite { return n }
        return nil
      }
      guard let x = value("x"), let y = value("y"), let w = value("w"), let h = value("h") else { continue }
      out[id] = BoardEditFrame(x: x, y: y, w: w, h: h, rotation: value("rotation") ?? 0, scale: value("scale") ?? 1)
    }
    return out
  }

  private func armSweep() {
    guard cancelSweep == nil, !peers.isEmpty else { return }
    cancelSweep = environment.schedule(Self.sweepInterval) { [weak self] in
      guard let self else { return }
      self.cancelSweep = nil
      self.sweep()
      self.armSweep()
    }
  }

  /// Board.jsx's 5-second check: entries not updated for 15 s are gone.
  func sweep() {
    let now = environment.now()
    let fresh = peers.filter { now - $0.receivedAt <= Self.expiry }
    if fresh.count != peers.count { peers = fresh }
  }

  /// The open board's items changed: a peer's live frame for an item whose committed frame
  /// just changed has served its purpose.
  func itemsChanged(_ items: [JSON]) {
    var frames: [String: JSON] = [:]
    var changed: Set<String> = []
    for item in items {
      let id = item["id"].string
      frames[id] = item["frame"]
      if let previous = committedFrames[id], previous != item["frame"] { changed.insert(id) }
    }
    committedFrames = frames
    guard !changed.isEmpty, peers.contains(where: { !$0.live.isEmpty }) else { return }
    var next = peers
    for index in next.indices { next[index].live = next[index].live.filter { !changed.contains($0.key) } }
    if next != peers { peers = next }
  }

  func forgetPeers() {
    peersTrip = nil
    committedFrames = [:]
    if !peers.isEmpty { peers = [] }
    cancelSweep?()
    cancelSweep = nil
  }

  // MARK: - What the board shows

  private var shown: [Peer] {
    guard let board = target?.board else { return [] }
    return peers.filter { $0.boardID == board }
  }

  /// Board.jsx `remoteLive`: a later peer's frame wins.
  var remoteLive: [String: BoardEditFrame] {
    var out: [String: BoardEditFrame] = [:]
    for peer in shown { for (id, frame) in peer.live { out[id] = frame } }
    return out
  }

  /// Board.jsx `peerSelections`: the first peer selecting an item names it.
  var selections: [String: Selection] {
    var out: [String: Selection] = [:]
    for peer in shown {
      for id in peer.selected where out[id] == nil {
        out[id] = Selection(name: peer.name.isEmpty ? "同伴" : peer.name, colorIndex: peer.colorIndex,
                            editing: peer.editing == id)
      }
    }
    return out
  }

  /// Board.jsx `onPeersChange`: the members on this board and their color.
  var boardPeers: [String: Int] {
    var out: [String: Int] = [:]
    for peer in shown where out[peer.userID] == nil { out[peer.userID] = peer.colorIndex }
    return out
  }

  /// An item at a peer's live frame. A stroke being resized shows its line at the new size
  /// (Board.jsx `displayItem`).
  static func displayed(_ item: JSON, frame: BoardEditFrame) -> JSON {
    var next = item
    next["frame"] = frame.json
    if item["content"]["type"].string == "stroke", case .object = item["frame"] {
      let stored = BoardEditFrame(item["frame"])
      if stored.w != frame.w || stored.h != frame.h {
        next["content"]["points"] = BoardEditGeometry.scaleStrokePoints(item["content"]["points"], from: stored, to: frame)
      }
    }
    return next
  }
}

extension BoardPresence.Environment {
  /// The app's environment: real time, `JourneyStore.postPresence`, and the store's state.
  static func live(_ journey: JourneyStore) -> Self {
    Self(
      now: { ProcessInfo.processInfo.systemUptime },
      schedule: { delay, action in
        let task = Task { @MainActor in
          do { try await Task.sleep(for: .seconds(delay)) } catch { return }
          action()
        }
        return { task.cancel() }
      },
      send: { [weak journey] body in
        guard let journey, journey.user.id == body.accountID, !journey.sessionExpired else { return }
        let data = try JSONEncoder().encode(body.json)
        try await journey.postPresence(trip: body.tripID, board: body.boardID, body: data)
      },
      deviceID: { [weak journey] in journey?.deviceID ?? "" },
      accountID: { [weak journey] in journey?.user.id ?? "" },
      isActive: { [weak journey] trip, board in
        guard let journey else { return false }
        let boards = journey.boards
        return journey.live.foreground && journey.selectedTrip == trip && boards.tripID == trip
          && boards.boardID == board && !boards.loading
      },
      isUnconfirmed: { [weak journey] id in
        journey?.cache.queue.contains {
          $0.body["objectId"].string == id && $0.body["kind"].string == "create"
        } ?? false
      })
  }
}
