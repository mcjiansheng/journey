import XCTest

/// Run with mobile/tools/board-b3-ios-acceptance.mjs and its dedicated dev server.
final class BoardB3AcceptanceUITests: XCTestCase {
  struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let env = ProcessInfo.processInfo.environment
      guard let directory = env["B3_EVIDENCE_DIR"], let fixtureJSON = env["JOURNEY_FIXTURE_JSON"] else {
        throw XCTSkip("Run mobile/tools/board-b3-ios-acceptance.mjs with a dedicated fixture")
      }
      evidence = URL(fileURLWithPath: directory, isDirectory: true)
      fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(fixtureJSON.utf8)) as? [String: String])
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: evidence.appendingPathComponent(name))) as? [String: Any])
    }

    func write(_ name: String, _ value: [String: Any]) throws {
      try JSONSerialization.data(withJSONObject: value, options: [.prettyPrinted, .sortedKeys])
        .write(to: evidence.appendingPathComponent(name), options: .atomic)
    }

    func wait(_ name: String, timeout: TimeInterval = 45) throws -> [String: Any] {
      let deadline = Date().addingTimeInterval(timeout)
      let path = evidence.appendingPathComponent(name).path
      while !FileManager.default.fileExists(atPath: path), Date() < deadline {
        Thread.sleep(forTimeInterval: 0.05)
      }
      return try read(name)
    }
  }

  private var sequence = 0
  private func element(_ id: String, _ app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }
  private func button(_ id: String, _ app: XCUIApplication) -> XCUIElement { element(id, app) }

  func openBoard(_ context: Context) throws -> XCUIApplication {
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
    XCTAssertTrue(element("board.stage", app).waitForExistence(timeout: 30))
    return app
  }

  private func fill(_ field: XCUIElement, _ text: String, replacing old: String = "") {
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    field.tap()
    field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count) + text)
  }

  private func saveEditor(_ app: XCUIApplication) {
    let save = button("board.editor.save", app)
    XCTAssertTrue(save.waitForExistence(timeout: 10))
    save.tap()
    XCTAssertTrue(save.waitForNonExistence(timeout: 15))
  }

  @discardableResult private func step(
    _ context: Context, _ name: String, expected: [String: Any], action: () throws -> Void
  ) throws -> [String: Any] {
    sequence += 1
    let number = String(format: "%03d", sequence)
    var command = expected
    command["name"] = name
    command["sequence"] = sequence
    command["startedAt"] = Date().timeIntervalSince1970 * 1000
    try context.write("native-step-\(number).json", command)
    try action()
    let result = try context.wait("native-ack-\(number).json")
    XCTAssertEqual(result["passed"] as? Bool, true, name + ": " + (result["error"] as? String ?? ""))
    if let elapsed = result["elapsedMs"] as? Double {
      XCTAssertLessThanOrEqual(elapsed, 3000, name + " exceeded the SSE acceptance limit")
    }
    return result
  }

  private func showActions(_ id: String, in app: XCUIApplication) {
    let item = element("board.item." + id, app)
    XCTAssertTrue(item.waitForExistence(timeout: 15))
    let copy = button("board.action.copy", app)
    if copy.isHittable, item.isSelected { return }
    let center = item.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    center.tap()
    if !copy.waitForExistence(timeout: 2) { center.tap() }
    XCTAssertTrue(copy.waitForExistence(timeout: 10), app.debugDescription)
  }

  private func screenshot(_ name: String, app: XCUIApplication, context: Context) throws {
    try app.screenshot().pngRepresentation.write(to: context.evidence.appendingPathComponent(name), options: .atomic)
  }

  func testNativeEditingRoundtrip() throws {
    let context = try Context()
    let app = try openBoard(context)
    let manifest = try context.read("manifest.json")
    let seededIDs = try XCTUnwrap(manifest["ids"] as? [String: String])
    button("board.zoom.fit", app).tap()
    try context.write("native-observer-ready.json", ["at": Date().timeIntervalSince1970 * 1000])
    _ = try context.wait("web-observer-ready.json")

    let noteResult = try step(context, "新建并编辑便签", expected: ["kind": "patch", "contentType": "note", "text": "B3 iOS 便签"]) {
      button("board.tools.add", app).tap()
      button("board.add.note.yellow", app).tap()
      fill(element("board.editor.text", app), "B3 iOS 便签")
      saveEditor(app)
    }
    let note = try XCTUnwrap(noteResult["objectId"] as? String)
    let textResult = try step(context, "新建并编辑文字", expected: ["kind": "patch", "contentType": "text", "text": "B3 iOS 文字"]) {
      button("board.tools.text", app).tap()
      element("board.stage", app).coordinate(withNormalizedOffset: CGVector(dx: 0.64, dy: 0.4)).tap()
      fill(element("board.editor.text", app), "B3 iOS 文字")
      saveEditor(app)
    }
    let text = try XCTUnwrap(textResult["objectId"] as? String)
    let todoResult = try step(context, "新建并编辑待办", expected: ["kind": "patch", "contentType": "todo", "title": "B3 iOS 待办"]) {
      button("board.tools.add", app).tap()
      button("board.add.todo", app).tap()
      fill(element("board.editor.title", app), "B3 iOS 待办", replacing: "待办")
      fill(element("board.editor.todo.new", app), "带充电器")
      button("board.editor.todo.add", app).tap()
      saveEditor(app)
    }
    let todo = try XCTUnwrap(todoResult["objectId"] as? String)
    let sectionResult = try step(context, "新建并重命名分区", expected: ["kind": "patch", "contentType": "section", "title": "B3 iOS 分区"]) {
      button("board.tools.add", app).tap()
      button("board.add.section", app).tap()
      fill(element("board.editor.title", app), "B3 iOS 分区")
      saveEditor(app)
    }
    let section = try XCTUnwrap(sectionResult["objectId"] as? String)
    let emojiResult = try step(context, "新建表情", expected: ["kind": "create", "contentType": "emoji", "char": "😀"]) {
      button("board.tools.add", app).tap()
      button("board.add.emoji", app).tap()
      button("board.emoji.😀", app).tap()
    }
    let emoji = try XCTUnwrap(emojiResult["objectId"] as? String)
    try context.write("native-created.json", ["note": note, "text": text, "todo": todo, "section": section, "emoji": emoji])

    button("board.zoom.fit", app).tap()
    try step(context, "框选多选", expected: ["local": "marquee", "captureDelayMs": 1000, "screenshot": "ios-marquee.png"]) {
      button("board.tools.marquee", app).tap()
      let stage = element("board.stage", app)
      let start = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.08, dy: 0.16))
      let finish = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.86, dy: 0.72))
      start.press(forDuration: 0.1, thenDragTo: finish, withVelocity: .slow, thenHoldForDuration: 1.2)
      XCTAssertTrue(element("board.handle.se", app).exists)
    }
    let referenceID = try XCTUnwrap(seededIDs["reference"])
    let reference = element("board.item." + referenceID, app)
    let neighbor = element("board.item." + (try XCTUnwrap(seededIDs["text"])), app)
    let snapping = button("board.zoom.snap", app)
    if (snapping.value as? String) != "开" { snapping.tap() }
    element("board.stage", app).coordinate(withNormalizedOffset: CGVector(dx: 0.01, dy: 0.15)).tap()
    try step(context, "移动对齐参考线", expected: ["kind": "patch", "objectId": referenceID, "patchKey": "frame", "captureDelayMs": 2200, "screenshot": "ios-guides.png"]) {
      reference.tap()
      let start = reference.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      let dx = neighbor.frame.minX - reference.frame.minX
      start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: dx, dy: 0)), withVelocity: .slow, thenHoldForDuration: 3.0)
    }
    button("board.tools.more", app).tap()
    button("board.tools.selectAll", app).tap()
    try step(context, "整组等比缩放", expected: ["kind": "patch", "patchKey": "frame", "group": true]) {
      let handle = element("board.handle.se", app)
      XCTAssertTrue(handle.waitForExistence(timeout: 10))
      let start = handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: -18, dy: -18)))
    }
    try step(context, "整组旋转", expected: ["kind": "patch", "patchKey": "frame", "group": true]) {
      let handle = element("board.handle.rotate", app)
      XCTAssertTrue(handle.waitForExistence(timeout: 10))
      let start = handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 22, dy: 7)))
    }
    // Return the reference scene to its unrotated state before the single-item checks.
    try step(context, "撤销整组旋转", expected: ["kind": "patch", "patchKey": "frame", "group": true]) {
      button("board.tools.undo", app).tap()
    }
    try verifySingleItem(context, app: app, note: note)
  }

  func testNativeSingleEditingRoundtrip() throws {
    let context = try Context()
    let note = try XCTUnwrap(context.read("native-created.json")["note"] as? String)
    let app = try openBoard(context)
    sequence = Int(ProcessInfo.processInfo.environment["B3_NATIVE_AFTER"] ?? "") ?? 10
    try verifySingleItem(context, app: app, note: note)
  }

  private func verifySingleItem(_ context: Context, app: XCUIApplication, note: String) throws {
    let item = element("board.item." + note, app)
    if sequence < 11 {
      try step(context, "摆放单选验收对象", expected: ["local": "isolate-note", "objectId": note]) {}
    }
    button("board.zoom.fit", app).tap()
    if sequence < 12 {
      try step(context, "拖动便签", expected: ["kind": "patch", "objectId": note, "patchKey": "frame"]) {
        item.tap()
        let start = item.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 31, dy: 22)))
      }
    }
    if sequence < 13 {
      try step(context, "四角缩放", expected: ["kind": "patch", "objectId": note, "patchKey": "frame"]) {
        item.tap()
        let handle = element("board.handle.se", app)
        XCTAssertTrue(handle.waitForExistence(timeout: 10))
        let start = handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 23, dy: 19)))
      }
    }
    // Fitting puts this isolated note at the top. Pan from a blank region so
    // the rotation handle is below the floating toolbar.
    let stage = element("board.stage", app)
    let pan = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.24))
    pan.press(forDuration: 0.1, thenDragTo: pan.withOffset(CGVector(dx: 0, dy: 64)))
    item.tap()
    if sequence < 14 {
      try step(context, "旋转便签", expected: ["kind": "patch", "objectId": note, "patchKey": "frame"]) {
        let handle = element("board.handle.rotate", app)
        XCTAssertTrue(handle.waitForExistence(timeout: 10))
        let start = handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 27, dy: 12)))
      }
    }
    showActions(note, in: app)
    try screenshot("ios-selected.png", app: app, context: context)
    try step(context, "修改颜色", expected: ["kind": "patch", "objectId": note, "patchKey": "style", "style": ["color": "green"]]) {
      button("board.action.color", app).tap()
      button("board.color.green", app).tap()
    }
    showActions(note, in: app)
    try step(context, "修改样式", expected: ["kind": "patch", "objectId": note, "patchKey": "style", "style": ["variant": "lined"]]) {
      button("board.action.style", app).tap()
      button("board.variant.lined", app).tap()
    }
    for (action, name) in [("front", "置于顶层"), ("back", "置于底层")] {
      showActions(note, in: app)
      try step(context, name, expected: ["kind": "patch", "objectId": note, "patchKey": "z"]) {
        button("board.action." + action, app).tap()
      }
    }
    showActions(note, in: app)
    try step(context, "锁定", expected: ["kind": "patch", "objectId": note, "style": ["locked": true]]) {
      button("board.action.lock", app).tap()
    }
    XCTAssertTrue((item.value as? String ?? "").contains("锁定"))
    showActions(note, in: app)
    try step(context, "解锁", expected: ["kind": "patch", "objectId": note, "style": ["locked": false]]) {
      button("board.action.lock", app).tap()
    }
    showActions(note, in: app)
    let copyResult = try step(context, "复制一份", expected: ["kind": "create", "contentType": "note", "text": "B3 iOS 便签"]) {
      button("board.action.copy", app).tap()
    }
    let copy = try XCTUnwrap(copyResult["objectId"] as? String)
    showActions(copy, in: app)
    try step(context, "删除", expected: ["kind": "delete", "objectId": copy]) {
      button("board.action.delete", app).tap()
    }
    try step(context, "撤销删除", expected: ["kind": "restore", "objectId": copy]) {
      button("board.tools.undo", app).tap()
    }
    try step(context, "重做删除", expected: ["kind": "delete", "objectId": copy]) {
      button("board.tools.redo", app).tap()
    }
    button("board.tools.more", app).tap()
    button("board.tools.deletions", app).tap()
    try screenshot("ios-recent-deletions.png", app: app, context: context)
    try step(context, "从最近删除恢复", expected: ["kind": "restore", "objectId": copy]) {
      button("board.deleted.restore." + copy, app).tap()
    }
    if app.buttons["完成"].exists { app.buttons["完成"].tap() }
    try context.write("native-complete.json", ["at": Date().timeIntervalSince1970 * 1000, "steps": sequence])
  }

  func testReceiveWebChangesWhileBoardStaysOpen() throws {
    let context = try Context()
    let app = try openBoard(context)
    button("board.zoom.fit", app).tap()
    try context.write("native-receiver-ready.json", ["at": Date().timeIntervalSince1970 * 1000])
    for index in 1...3 {
      let number = String(format: "%03d", index)
      let command = try context.wait("web-step-\(number).json", timeout: 90)
      let text = try XCTUnwrap(command["text"] as? String)
      let rendered = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
      XCTAssertTrue(rendered.waitForExistence(timeout: 15), "Web edit did not reach the already-open native board")
      try context.write("web-observed-\(number).json", ["observedAt": Date().timeIntervalSince1970 * 1000, "text": text, "label": rendered.label])
    }
    try screenshot("ios-web-updated.png", app: app, context: context)
    try context.write("native-receiver-complete.json", ["at": Date().timeIntervalSince1970 * 1000])
  }

  private func chooseTheme(_ theme: String, app: XCUIApplication) {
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
  }

  func testCaptureComparisonScene() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let referenceID = try XCTUnwrap(manifest["referenceID"] as? String)
    let app = try openBoard(context)
    chooseTheme("light", app: app)
    button("board.zoom.fit", app).tap()
    let stage = element("board.stage", app).frame
    let reference = element("board.item." + referenceID, app)
    XCTAssertTrue(reference.waitForExistence(timeout: 15))
    let referenceFrame = reference.frame
    try context.write("native-ready.json", [
      "stage": ["x": stage.minX, "y": stage.minY, "width": stage.width, "height": stage.height],
      "screen": ["width": app.frame.width, "height": app.frame.height],
      "referenceID": referenceID,
      "referenceFrame": ["x": referenceFrame.minX, "y": referenceFrame.minY, "width": referenceFrame.width, "height": referenceFrame.height],
    ])
    try screenshot("ios-board-light-full.png", app: app, context: context)
    chooseTheme("dark", app: app)
    button("board.zoom.fit", app).tap()
    try screenshot("ios-board-dark-full.png", app: app, context: context)
    try context.write("native-capture-complete.json", ["at": Date().timeIntervalSince1970 * 1000])
  }

  func testReceiveWebFunctionalChangesWhileBoardStaysOpen() throws {
    let context = try Context()
    let app = try openBoard(context)
    button("board.zoom.fit", app).tap()
    try context.write("native-functional-ready.json", ["at": Date().timeIntervalSince1970 * 1000])
    var index = Int(ProcessInfo.processInfo.environment["B3_FUNCTIONAL_START_INDEX"] ?? "1") ?? 1
    while true {
      let number = String(format: "%03d", index)
      let commandName = "web-functional-step-\(number).json"
      let deadline = Date().addingTimeInterval(120)
      while !FileManager.default.fileExists(atPath: context.evidence.appendingPathComponent(commandName).path) {
        if FileManager.default.fileExists(atPath: context.evidence.appendingPathComponent("web-functional-complete.json").path) {
          try context.write("native-functional-complete.json", ["at": Date().timeIntervalSince1970 * 1000, "steps": index - 1])
          return
        }
        XCTAssertLessThan(Date(), deadline)
        Thread.sleep(forTimeInterval: 0.05)
      }
      let command = try context.read(commandName)
      let id = try XCTUnwrap(command["objectId"] as? String)
      let name = try XCTUnwrap(command["name"] as? String)
      let item = element("board.item." + id, app)
      if command["deleted"] as? Bool == true {
        XCTAssertTrue(item.waitForNonExistence(timeout: 15), name)
      } else {
        button("board.zoom.fit", app).tap()
        XCTAssertTrue(item.waitForExistence(timeout: 15), name)
        if let text = command["text"] as? String, !text.isEmpty {
          let match = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in item.label.contains(text) }, object: item)
          XCTAssertEqual(XCTWaiter.wait(for: [match], timeout: 15), .completed, name)
        }
        if let locked = command["locked"] as? Bool {
          let match = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            (item.value as? String ?? "").contains("锁定") == locked
          }, object: item)
          XCTAssertEqual(XCTWaiter.wait(for: [match], timeout: 15), .completed, name)
        }
        let objects = try XCTUnwrap(command["items"] as? [[String: Any]])
        let target = try XCTUnwrap(objects.first { ($0["id"] as? String) == id })
        let expectedFrame = try XCTUnwrap(target["frame"] as? [String: Any])
        let frames = objects.filter { ($0["state"] as? String) == "active" }.compactMap { $0["frame"] as? [String: Any] }
        func fieldNumber(_ value: [String: Any], _ key: String) -> Double { (value[key] as? NSNumber)?.doubleValue ?? 0 }
        let minX = try XCTUnwrap(frames.map { fieldNumber($0, "x") }.min())
        let minY = try XCTUnwrap(frames.map { fieldNumber($0, "y") }.min())
        let maxX = try XCTUnwrap(frames.map { fieldNumber($0, "x") + fieldNumber($0, "w") }.max())
        let maxY = try XCTUnwrap(frames.map { fieldNumber($0, "y") + fieldNumber($0, "h") }.max())
        let stage = element("board.stage", app).frame
        let width = Double(stage.width), height = Double(stage.height)
        let padding = width < 640 ? 32.0 : 90.0
        let k = min(0.8, max(0.2, min(max(100, width - padding * 2) / (maxX - minX), max(100, height - 210) / (maxY - minY))))
        let vx = width / 2 - (minX + maxX) / 2 * k
        let vy = 70 + (height - 210) / 2 - (minY + maxY) / 2 * k
        let w = fieldNumber(expectedFrame, "w"), h = fieldNumber(expectedFrame, "h")
        let rotation = fieldNumber(expectedFrame, "rotation") * .pi / 180
        let rw = abs(cos(rotation)) * w + abs(sin(rotation)) * h
        let rh = abs(sin(rotation)) * w + abs(cos(rotation)) * h
        let cx = Double(stage.minX) + vx + (fieldNumber(expectedFrame, "x") + w / 2) * k
        let cy = Double(stage.minY) + vy + (fieldNumber(expectedFrame, "y") + h / 2) * k
        let expected = CGRect(x: cx - rw * k / 2, y: cy - rh * k / 2, width: rw * k, height: rh * k)
        // Fit again after the new SSE state, so a change of the content bounds
        // uses the same current object set as the expected viewport above.
        button("board.zoom.fit", app).tap()
        let content = try XCTUnwrap(target["content"] as? [String: Any])
        let type = content["type"] as? String ?? ""
        let useSelection = ["text", "emoji", "section"].contains(type)
        let cornerOffsets: [(String, Double, Double)] = [("nw", -w / 2, -h / 2), ("ne", w / 2, -h / 2),
                                                         ("sw", -w / 2, h / 2), ("se", w / 2, h / 2)]
        let corners = cornerOffsets.map { anchor, dx, dy in
          (anchor, CGPoint(x: cx + (dx * cos(rotation) - dy * sin(rotation)) * k,
                           y: cy + (dx * sin(rotation) + dy * cos(rotation)) * k))
        }
        if useSelection {
          if type == "section", let corner = corners.first?.1 {
            app.coordinate(withNormalizedOffset: .zero)
              .withOffset(CGVector(dx: corner.x + 2, dy: corner.y + 2)).tap()
          } else { item.tap() }
        }
        let geometry = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
          if useSelection {
            return item.isSelected && corners.allSatisfy { anchor, expected in
              let handle = self.element("board.handle." + anchor, app)
              return handle.exists && abs(handle.frame.midX - expected.x) < 3 && abs(handle.frame.midY - expected.y) < 3
            }
          }
          let actual = item.frame
          return abs(actual.midX - expected.midX) < 3 && abs(actual.midY - expected.midY) < 3
            && abs(actual.width - expected.width) < 3 && abs(actual.height - expected.height) < 3
        }, object: item)
        let result = XCTWaiter.wait(for: [geometry], timeout: 15)
        let actual = item.frame
        let handles = corners.map { anchor, expected -> [String: Any] in
          let handle = element("board.handle." + anchor, app)
          return ["anchor": anchor, "expected": ["x": expected.x, "y": expected.y],
                  "actual": ["x": handle.exists ? handle.frame.midX : -1, "y": handle.exists ? handle.frame.midY : -1]]
        }
        try context.write("web-functional-geometry-\(number).json", ["type": type, "selectionHandles": useSelection,
          "stage": ["x": stage.minX, "y": stage.minY, "width": stage.width, "height": stage.height],
          "expected": ["x": expected.minX, "y": expected.minY, "width": expected.width, "height": expected.height],
          "actualAX": ["x": actual.minX, "y": actual.minY, "width": actual.width, "height": actual.height],
          "handles": handles, "passed": result == .completed])
        XCTAssertEqual(result, .completed, name + " frame")
      }
      let observedAt = Date().timeIntervalSince1970 * 1000
      try screenshot("ios-web-functional-\(number).png", app: app, context: context)
      let frame = item.exists ? item.frame : .zero
      try context.write("web-functional-observed-\(number).json", ["observedAt": observedAt, "name": name,
        "objectId": id, "exists": item.exists, "label": item.exists ? item.label : "",
        "frame": ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height]])
      index += 1
    }
  }
}
