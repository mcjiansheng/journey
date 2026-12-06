import UIKit
import XCTest

/// B8 acceptance against a dedicated 4382 server, driven by
/// mobile/tools/board-b8-ios-acceptance.mjs. This app is the trip owner; the browser signs in as
/// 林小满, and the runner posts presence for 林小满 or 陈一舟 from extra devices.
final class BoardB8AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws { continueAfterFailure = false }

  private struct Member {
    let id: String
    let name: String
  }

  private struct Context {
    let evidence: URL
    let handshake: URL
    let fixture: [String: String]
    let manifest: [String: Any]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      guard let directory = environment["B8_EVIDENCE_DIR"], let handshake = environment["B8_HANDSHAKE_DIR"],
        let data = environment["JOURNEY_FIXTURE_JSON"]
      else {
        throw XCTSkip("Run board-b8-ios-acceptance.mjs with a dedicated 4382 fixture")
      }
      evidence = URL(fileURLWithPath: directory, isDirectory: true)
      self.handshake = URL(fileURLWithPath: handshake, isDirectory: true)
      fixture = try XCTUnwrap(
        JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: String])
      manifest = try XCTUnwrap(
        JSONSerialization.jsonObject(with: Data(contentsOf: evidence.appendingPathComponent("manifest.json")))
          as? [String: Any])
    }

    func note(_ key: String) throws -> String {
      try XCTUnwrap((manifest["notes"] as? [String: Any])?[key] as? String, key)
    }

    func member(_ key: String) throws -> Member {
      let member = try XCTUnwrap(manifest[key] as? [String: Any], key)
      return Member(
        id: try XCTUnwrap(member["userId"] as? String), name: try XCTUnwrap(member["displayName"] as? String))
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(
        JSONSerialization.jsonObject(with: Data(contentsOf: handshake.appendingPathComponent(name)))
          as? [String: Any])
    }

    func write(_ name: String, _ payload: [String: Any]) throws {
      let data = try JSONSerialization.data(
        withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
      try data.write(to: handshake.appendingPathComponent(name), options: .atomic)
    }

    func wait(_ name: String, timeout: TimeInterval = 120) throws -> [String: Any] {
      let deadline = Date().addingTimeInterval(timeout)
      while !FileManager.default.fileExists(atPath: handshake.appendingPathComponent(name).path),
        Date() < deadline
      {
        Thread.sleep(forTimeInterval: 0.035)
      }
      return try read(name)
    }

    func screenshot(_ app: XCUIApplication, _ name: String) throws {
      try app.screenshot().pngRepresentation.write(
        to: evidence.appendingPathComponent(name), options: .atomic)
    }
  }

  private func element(_ id: String, _ app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }

  private func wait(_ id: String, _ app: XCUIApplication, timeout: TimeInterval = 20) -> XCUIElement {
    let control = element(id, app)
    XCTAssertTrue(control.waitForExistence(timeout: timeout), id + "\n" + app.debugDescription)
    return control
  }

  private func timestamp() -> Double { Date().timeIntervalSince1970 * 1000 }

  /// The time a condition first held, checked every 50 ms without XCTest's waiting delay.
  private func poll(seconds: TimeInterval, _ condition: () -> Bool) -> Double? {
    let deadline = Date().addingTimeInterval(seconds)
    repeat {
      if condition() { return timestamp() }
      Thread.sleep(forTimeInterval: 0.05)
    } while Date() < deadline
    return nil
  }

  private func number(_ step: Int) -> String { String(format: "%02d", step) }

  private func value(_ element: XCUIElement) -> String { (element.value as? String) ?? "" }

  @MainActor private func launch(_ context: Context) throws -> XCUIApplication {
    #if compiler(>=6.4)
      if #available(iOS 27, *) {
        let voiceOver = XCUIDevice.shared.voiceOverService
        if voiceOver.isEnabled { try voiceOver.disable() }
        XCTAssertFalse(voiceOver.isEnabled)
      }
    #endif
    let app = XCUIApplication()
    app.launchEnvironment["JOURNEY_SERVER_URL"] = try XCTUnwrap(context.fixture["serverURL"])
    app.launchArguments = ["-journey.palette", "forest"]
    app.launch()
    let account = app.textFields["auth.identifier"]
    let trips = app.staticTexts["我的旅程"]
    let itinerary = app.buttons["tab.itinerary"]
    let ready = XCTNSPredicateExpectation(
      predicate: NSPredicate { _, _ in account.exists || trips.exists || itinerary.exists },
      object: app)
    XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 60), .completed)
    if !itinerary.exists {
      if account.exists {
        account.tap()
        account.typeText(try XCTUnwrap(context.fixture["identifier"]))
        let password = app.secureTextFields["auth.password"]
        password.tap()
        password.typeText(try XCTUnwrap(context.fixture["password"]))
        app.buttons["auth.submit"].tap()
      }
      XCTAssertTrue(trips.waitForExistence(timeout: 30))
      let trip = app.buttons["trip.open." + (try XCTUnwrap(context.fixture["tripId"]))]
      for _ in 0..<12 {
        if trip.exists && trip.isHittable { break }
        app.swipeUp()
      }
      XCTAssertTrue(trip.isHittable)
      trip.tap()
    }
    return app
  }

  /// The board with all four notes fitted on screen and nothing selected here.
  @MainActor private func openBoard(_ context: Context, _ app: XCUIApplication) throws -> XCUIElement {
    wait("tab.board", app).tap()
    let stage = wait("board.stage", app)
    for key in ["A", "B", "C", "D"] { _ = wait("board.item." + (try context.note(key)), app, timeout: 30) }
    wait("board.zoom.fit", app).tap()
    stage.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.86)).tap()
    let handles = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH %@", "board.handle."))
    XCTAssertTrue(handles.firstMatch.waitForNonExistence(timeout: 8))
    return stage
  }

  @MainActor private func chooseTheme(_ scheme: String, _ app: XCUIApplication) throws {
    wait("settings.personal", app).tap()
    wait("settings.appearance", app).tap()
    let choice = wait("settings.theme." + scheme, app)
    choice.tap()
    let selected = XCTNSPredicateExpectation(
      predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
    XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
    app.navigationBars["外观"].buttons["BackButton"].tap()
    app.buttons["完成"].tap()
  }

  /// The zoom the app shows, 0.75 for 「75%」.
  private func zoom(_ app: XCUIApplication) throws -> Double {
    let text = value(wait("board.zoom.value", app)).filter { $0.isNumber || $0 == "." }
    return try XCTUnwrap(Double(text), "board.zoom.value") / 100
  }

  // MARK: - Interop

  @MainActor func testPresenceInterop() throws {
    let context = try Context()
    let app = try launch(context)
    let stage = try openBoard(context, app)
    let peer = try context.member("peer")
    let a = element("board.item." + (try context.note("A")), app)
    let b = element("board.item." + (try context.note("B")), app)
    let c = element("board.item." + (try context.note("C")), app)
    let d = element("board.item." + (try context.note("D")), app)
    let avatar = wait("board.peer.avatar." + peer.id, app)
    XCTAssertFalse(avatar.label.contains("正在看这块白板"), avatar.label)

    /// Web → iOS: say this app is watching, then time the first poll that shows the change.
    func observe(
      _ step: Int, _ name: String, extra: [String: Any] = [:], timeout: TimeInterval = 20,
      screenshot: String? = nil, until condition: () -> Bool, shown: () -> String
    ) throws -> Double {
      var watch = extra
      watch["name"] = name
      watch["at"] = timestamp()
      try context.write("native-watch-\(number(step)).json", watch)
      let observedAt = poll(seconds: timeout, condition)
      let text = shown()
      if let screenshot { try context.screenshot(app, screenshot) }
      let seen = try XCTUnwrap(observedAt, "\(name) did not show: \(text)\n\(app.debugDescription)")
      let update = try context.wait("web-step-\(number(step)).json", timeout: 60)
      let accepted = try XCTUnwrap(update["responseFinishedAt"] as? Double)
      let elapsed = seen - accepted
      try context.write(
        "native-observed-\(number(step)).json",
        ["name": name, "observedAt": seen, "elapsedMs": elapsed, "shown": text])
      return elapsed
    }
    func peerState(_ item: XCUIElement) -> String { value(item) + " | " + avatar.label }

    var elapsed: [Double] = []
    elapsed.append(
      try observe(1, "进入白板", until: { avatar.label.contains("正在看这块白板") }, shown: { avatar.label }))
    elapsed.append(
      try observe(
        2, "选中 A", screenshot: "ios-peer-selected.png",
        until: { value(a).contains("\(peer.name) 已选中") }, shown: { peerState(a) }))
    elapsed.append(
      try observe(
        3, "编辑 A", screenshot: "ios-peer-editing.png",
        until: { value(a).contains("\(peer.name) 正在编辑") }, shown: { peerState(a) }))
    elapsed.append(
      try observe(4, "取消选中", until: { !value(a).contains(peer.name) }, shown: { peerState(a) }))
    let origin = b.frame
    elapsed.append(
      try observe(
        5, "拖动 B 未松手", extra: ["scale": try zoom(app)], screenshot: "ios-peer-live.png",
        until: { max(abs(b.frame.minX - origin.minX), abs(b.frame.minY - origin.minY)) >= 20 },
        shown: { "\(origin) → \(b.frame) | \(value(b))" }))
    elapsed.append(
      try observe(
        6, "离开白板", screenshot: "ios-peer-left.png",
        until: { !avatar.label.contains("正在看这块白板") && !value(b).contains(peer.name) },
        shown: { peerState(b) }))
    elapsed.append(
      try observe(
        7, "另一台设备出现", until: { value(a).contains("\(peer.name) 已选中") }, shown: { peerState(a) }))
    for (index, time) in elapsed.enumerated() {
      XCTAssertLessThanOrEqual(time, 3000, "web → iOS step \(index + 1)")
    }
    // The device never sends again: the app drops it once it is more than 15 s old.
    let expired = try observe(
      8, "静默过期", timeout: 30, until: { !value(a).contains(peer.name) }, shown: { peerState(a) })
    XCTAssertGreaterThan(expired, 15000)
    XCTAssertLessThanOrEqual(expired, 21000)

    /// iOS → web: wait for the browser to watch, then act and leave the timing to it.
    func act(_ step: Int, _ name: String, _ action: () throws -> Void) throws {
      _ = try context.wait("web-watch-\(number(step)).json", timeout: 180)
      try context.write("native-step-\(number(step)).json", ["name": name, "startedAt": timestamp()])
      try action()
      let seen = try context.wait("web-observed-\(number(step)).json", timeout: 60)
      XCTAssertLessThanOrEqual(try XCTUnwrap(seen["elapsedMs"] as? Double), 3000, name)
    }
    try act(1, "选中 C") { c.tap() }
    try act(2, "编辑 C") {
      c.doubleTap()
      XCTAssertTrue(element("board.editor.save", app).waitForExistence(timeout: 10), app.debugDescription)
    }
    wait("board.editor.save", app).tap()
    XCTAssertTrue(element("board.editor.save", app).waitForNonExistence(timeout: 10))
    Thread.sleep(forTimeInterval: 0.5)
    try act(3, "取消选中") { stage.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.86)).tap() }
    d.tap()
    XCTAssertTrue(d.waitForSelected(timeout: 5), app.debugDescription)
    Thread.sleep(forTimeInterval: 0.6)
    try act(4, "拖动 D 未松手") {
      let start = d.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      start.press(
        forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 90, dy: 70)), withVelocity: .slow,
        thenHoldForDuration: 3.0)
    }
    try context.screenshot(app, "ios-native-dragged.png")
    try act(5, "离开白板") { wait("tab.itinerary", app).tap() }
    try context.write("native-complete.json", ["at": timestamp()])
  }

  // MARK: - Light and dark capture

  @MainActor func testCapturePresence() throws {
    let context = try Context()
    let app = try launch(context)
    let peer = try context.member("peer")
    let third = try context.member("third")
    var ready: [String: Any] = [:]
    for scheme in ["light", "dark"] {
      try chooseTheme(scheme, app)
      let stage = try openBoard(context, app)
      // 陈一舟 selects A and edits B from the runner; 林小满 has the board open in the browser.
      let a = element("board.item." + (try context.note("A")), app)
      let b = element("board.item." + (try context.note("B")), app)
      XCTAssertTrue(a.waitForValue(containing: "\(third.name) 已选中", timeout: 20), value(a))
      XCTAssertTrue(b.waitForValue(containing: "\(third.name) 正在编辑", timeout: 20), value(b))
      for member in [peer, third] {
        let avatar = wait("board.peer.avatar." + member.id, app)
        XCTAssertTrue(avatar.waitForLabel(containing: "正在看这块白板", timeout: 20), avatar.label)
      }
      Thread.sleep(forTimeInterval: 0.5)
      try context.screenshot(app, "ios-board-\(scheme)-full.png")
      func frame(_ rect: CGRect) -> [String: Double] {
        ["x": rect.minX, "y": rect.minY, "width": rect.width, "height": rect.height]
      }
      var items: [String: Any] = [:]
      for key in ["A", "B", "C", "D"] {
        let item = element("board.item." + (try context.note(key)), app).frame
        items[key] = ["midX": item.midX, "midY": item.midY]
      }
      ready = [
        "stage": frame(stage.frame.intersection(app.frame)), "screen": frame(app.frame),
        "zoom": value(wait("board.zoom.value", app)), "items": items,
      ]
    }
    // Stay on the board, so the browser shows this member's ring while it captures.
    try context.write("native-captured.json", ready)
    _ = try context.wait("web-captured.json", timeout: 600)
    try chooseTheme("light", app)
  }

  // MARK: - VoiceOver

  @MainActor func testVoiceOverReadsPresence() throws {
    #if compiler(>=6.4)
      guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
      let context = try Context()
      let app = try launch(context)
      _ = try openBoard(context, app)
      let peer = try context.member("peer")
      let a = element("board.item." + (try context.note("A")), app)
      let b = element("board.item." + (try context.note("B")), app)
      let c = element("board.item." + (try context.note("C")), app)
      // 林小满 selects A and edits B from the runner for the whole test.
      XCTAssertTrue(a.waitForValue(containing: "\(peer.name) 已选中", timeout: 20), value(a))
      XCTAssertTrue(b.waitForValue(containing: "\(peer.name) 正在编辑", timeout: 20), value(b))
      let avatar = wait("board.peer.avatar." + peer.id, app)
      XCTAssertTrue(avatar.waitForLabel(containing: "正在看这块白板", timeout: 20), avatar.label)

      let voiceOver = XCUIDevice.shared.voiceOverService
      var spoken: [String] = []
      var heard: [String: String] = [:]
      func record() throws {
        try context.write(
          "voiceover-speech.json", ["speech": spoken, "heard": heard, "enabled": voiceOver.isEnabled])
      }
      defer {
        try? record()
        try? voiceOver.disable()
      }
      try voiceOver.enable()
      /// Touches the control, as a VoiceOver user exploring the screen. Should the touch land on a
      /// neighbour, it swipes back, then on, until the phrase is read. (`moveOut` needs the Groups
      /// navigation style, which the simulator does not use.)
      func focus(_ control: XCUIElement, _ phrase: String) throws -> XCUICoordinate {
        let point = control.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        point.tap()
        var text = try voiceOver.currentSpeech().utterance
        spoken.append(text)
        for _ in 0..<12 where !text.contains(phrase) {
          let previous = try voiceOver.moveBackward().utterance
          spoken.append(previous)
          if previous == text { break }
          text = previous
        }
        for _ in 0..<32 where !text.contains(phrase) {
          let next = try voiceOver.moveForward().utterance
          spoken.append(next)
          if next == text { break }
          text = next
        }
        try record()
        XCTAssertTrue(text.contains(phrase), "VoiceOver did not read \(phrase): \(spoken.suffix(12))")
        heard[phrase] = text
        return point
      }
      _ = try focus(a, "\(peer.name) 已选中")
      _ = try focus(b, "\(peer.name) 正在编辑")
      _ = try focus(avatar, "\(peer.name) 正在看这块白板")
      let activatedAt = timestamp()
      let point = try focus(c, "本机选中 C")
      point.doubleTap()
      XCTAssertTrue(c.waitForSelected(timeout: 10), app.debugDescription)
      try record()
      try context.write("voiceover-flow.json", ["activatedAt": activatedAt, "heard": heard, "selected": c.identifier])
    #else
      throw XCTSkip("This compiler does not provide VoiceOver UI automation")
    #endif
  }
}

private extension XCUIElement {
  func waitForLabel(containing text: String, timeout: TimeInterval) -> Bool {
    let expectation = XCTNSPredicateExpectation(
      predicate: NSPredicate(format: "label CONTAINS %@", text), object: self)
    return XCTWaiter.wait(for: [expectation], timeout: timeout) == .completed
  }

  func waitForValue(containing text: String, timeout: TimeInterval) -> Bool {
    let expectation = XCTNSPredicateExpectation(
      predicate: NSPredicate { element, _ in
        ((element as? XCUIElement)?.value as? String)?.contains(text) == true
      }, object: self)
    return XCTWaiter.wait(for: [expectation], timeout: timeout) == .completed
  }

  func waitForSelected(timeout: TimeInterval) -> Bool {
    let expectation = XCTNSPredicateExpectation(
      predicate: NSPredicate(format: "selected == true"), object: self)
    return XCTWaiter.wait(for: [expectation], timeout: timeout) == .completed
  }
}
