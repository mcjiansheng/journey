import XCTest

/// B4 UI acceptance. Run through board-b4-ios-acceptance.mjs against a dedicated fixture.
final class BoardB4AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws {
    continueAfterFailure = false
  }

  struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let env = ProcessInfo.processInfo.environment
      guard let path = env["B4_EVIDENCE_DIR"], let json = env["JOURNEY_FIXTURE_JSON"] else {
        throw XCTSkip("Run mobile/tools/board-b4-ios-acceptance.mjs with a dedicated fixture")
      }
      evidence = URL(fileURLWithPath: path, isDirectory: true)
      fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: String])
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(JSONSerialization.jsonObject(
        with: Data(contentsOf: evidence.appendingPathComponent(name))) as? [String: Any])
    }

    func write(_ name: String, _ value: [String: Any]) throws {
      let data = try JSONSerialization.data(withJSONObject: value, options: [.prettyPrinted, .sortedKeys])
      try data.write(to: evidence.appendingPathComponent(name), options: .atomic)
    }

    func wait(_ name: String, timeout: TimeInterval = 60) throws -> [String: Any] {
      let deadline = Date().addingTimeInterval(timeout)
      let path = evidence.appendingPathComponent(name).path
      while !FileManager.default.fileExists(atPath: path), Date() < deadline {
        Thread.sleep(forTimeInterval: 0.05)
      }
      return try read(name)
    }
  }

  private func element(_ id: String, _ app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }

  @MainActor private func openBoard(_ context: Context) throws -> XCUIApplication {
#if compiler(>=6.4)
    if #available(iOS 27, *) {
      let voiceOver = XCUIDevice.shared.voiceOverService
      if voiceOver.isEnabled { try voiceOver.disable() }
      XCTAssertFalse(voiceOver.isEnabled, "VoiceOver must be off while opening the test trip")
    }
#endif
    let app = XCUIApplication()
    app.launchEnvironment["JOURNEY_SERVER_URL"] = try XCTUnwrap(context.fixture["serverURL"])
    app.launchArguments = ["-journey.palette", "forest"]
    app.launch()
    let account = app.textFields["auth.identifier"]
    let trip = app.buttons["trip.open." + (try XCTUnwrap(context.fixture["tripId"]))]
    let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
      account.exists || app.staticTexts["我的旅程"].exists || app.buttons["tab.itinerary"].exists
    }, object: app)
    XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 60), .completed)
    if !app.buttons["tab.itinerary"].exists {
      if account.exists {
        account.tap()
        account.typeText(try XCTUnwrap(context.fixture["identifier"]))
        app.secureTextFields["auth.password"].tap()
        app.secureTextFields["auth.password"].typeText(try XCTUnwrap(context.fixture["password"]))
        app.buttons["auth.submit"].tap()
      }
      XCTAssertTrue(app.staticTexts["我的旅程"].waitForExistence(timeout: 30))
      for _ in 0..<12 {
        if trip.exists && trip.isHittable { break }
        app.swipeUp()
      }
      XCTAssertTrue(trip.isHittable, "The seeded trip is missing from the entry list")
      trip.tap()
    }
    XCTAssertTrue(app.buttons["tab.board"].waitForExistence(timeout: 20))
    app.buttons["tab.board"].tap()
    XCTAssertTrue(element("board.stage", app).waitForExistence(timeout: 30))
    return app
  }

  private func openEditor(_ id: String, app: XCUIApplication) {
    let item = element("board.item." + id, app)
    XCTAssertTrue(item.waitForExistence(timeout: 15))
    item.tap()
    let edit = element("board.action.edit", app)
    if !edit.waitForExistence(timeout: 3) { item.tap() }
    XCTAssertTrue(edit.waitForExistence(timeout: 10), app.debugDescription)
    edit.tap()
    XCTAssertTrue(app.textViews.matching(identifier: "board.editor.text").firstMatch.waitForExistence(timeout: 10), app.debugDescription)
  }

  private func finishEditor(_ app: XCUIApplication) {
    let save = element("board.editor.save", app)
    XCTAssertTrue(save.waitForExistence(timeout: 10))
    save.tap()
    XCTAssertTrue(save.waitForNonExistence(timeout: 15))
  }

  private func selectTypedWord(_ editor: XCUIElement) {
    // Each timed edit types one ASCII word at the start of the first line.
    editor.coordinate(withNormalizedOffset: .zero)
      .withOffset(CGVector(dx: 29, dy: 25)).doubleTap()
  }

  @MainActor func testNativeRichTextEditsReachTheOpenWebBoard() throws {
    let context = try Context()
    let app = try openBoard(context)
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let noteID = try XCTUnwrap(ids["reference"])
    try context.write("native-ready.json", ["at": Date().timeIntervalSince1970 * 1000])
    _ = try context.wait("web-ready.json", timeout: 180)

    let actions = [
      ("粗体", "bold", "B4NativeBold"),
      ("字号与颜色", "large-red", "B4NativeLargeRed"),
      ("勾选清单", "checklist", "B4NativeChecklist"),
    ]
    var samples: [[String: Any]] = []
    for (index, action) in actions.enumerated() {
      let number = String(format: "%03d", index + 1)
      let text = action.2
      openEditor(noteID, app: app)
      let editor = app.textViews.matching(identifier: "board.editor.text").firstMatch
      editor.typeText(text)
      selectTypedWord(editor)
      switch action.1 {
      case "bold":
        element("board.note.format.bold", app).tap()
      case "large-red":
        element("board.note.format.l", app).tap()
        element("board.note.format.color", app).tap()
        element("board.note.color.red", app).tap()
      default:
        element("board.note.format.check", app).tap()
      }
      try context.write("native-step-\(number).json", [
        "objectId": noteID, "name": action.0, "text": text,
        "startedAt": Date().timeIntervalSince1970 * 1000,
      ])
      finishEditor(app)
      let observation = try context.wait("native-ack-\(number).json")
      XCTAssertEqual(observation["passed"] as? Bool, true, action.0)
      let elapsed = try XCTUnwrap(observation["elapsedMs"] as? Double)
      XCTAssertLessThanOrEqual(elapsed, 3000, action.0)
      samples.append(observation)
    }
    let toggleNumber = "004"
    try context.write("native-step-\(toggleNumber).json", [
      "objectId": noteID, "name": "画布勾选", "text": "B4NativeChecklist",
      "startedAt": Date().timeIntervalSince1970 * 1000,
    ])
    let checkbox = element("board.note.check.\(noteID).0", app)
    XCTAssertTrue(checkbox.waitForExistence(timeout: 10))
    checkbox.tap()
    let toggle = try context.wait("native-ack-\(toggleNumber).json")
    XCTAssertEqual(toggle["passed"] as? Bool, true, "Canvas checklist toggle")
    samples.append(toggle)
    try context.write("native-complete.json", ["count": samples.count])
  }

  @MainActor func testWebRichTextEditsReachTheOpenNativeBoard() throws {
    let context = try Context()
    let app = try openBoard(context)
    let ids = try XCTUnwrap(context.read("manifest.json")["ids"] as? [String: String])
    let noteID = try XCTUnwrap(ids["reference"])
    try context.write("native-receiver-ready.json", ["at": Date().timeIntervalSince1970 * 1000])
    var samples: [[String: Any]] = []
    for index in 1...3 {
      let number = String(format: "%03d", index)
      let command = try context.wait("web-step-\(number).json", timeout: 90)
      let text = try XCTUnwrap(command["text"] as? String)
      let item = element("board.item." + noteID, app)
      let rendered = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
      XCTAssertTrue(rendered.waitForExistence(timeout: 20), "Web rich-text change did not reach the open board")
      let observedAt = Date().timeIntervalSince1970 * 1000
      let value: [String: Any] = ["observedAt": observedAt, "text": text, "label": rendered.label]
      try context.write("web-observed-\(number).json", value)
      samples.append(value)
      XCTAssertTrue(item.exists)
    }
    try context.write("native-receiver-complete.json", ["count": samples.count])
  }

  @MainActor func testCaptureLightAndDarkBoard() throws {
    let context = try Context()
    let app = try openBoard(context)
    let manifest = try context.read("manifest.json")
    let referenceID = try XCTUnwrap((manifest["ids"] as? [String: String])?["reference"])
    for theme in ["light", "dark"] {
      app.buttons["settings.personal"].tap()
      app.buttons["settings.appearance"].tap()
      let choice = app.buttons["settings.theme." + theme]
      XCTAssertTrue(choice.waitForExistence(timeout: 10))
      choice.tap()
      let selected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
      XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
      app.navigationBars["外观"].buttons["BackButton"].tap()
      app.buttons["完成"].tap()
      XCTAssertTrue(element("board.stage", app).waitForExistence(timeout: 15))
      app.buttons["board.zoom.fit"].tap()
      if theme == "light" {
        let stage = element("board.stage", app).frame
        let reference = element("board.item." + referenceID, app)
        XCTAssertTrue(reference.waitForExistence(timeout: 15))
        let frame = reference.frame
        try context.write("b4-native-ready.json", [
          "stage": ["x": stage.minX, "y": stage.minY, "width": stage.width, "height": stage.height],
          "screen": ["width": app.frame.width, "height": app.frame.height],
          "referenceID": referenceID,
          "referenceFrame": ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height],
        ])
      }
      let image = app.screenshot().pngRepresentation
      try image.write(to: context.evidence.appendingPathComponent("b4-ios-board-\(theme)-full.png"), options: .atomic)
    }
    try context.write("capture-complete.json", ["themes": ["light", "dark"], "at": Date().timeIntervalSince1970 * 1000])
  }

  @MainActor func testVoiceOverCanEditAndToggleANoteChecklist() throws {
#if compiler(>=6.4)
    guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
    let context = try Context()
    let app = try openBoard(context)
    let voiceOver = XCUIDevice.shared.voiceOverService
    try voiceOver.enable()
    defer { try? voiceOver.disable() }
    XCTAssertTrue(voiceOver.isEnabled)
    var speech: [String] = []
    func focus(_ element: XCUIElement, speaking title: String) throws {
      let center = element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      center.tap()
      let spoken = try voiceOver.currentSpeech().utterance
      speech.append(spoken)
      if spoken.contains(title) { return }

      // A SwiftUI accessibility container can hold focus on its only child.
      speech.append(try voiceOver.moveOut().utterance)
      for _ in 0..<32 {
        let spoken = try voiceOver.moveForward().utterance
        speech.append(spoken)
        if spoken.contains(title) { return }
      }
      XCTFail("VoiceOver could not reach \(title). Last announcements: \(speech.suffix(10))")
    }
    let ids = try XCTUnwrap(context.read("manifest.json")["ids"] as? [String: String])
    let noteID = try XCTUnwrap(ids["second"])
    let note = element("board.item." + noteID, app)
    XCTAssertTrue(note.waitForExistence(timeout: 10))
    let label = note.label.split(separator: "，").last?.split(separator: "\n").first.map(String.init) ?? "便签"
    let gestureArea = element("board.stage", app).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.48))
    try focus(note, speaking: label)
    try rotorAction("编辑", start: gestureArea, gestureArea: gestureArea, voiceOver: voiceOver, speech: &speech)
    let editor = app.textViews.matching(identifier: "board.editor.text").firstMatch
    XCTAssertTrue(editor.waitForExistence(timeout: 10))
    editor.typeText("B4VoiceOverText")
    try focus(element("board.note.format.check", app), speaking: "勾选清单")
    gestureArea.doubleTap()
    try focus(element("board.editor.save", app), speaking: "完成")
    gestureArea.doubleTap()
    XCTAssertTrue(editor.waitForNonExistence(timeout: 10))
    let checklist = element("board.note.check.\(noteID).0", app)
    XCTAssertTrue(checklist.waitForExistence(timeout: 10))
    try focus(checklist, speaking: "B4VoiceOverText")
    gestureArea.doubleTap()
    let checked = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "已完成"), object: checklist)
    XCTAssertEqual(XCTWaiter.wait(for: [checked], timeout: 15), .completed)
    let attachment = XCTAttachment(string: speech.joined(separator: "\n"))
    attachment.name = "B4 VoiceOver 富文本编辑"
    attachment.lifetime = .keepAlways
    add(attachment)
#else
    throw XCTSkip("This compiler does not provide VoiceOver UI automation")
#endif
  }

#if compiler(>=6.4)
  @available(iOS 27, *)
  @MainActor private func rotorAction(
    _ action: String,
    start: XCUICoordinate,
    gestureArea: XCUICoordinate,
    voiceOver: XCUIVoiceOverService,
    speech: inout [String],
  ) throws {
    for _ in 0..<18 {
      start.press(forDuration: 0, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -96)))
      let spoken = try voiceOver.currentSpeech().utterance
      speech.append(spoken)
      if spoken.contains(action) {
        gestureArea.doubleTap()
        return
      }
    }
    XCTFail("VoiceOver could not run \(action)")
  }
#endif
}
