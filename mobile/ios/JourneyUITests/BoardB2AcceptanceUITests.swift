import XCTest

/// Runs with mobile/tools/b2-ios-acceptance.mjs against a dedicated local backend.
final class BoardB2AcceptanceUITests: XCTestCase {
  private struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      if environment["B2_EVIDENCE_DIR"] == nil && environment["JOURNEY_FIXTURE_JSON"] == nil {
        throw XCTSkip("Run mobile/tools/b2-ios-acceptance.mjs with a dedicated backend fixture")
      }
      evidence = URL(fileURLWithPath: try XCTUnwrap(environment["B2_EVIDENCE_DIR"]), isDirectory: true)
      let data = Data(try XCTUnwrap(environment["JOURNEY_FIXTURE_JSON"]).utf8)
      fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: String])
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: evidence.appendingPathComponent(name))) as? [String: Any])
    }

    func write(_ name: String, _ value: [String: Any]) throws {
      try JSONSerialization.data(withJSONObject: value, options: [.prettyPrinted, .sortedKeys])
        .write(to: evidence.appendingPathComponent(name), options: .atomic)
    }
  }

  private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }

  private func openBoard(_ context: Context) throws -> XCUIApplication {
    continueAfterFailure = false
    let app = XCUIApplication()
    app.launchEnvironment["JOURNEY_SERVER_URL"] = try XCTUnwrap(context.fixture["serverURL"])
    app.launchArguments = ["-journey.palette", "forest"]
    app.launch()
    let account = app.textFields["auth.identifier"]
    let trip = app.buttons["trip.open." + (try XCTUnwrap(context.fixture["tripId"]))]
    let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
      account.exists || trip.exists || app.buttons["tab.itinerary"].exists
    }, object: app)
    XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 60), .completed)
    if !app.buttons["tab.itinerary"].exists {
      if account.exists {
        account.tap()
        account.typeText(try XCTUnwrap(context.fixture["identifier"]))
        let password = app.secureTextFields["auth.password"]
        password.tap()
        password.typeText(try XCTUnwrap(context.fixture["password"]))
        app.buttons["auth.submit"].tap()
      }
      XCTAssertTrue(trip.waitForExistence(timeout: 30))
      trip.tap()
    }
    XCTAssertTrue(app.buttons["tab.board"].waitForExistence(timeout: 20))
    app.buttons["tab.board"].tap()
    XCTAssertTrue(element("board.stage", in: app).waitForExistence(timeout: 30))
    return app
  }

  private func chooseTheme(_ theme: String, in app: XCUIApplication) {
    app.buttons["settings.personal"].tap()
    XCTAssertTrue(app.buttons["settings.appearance"].waitForExistence(timeout: 10))
    app.buttons["settings.appearance"].tap()
    let choice = app.buttons["settings.theme." + theme]
    XCTAssertTrue(choice.waitForExistence(timeout: 10))
    choice.tap()
    let selected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
    XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
    app.navigationBars["外观"].buttons["BackButton"].tap()
    app.buttons["完成"].tap()
    XCTAssertTrue(element("board.stage", in: app).waitForExistence(timeout: 15))
  }

  func testCreateDefaultBoardFromNative() throws {
    let context = try Context()
    let app = try openBoard(context)
    XCTAssertTrue(app.staticTexts["白板上还没有内容"].waitForExistence(timeout: 20))
    try context.write("native-board-created.json", ["at": Date().timeIntervalSince1970, "boardID": "default-board"])
  }

  func testBoardWebChangesAndViewport() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let after = try XCTUnwrap(manifest["after"] as? String)
    let app = try openBoard(context)
    chooseTheme("light", in: app)
    for (name, id) in ids where name != "link" && name != "shape" {
      XCTAssertTrue(element("board.item." + id, in: app).waitForExistence(timeout: 30), "Missing board item " + id)
    }
    for name in ["link", "shape"] {
      XCTAssertFalse(element("board.item." + (try XCTUnwrap(ids[name])), in: app).exists)
    }
    XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "便签，写点什么")).firstMatch.exists)
    app.buttons["board.zoom.fit"].tap()
    let stage = element("board.stage", in: app)
    let frame = stage.frame
    XCTAssertLessThanOrEqual(frame.maxY, app.buttons["tab.board"].frame.minY)
    XCTAssertTrue(app.buttons["board.zoom.actual"].isHittable)
    let items = try XCTUnwrap(manifest["items"] as? [[String: Any]])
    let frames = items.filter { ($0["state"] as? String) != "deleted" }.compactMap { $0["frame"] as? [String: Any] }
    func number(_ object: [String: Any], _ key: String) -> Double { (object[key] as? NSNumber)?.doubleValue ?? 0 }
    let x0 = try XCTUnwrap(frames.map { number($0, "x") }.min())
    let y0 = try XCTUnwrap(frames.map { number($0, "y") }.min())
    let x1 = try XCTUnwrap(frames.map { number($0, "x") + number($0, "w") }.max())
    let y1 = try XCTUnwrap(frames.map { number($0, "y") + number($0, "h") }.max())
    let width = Double(frame.width), height = Double(frame.height)
    let pad = width < 640 ? 32.0 : 90.0
    let k = min(0.8, max(0.2, min(max(100, width - 2 * pad) / (x1 - x0), max(100, height - 210) / (y1 - y0))))
    XCTAssertEqual(app.buttons["board.zoom.value"].value as? String, String(Int((k * 100).rounded())) + "%")
    let view: [String: Any] = [
      "x": width / 2 - (x0 + x1) / 2 * k,
      "y": 70 + (height - 210) / 2 - (y0 + y1) / 2 * k,
      "k": k,
    ]
    try context.write("native-ready.json", [
      "stage": ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height],
      "screen": ["width": app.frame.width, "height": app.frame.height], "view": view,
      "at": Date().timeIntervalSince1970,
    ])
    let updated = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", after)).firstMatch
    XCTAssertTrue(updated.waitForExistence(timeout: 180), "Web text did not appear while the board remained open")
    try context.write("native-updated.json", ["at": Date().timeIntervalSince1970, "text": after])
    let completed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
      FileManager.default.fileExists(atPath: context.evidence.appendingPathComponent("complete.json").path)
    }, object: nil)
    XCTAssertEqual(XCTWaiter.wait(for: [completed], timeout: 240), .completed)

    let zoom = app.buttons["board.zoom.value"]
    let fitted = try XCTUnwrap(zoom.value as? String)
    zoom.tap()
    XCTAssertEqual(zoom.value as? String, "80%")
    zoom.tap()
    XCTAssertEqual(zoom.value as? String, fitted)
    app.buttons["board.zoom.actual"].tap()
    XCTAssertEqual(zoom.value as? String, "100%")
    app.buttons["board.zoom.in"].tap()
    XCTAssertEqual(zoom.value as? String, "120%")
    app.buttons["tab.itinerary"].tap()
    app.buttons["tab.board"].tap()
    XCTAssertTrue(stage.waitForExistence(timeout: 15))
    XCTAssertEqual(zoom.value as? String, "120%")
    let screenshot = XCTAttachment(screenshot: app.screenshot())
    screenshot.name = "ios-board-viewport-return"
    screenshot.lifetime = .keepAlways
    add(screenshot)
    app.buttons["board.zoom.fit"].tap()
    XCTAssertEqual(zoom.value as? String, fitted)
    let note = element("board.item." + (try XCTUnwrap(ids["note"])), in: app)
    let left = note.frame.midX
    let start = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.45, dy: 0.15))
    let finish = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.61, dy: 0.17))
    start.press(forDuration: 0.12, thenDragTo: finish)
    XCTAssertGreaterThan(note.frame.midX - left, 24)
    stage.pinch(withScale: 1.6, velocity: 1)
    XCTAssertNotEqual(zoom.value as? String, fitted)
    app.buttons["board.zoom.fit"].tap()
    try context.write("native-viewport-passed.json", ["at": Date().timeIntervalSince1970, "fit": fitted])
  }

  func testDarkBoardAfterSelectingDarkAppearance() throws {
    let context = try Context()
    let app = try openBoard(context)
    chooseTheme("dark", in: app)
    app.buttons["board.zoom.fit"].tap()
    let ready = try context.read("native-ready.json")
    let expected = try XCTUnwrap(ready["stage"] as? [String: NSNumber])
    let stage = element("board.stage", in: app).frame
    XCTAssertEqual(stage.width, try XCTUnwrap(expected["width"]).doubleValue, accuracy: 0.1)
    XCTAssertEqual(stage.height, try XCTUnwrap(expected["height"]).doubleValue, accuracy: 0.1)
    try app.screenshot().pngRepresentation.write(to: context.evidence.appendingPathComponent("ios-board-dark-full.png"), options: .atomic)
    try context.write("native-dark-passed.json", ["at": Date().timeIntervalSince1970])
  }

  func testReducedMotionPlaysOneGIFCycle() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let items = try XCTUnwrap(manifest["items"] as? [[String: Any]])
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let gif = try XCTUnwrap(items.first { ($0["id"] as? String) == ids["gif"] })
    let content = try XCTUnwrap(gif["content"] as? [String: Any])
    let asset = try XCTUnwrap(content["assetId"] as? String)
    let app = try openBoard(context)
    app.buttons["board.zoom.fit"].tap()

    func chooseMotion(_ value: String) {
      app.buttons["settings.personal"].tap()
      app.buttons["辅助功能"].tap()
      let choice = app.buttons[value]
      XCTAssertTrue(choice.waitForExistence(timeout: 10))
      choice.tap()
      let selected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
      XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
      app.navigationBars["辅助功能"].buttons["BackButton"].tap()
      app.buttons["完成"].tap()
      XCTAssertTrue(element("board.stage", in: app).waitForExistence(timeout: 15))
    }

    chooseMotion("开")
    let play = app.buttons["board.gif.play." + asset]
    XCTAssertTrue(play.waitForExistence(timeout: 15))
    try app.screenshot().pngRepresentation.write(to: context.evidence.appendingPathComponent("ios-gif-reduced-still-full.png"))
    play.tap()
    XCTAssertTrue(play.waitForNonExistence(timeout: 5))
    try app.screenshot().pngRepresentation.write(to: context.evidence.appendingPathComponent("ios-gif-reduced-playing-full.png"))
    XCTAssertTrue(play.waitForExistence(timeout: 10))
    try app.screenshot().pngRepresentation.write(to: context.evidence.appendingPathComponent("ios-gif-reduced-returned-full.png"))
    try context.write("native-reduced-motion-passed.json", ["at": Date().timeIntervalSince1970, "assetID": asset])
    chooseMotion("跟随系统")
  }

}
