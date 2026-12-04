import XCTest

final class BoardB7AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws { continueAfterFailure = false }

  private struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      guard let directory = environment["B7_EVIDENCE_DIR"], let data = environment["JOURNEY_FIXTURE_JSON"] else {
        throw XCTSkip("Run board-b7-ios-acceptance.mjs with a dedicated 4372 fixture")
      }
      evidence = URL(fileURLWithPath: directory, isDirectory: true)
      fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: String])
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: evidence.appendingPathComponent(name))) as? [String: Any])
    }

    func write(_ name: String, _ payload: [String: Any]) throws {
      let data = try JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
      try data.write(to: evidence.appendingPathComponent(name), options: .atomic)
    }

    func wait(_ name: String, timeout: TimeInterval = 120) throws -> [String: Any] {
      let deadline = Date().addingTimeInterval(timeout)
      while !FileManager.default.fileExists(atPath: evidence.appendingPathComponent(name).path), Date() < deadline {
        Thread.sleep(forTimeInterval: 0.035)
      }
      return try read(name)
    }
  }

  private func element(_ id: String, _ app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }

  private func wait(_ id: String, _ app: XCUIApplication) -> XCUIElement {
    let control = element(id, app)
    XCTAssertTrue(control.waitForExistence(timeout: 20), id)
    return control
  }

  @MainActor private func openBoard(_ context: Context) throws -> XCUIApplication {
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
    let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
      account.exists || trips.exists || itinerary.exists
    }, object: app)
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
      let tripID = try XCTUnwrap(context.fixture["tripId"])
      let trip = app.buttons["trip.open." + tripID]
      for _ in 0..<12 {
        if trip.exists && trip.isHittable { break }
        app.swipeUp()
      }
      XCTAssertTrue(trip.isHittable)
      trip.tap()
    }
    wait("tab.board", app).tap()
    _ = wait("board.stage", app)
    return app
  }

  private func timestamp() -> Double { Date().timeIntervalSince1970 * 1000 }

  @MainActor func testNativeWidgetsAppearOnWeb() throws {
    let context = try Context()
    let app = try openBoard(context)
    try context.write("native-ready.json", ["at": timestamp()])
    _ = try context.wait("web-ready.json", timeout: 180)
    for (index, kind) in ["countdown", "clock", "expense"].enumerated() {
      wait("board.tools.add", app).tap()
      wait("board.add.widgets", app).tap()
      let choice = element("board.widget.add." + kind + ".S", app)
      XCTAssertTrue(app.navigationBars["小组件"].waitForExistence(timeout: 10))
      for _ in 0..<4 {
        if choice.exists && choice.isHittable, choice.frame.maxY < app.frame.maxY - 40 { break }
        app.collectionViews.firstMatch.swipeUp()
      }
      XCTAssertTrue(choice.isHittable, kind)
      let number = String(format: "%03d", index + 1)
      try context.write("native-step-\(number).json", ["kind": kind, "startedAt": timestamp()])
      choice.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.5)).tap()
      XCTAssertTrue(choice.waitForNonExistence(timeout: 12), kind)
      let sample = try context.wait("native-ack-\(number).json")
      XCTAssertEqual(sample["kind"] as? String, kind)
      XCTAssertLessThanOrEqual(try XCTUnwrap(sample["elapsedMs"] as? Double), 3000)
    }
    try context.write("native-complete.json", ["count": 3])
  }

  @MainActor func testWebWidgetsAppearOnNative() throws {
    let context = try Context()
    let app = try openBoard(context)
    try context.write("native-receiver-ready.json", ["at": timestamp()])
    for index in 1...3 {
      let number = String(format: "%03d", index)
      let update = try context.wait("web-step-\(number).json", timeout: 180)
      let id = try XCTUnwrap(update["objectId"] as? String)
      let rendered = wait("board.item." + id, app)
      let observedAt = timestamp()
      let acceptedAt = try XCTUnwrap(update["responseFinishedAt"] as? Double)
      XCTAssertLessThanOrEqual(max(0, observedAt - acceptedAt), 3000)
      try context.write("web-observed-\(number).json", ["objectId": id, "observedAt": observedAt, "label": rendered.label])
    }
    try context.write("native-receiver-complete.json", ["count": 3])
  }

  @MainActor func testWidgetOpenResizeAndSchedule() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let placeID = try XCTUnwrap(ids["place"])
    let app = try openBoard(context)
    wait("board.zoom.fit", app).tap()
    let place = wait("board.item." + placeID, app)
    openActions(for: place, app: app)
    wait("board.action.open", app).tap()
    XCTAssertTrue(app.navigationBars["地点"].waitForExistence(timeout: 20))
    app.navigationBars["地点"].buttons["完成"].tap()
    wait("tab.board", app).tap()
    wait("board.zoom.fit", app).tap()

    let startedAt = timestamp()
    place.tap()
    let east = wait("board.handle.side-e", app)
    let direction: CGFloat = east.frame.midX < app.frame.width * 0.61 ? 1 : -1
    let handle = direction > 0 ? east : wait("board.handle.side-w", app)
    let start = handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    start.press(forDuration: 0.08, thenDragTo: start.withOffset(CGVector(dx: direction * 118, dy: 0)))
    openActions(for: place, app: app)
    wait("board.action.schedule", app).tap()
    wait("board.widget.schedule.undated", app).tap()
    XCTAssertTrue(element("board.widget.schedule.undated", app).waitForNonExistence(timeout: 20))
    try context.write("native-actions.json", ["objectId": placeID, "startedAt": startedAt, "destination": "map", "schedule": "undated"])
  }

  @MainActor func testMapOpensCleanlyFromTheTabAfterFollowingAWidget() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let placeID = try XCTUnwrap(ids["place"])
    let app = try openBoard(context)
    wait("board.zoom.fit", app).tap()
    openActions(for: wait("board.item." + placeID, app), app: app)
    wait("board.action.open", app).tap()
    let details = app.navigationBars["地点"]
    XCTAssertTrue(details.waitForExistence(timeout: 20))
    details.buttons["完成"].tap()
    wait("tab.board", app).tap()
    _ = wait("board.stage", app)
    wait("tab.map", app).tap()
    XCTAssertTrue(app.navigationBars["地图"].waitForExistence(timeout: 20))
    XCTAssertFalse(details.waitForExistence(timeout: 3), "Opening the map tab replayed the widget destination")

    wait("tab.board", app).tap()
    _ = wait("board.stage", app)
    openActions(for: wait("board.item." + placeID, app), app: app)
    wait("board.action.open", app).tap()
    XCTAssertTrue(details.waitForExistence(timeout: 20))
  }

  private func openActions(for item: XCUIElement, app: XCUIApplication) {
    guard !element("board.action.open", app).exists else { return }
    item.tap()
    if !element("board.action.open", app).waitForExistence(timeout: 3) { item.tap() }
    _ = wait("board.action.open", app)
  }

  @MainActor func testCaptureWidgetComparison() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let referenceID = try XCTUnwrap(manifest["referenceID"] as? String)
    let app = try openBoard(context)
    for scheme in ["light", "dark"] {
      wait("settings.personal", app).tap()
      wait("settings.appearance", app).tap()
      let choice = wait("settings.theme." + scheme, app)
      choice.tap()
      let selected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
      XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
      app.navigationBars["外观"].buttons["BackButton"].tap()
      app.buttons["完成"].tap()
      let stage = wait("board.stage", app)
      wait("board.zoom.fit", app).tap()
      let reference = wait("board.item." + referenceID, app)
      if scheme == "light" {
        func coordinates(_ frame: CGRect) -> [String: Double] {
          ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height]
        }
        try context.write("native-ready.json", [
          "stage": coordinates(stage.frame), "screen": coordinates(app.frame),
          "referenceID": referenceID, "referenceFrame": coordinates(reference.frame),
        ])
      }
      try app.screenshot().pngRepresentation.write(
        to: context.evidence.appendingPathComponent("ios-board-\(scheme)-full.png"), options: .atomic)
    }
  }

  @MainActor func testVoiceOverCanAddWidget() throws {
#if compiler(>=6.4)
    guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
    let context = try Context()
    let app = try openBoard(context)
    let voiceOver = XCUIDevice.shared.voiceOverService
    try voiceOver.enable()
    defer { try? voiceOver.disable() }
    var spoken: [String] = []
    defer { try? context.write("voiceover-speech.json", ["speech": spoken, "enabled": voiceOver.isEnabled]) }
    func activate(_ id: String, phrase: String) throws {
      let control = wait(id, app)
      let point = control.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      point.tap()
      var text = try voiceOver.currentSpeech().utterance
      spoken.append(text)
      for _ in 0..<30 where !text.contains(phrase) {
        text = try voiceOver.moveForward().utterance
        spoken.append(text)
      }
      XCTAssertTrue(text.contains(phrase), "VoiceOver did not reach \(phrase): \(spoken.suffix(8))")
      point.doubleTap()
    }
    try activate("board.tools.add", phrase: "贴纸")
    try activate("board.add.widgets", phrase: "小组件")
    try activate("board.widget.add.countdown.S", phrase: "倒计时")
    XCTAssertTrue(element("board.widget.add.countdown.S", app).waitForNonExistence(timeout: 20))
#else
    throw XCTSkip("This compiler does not provide VoiceOver UI automation")
#endif
  }
}
