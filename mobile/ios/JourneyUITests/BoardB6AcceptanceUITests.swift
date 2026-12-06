import UIKit
import XCTest

final class BoardB6AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws { continueAfterFailure = false }

  private struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      guard let directory = environment["B6_EVIDENCE_DIR"],
        let data = environment["JOURNEY_FIXTURE_JSON"]
      else {
        throw XCTSkip("Run board-b6-ios-acceptance.mjs with a dedicated 4362 fixture")
      }
      evidence = URL(fileURLWithPath: directory, isDirectory: true)
      fixture = try XCTUnwrap(
        JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: String])
    }

    func read(_ name: String) throws -> [String: Any] {
      try XCTUnwrap(
        JSONSerialization.jsonObject(with: Data(contentsOf: evidence.appendingPathComponent(name)))
          as? [String: Any])
    }

    func write(_ name: String, _ payload: [String: Any]) throws {
      let data = try JSONSerialization.data(
        withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
      try data.write(to: evidence.appendingPathComponent(name), options: .atomic)
    }

    func wait(_ name: String, timeout: TimeInterval = 120) throws -> [String: Any] {
      let deadline = Date().addingTimeInterval(timeout)
      while !FileManager.default.fileExists(atPath: evidence.appendingPathComponent(name).path),
        Date() < deadline
      {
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
    let ready = XCTNSPredicateExpectation(
      predicate: NSPredicate { _, _ in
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

  private func coordinates(_ frame: CGRect) -> [String: Double] {
    ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height]
  }

  private func objectIDs(_ app: XCUIApplication) -> Set<String> {
    let objects = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH %@", "board.item."))
    return Set(objects.allElementsBoundByIndex.map(\.identifier))
  }

  private func stagePoint(_ stage: XCUIElement, _ x: CGFloat, _ y: CGFloat) -> XCUICoordinate {
    stage.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y))
  }

  private func tool(_ id: String, in app: XCUIApplication) {
    let button = element("board.tools." + id, app)
    for _ in 0..<5 {
      if button.exists && button.isHittable { break }
      let previous = element("board.tools.select", app)
      if previous.exists { previous.swipeLeft() } else { app.swipeLeft() }
    }
    XCTAssertTrue(button.isHittable, app.debugDescription)
    button.tap()
  }

  private func drag(_ stage: XCUIElement, from: CGPoint, to: CGPoint) {
    stagePoint(stage, from.x, from.y).press(
      forDuration: 0.08, thenDragTo: stagePoint(stage, to.x, to.y))
  }

  @MainActor func testNativeDrawingAppearsOnWeb() throws {
    let context = try Context()
    let app = try openBoard(context)
    wait("board.zoom.fit", app).tap()
    let stage = wait("board.stage", app)
    let reference = try XCTUnwrap(
      (try context.read("manifest.json")["ids"] as? [String: String])?["pen-default"])
    _ = wait("board.item." + reference, app)
    try context.write("native-ready.json", ["at": timestamp()])
    _ = try context.wait("web-ready.json", timeout: 180)
    var penID: String?
    for step in 1...3 {
      let number = String(format: "%03d", step)
      if step < 3 {
        let drawingTool = step == 1 ? "pen" : "highlighter"
        tool(drawingTool, in: app)
        wait("board.drawing.color." + (step == 1 ? "red" : "blue"), app).tap()
        if step == 1 { wait("board.drawing.size.4", app).tap() }
        try context.write(
          "native-step-\(number).json",
          ["kind": "create", "tool": drawingTool, "startedAt": timestamp()])
        let y: CGFloat = step == 1 ? 0.64 : 0.75
        drag(stage, from: CGPoint(x: 0.12, y: y), to: CGPoint(x: 0.48, y: y + 0.006))
      } else {
        tool("eraser", in: app)
        try context.write(
          "native-step-\(number).json",
          ["kind": "delete", "objectId": try XCTUnwrap(penID), "startedAt": timestamp()])
        stagePoint(stage, 0.27, 0.643).tap()
      }
      let result = try context.wait("native-ack-\(number).json")
      if step == 1 { penID = result["objectId"] as? String }
      XCTAssertLessThanOrEqual(try XCTUnwrap(result["elapsedMs"] as? Double), 3000)
    }
    try context.write("native-complete.json", ["count": 3])
  }

  @MainActor func testWebDrawingAppearsOnNative() throws {
    let context = try Context()
    let app = try openBoard(context)
    wait("board.zoom.fit", app).tap()
    let reference = try XCTUnwrap(
      (try context.read("manifest.json")["ids"] as? [String: String])?["pen-default"])
    _ = wait("board.item." + reference, app)
    try context.write("native-receiver-ready.json", ["at": timestamp()])
    for step in 1...3 {
      let number = String(format: "%03d", step)
      let update = try context.wait("web-step-\(number).json", timeout: 180)
      let id = try XCTUnwrap(update["objectId"] as? String)
      let deleting = update["kind"] as? String == "delete"
      let object = element("board.item." + id, app)
      let deadline = Date().addingTimeInterval(8)
      var observedAt: Double?
      repeat {
        if object.exists != deleting {
          observedAt = timestamp()
          break
        }
        Thread.sleep(forTimeInterval: 0.06)
      } while Date() < deadline
      let observed = try XCTUnwrap(observedAt, app.debugDescription)
      try context.write(
        "web-observed-\(number).json",
        [
          "objectId": id, "observedAt": observed, "absent": deleting,
          "label": deleting ? "" : object.label,
        ])
      XCTAssertLessThanOrEqual(
        max(0, observed - (try XCTUnwrap(update["responseFinishedAt"] as? Double))), 3000)
    }
    try context.write("native-receiver-complete.json", ["count": 3])
  }

  @MainActor func testDrawingToolsAndUndo() throws {
    let context = try Context()
    let app = try openBoard(context)
    let stage = wait("board.stage", app)
    wait("board.zoom.fit", app).tap()
    let startedAt = timestamp()
    let original = objectIDs(app)
    let ids = try XCTUnwrap(try context.read("manifest.json")["ids"] as? [String: String])
    let lockedID = try XCTUnwrap(ids["locked"])
    let coveredID = try XCTUnwrap(ids["covered"])
    let noteID = try XCTUnwrap(ids["note"])
    let locked = wait("board.item." + lockedID, app)
    for drawingTool in ["pen", "highlighter"] {
      tool(drawingTool, in: app)
      drag(stage, from: CGPoint(x: 0.12, y: 0.59), to: CGPoint(x: 0.5, y: 0.59))
      let added = XCTNSPredicateExpectation(
        predicate: NSPredicate { _, _ in
          self.objectIDs(app).subtracting(original).count >= (drawingTool == "pen" ? 1 : 2)
        }, object: app)
      XCTAssertEqual(XCTWaiter.wait(for: [added], timeout: 15), .completed)
    }
    let created = objectIDs(app).subtracting(original)
    XCTAssertEqual(created.count, 2)
    tool("eraser", in: app)
    stagePoint(stage, 0.3, 0.59).tap()
    for id in created { XCTAssertTrue(element(id, app).waitForNonExistence(timeout: 15)) }
    wait("board.tools.undo", app).tap()
    for id in created { _ = wait(id, app) }
    wait("board.tools.redo", app).tap()
    for id in created { XCTAssertTrue(element(id, app).waitForNonExistence(timeout: 15)) }
    let lockedCenter = locked.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    lockedCenter.tap()
    XCTAssertTrue(locked.exists)

    let covered = wait("board.item." + coveredID, app)
    let note = wait("board.item." + noteID, app)
    let coveredPoint = covered.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.4))
    XCTAssertTrue(note.frame.contains(coveredPoint.screenPoint))
    coveredPoint.tap()
    XCTAssertTrue(covered.waitForNonExistence(timeout: 15))
    XCTAssertTrue(note.exists)
    wait("board.tools.undo", app).tap()
    _ = wait("board.item." + coveredID, app)

    tool("pen", in: app)
    let beforePinch = objectIDs(app)
    let zoom = wait("board.zoom.value", app)
    let beforeZoom = try XCTUnwrap(zoom.value as? String)
    stage.pinch(withScale: 1.15, velocity: 1)
    let afterZoom = try XCTUnwrap(zoom.value as? String)
    XCTAssertNotEqual(beforeZoom, afterZoom)
    XCTAssertEqual(objectIDs(app), beforePinch)
    try context.write(
      "native-actions.json",
      [
        "startedAt": startedAt,
        "erasedIDs": created.map { String($0.dropFirst("board.item.".count)) },
        "lockedID": lockedID, "coveredID": coveredID, "noteID": noteID,
        "groupUndo": true, "groupRedo": true, "zoomBeforePinch": beforeZoom, "zoomAfterPinch": afterZoom,
      ])
  }

  @MainActor func testCaptureDrawingComparison() throws {
    let context = try Context()
    let app = try openBoard(context)
    let ids = try XCTUnwrap(try context.read("manifest.json")["ids"] as? [String: String])
    for scheme in ["light", "dark"] {
      wait("settings.personal", app).tap()
      wait("settings.appearance", app).tap()
      let choice = wait("settings.theme." + scheme, app)
      choice.tap()
      let selected = XCTNSPredicateExpectation(
        predicate: NSPredicate(format: "selected == true AND enabled == true"), object: choice)
      XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 15), .completed)
      app.navigationBars["外观"].buttons["BackButton"].tap()
      app.buttons["完成"].tap()
      tool("select", in: app)
      wait("board.zoom.fit", app).tap()
      let stage = wait("board.stage", app)
      stagePoint(stage, 0.88, 0.82).tap()
      for id in ids.values { _ = wait("board.item." + id, app) }
      let handles = app.descendants(matching: .any).matching(
        NSPredicate(format: "identifier BEGINSWITH %@", "board.handle."))
      XCTAssertTrue(handles.firstMatch.waitForNonExistence(timeout: 8))
      if scheme == "light" {
        try context.write(
          "native-ready.json",
          [
            "stage": coordinates(stage.frame.intersection(app.frame)),
            "screen": coordinates(app.frame),
          ])
      }
      try app.screenshot().pngRepresentation.write(
        to: context.evidence.appendingPathComponent("ios-board-\(scheme)-full.png"),
        options: .atomic)
    }
  }

  @MainActor func testVoiceOverCanDrawWithPoints() throws {
    #if compiler(>=6.4)
      guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
      let context = try Context()
      let app = try openBoard(context)
      let voiceOver = XCUIDevice.shared.voiceOverService
      var spoken: [String] = []
      var completed: [String] = []
      defer {
        try? context.write(
          "voiceover-speech.json",
          ["speech": spoken, "completed": completed, "enabled": voiceOver.isEnabled])
        try? voiceOver.disable()
      }
      try voiceOver.enable()
      func activate(_ id: String, phrase: String) throws {
        let control = wait(id, app)
        let point = control.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        point.tap()
        var text = try voiceOver.currentSpeech().utterance
        spoken.append(text)
        for _ in 0..<36 {
          if text.contains(phrase) { break }
          let next = try voiceOver.moveForward().utterance
          spoken.append(next)
          if next == text, next.contains("缩放到 100%") { break }
          text = next
        }
        try context.write(
          "voiceover-speech.json",
          ["speech": spoken, "completed": completed, "enabled": voiceOver.isEnabled])
        XCTAssertTrue(
          text.contains(phrase), "VoiceOver did not reach \(phrase): \(spoken.suffix(8))")
        point.doubleTap()
        completed.append(id)
      }
      try activate("board.tools.pen", phrase: "画笔")
      try activate("board.drawing.color.red", phrase: "红")
      try activate("board.drawing.size.4", phrase: "4")
      let original = objectIDs(app)
      try activate("board.drawing.points", phrase: "逐点")
      try activate("board.drawing.point.mark", phrase: "添加点")
      try activate("board.drawing.point.right", phrase: "向右")
      try activate("board.drawing.point.mark", phrase: "添加点")
      try activate("board.drawing.point.finish", phrase: "完成")
      let added = app.descendants(matching: .any).matching(
        NSPredicate(
          format: "identifier BEGINSWITH %@ AND NOT(identifier IN %@)", "board.item.",
          Array(original))
      ).firstMatch
      XCTAssertTrue(added.waitForExistence(timeout: 20), app.debugDescription)
      let id = added.identifier
      try context.write(
        "voiceover-drawing.json", ["objectIdentifier": id, "completed": completed])
      try activate("board.tools.eraser", phrase: "橡皮")
      try activate(id, phrase: "笔迹")
      XCTAssertTrue(element(id, app).waitForNonExistence(timeout: 20), app.debugDescription)
      try activate("board.tools.undo", phrase: "撤销")
      XCTAssertTrue(element(id, app).waitForExistence(timeout: 20), app.debugDescription)
      try context.write(
        "voiceover-eraser.json", ["objectIdentifier": id, "completed": completed])
    #else
      throw XCTSkip("This compiler does not provide VoiceOver UI automation")
    #endif
  }
}
