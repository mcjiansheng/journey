import UIKit
import XCTest

/// B9 acceptance against a dedicated 4392 server, driven by
/// mobile/tools/board-b9-ios-acceptance.mjs: board switching and management, 贴到白板 from the
/// itinerary, map and ledger, the whole-board PNG export, and the light and dark captures.
final class BoardB9AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws { continueAfterFailure = false }

  private struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      guard let directory = environment["B9_EVIDENCE_DIR"],
        let data = environment["JOURNEY_FIXTURE_JSON"]
      else {
        throw XCTSkip("Run board-b9-ios-acceptance.mjs with a dedicated 4392 fixture")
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

    func manifest(_ key: String) throws -> String {
      try XCTUnwrap(try read("manifest.json")[key] as? String, key)
    }

    func write(_ name: String, _ payload: [String: Any]) throws {
      let data = try JSONSerialization.data(
        withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
      try data.write(to: evidence.appendingPathComponent(name), options: .atomic)
    }

    /// The object id of the first change the dedicated server accepted after `since` (ms) whose
    /// operation matches, from the receipts it writes beside the evidence.
    func receipt(
      since: Double, timeout: TimeInterval = 20, _ match: ([String: Any]) -> Bool
    ) throws -> String {
      let receipts = ProcessInfo.processInfo.environment["B9_RECEIPTS"].map(URL.init(fileURLWithPath:))
        ?? evidence.appendingPathComponent("receipts.jsonl")
      let deadline = Date().addingTimeInterval(timeout)
      repeat {
        let text = (try? String(contentsOf: receipts, encoding: .utf8)) ?? ""
        for line in text.split(separator: "\n") {
          guard let row = try? JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any],
            row["status"] as? Int == 200,
            (row["receipt"] as? [String: Any])?["changed"] as? Bool == true,
            ((row["responseFinishedAt"] as? NSNumber)?.doubleValue ?? 0) >= since,
            let operation = row["operation"] as? [String: Any], match(operation),
            let id = operation["objectId"] as? String
          else { continue }
          return id
        }
        Thread.sleep(forTimeInterval: 0.1)
      } while Date() < deadline
      return try XCTUnwrap(String?.none, "No accepted receipt matched after \(since)")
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

  @MainActor private func openBoard(_ context: Context, boardID: String? = nil) throws -> XCUIApplication {
    let app = try launch(context)
    wait("tab.board", app).tap()
    _ = wait("board.stage", app)
    if let boardID { switchBoard(to: boardID, app) }
    return app
  }

  // MARK: - Switcher

  private func openSwitcher(_ app: XCUIApplication) {
    let switcher = wait("board.switcher", app)
    for _ in 0..<3 {
      switcher.tap()
      if element("board.create", app).waitForExistence(timeout: 4) { return }
    }
    XCTFail("The board switcher did not open\n" + app.debugDescription)
  }

  private func closeMenu(_ app: XCUIApplication) {
    guard element("board.create", app).exists else { return }
    app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6)).tap()
    _ = element("board.create", app).waitForNonExistence(timeout: 4)
  }

  private func switcherTitle(_ app: XCUIApplication) -> String {
    let label = element("board.switcher", app).label
    return label.replacingOccurrences(of: "当前白板：", with: "")
      .replacingOccurrences(of: "，切换或管理白板", with: "")
  }

  private func switchBoard(to boardID: String, _ app: XCUIApplication) {
    openSwitcher(app)
    let row = wait("board.switch." + boardID, app)
    if row.isSelected {
      closeMenu(app)
    } else {
      row.tap()
    }
    _ = wait("board.stage", app)
  }

  private func confirmDelete(_ app: XCUIApplication) {
    let byID = element("board.delete.confirm", app)
    if byID.waitForExistence(timeout: 5) {
      byID.tap()
      return
    }
    let button = app.sheets.buttons["删除"].exists ? app.sheets.buttons["删除"] : app.buttons["删除"].firstMatch
    XCTAssertTrue(button.waitForExistence(timeout: 5), app.debugDescription)
    button.tap()
  }

  private func rename(_ title: String, _ app: XCUIApplication) {
    let field = wait("board.rename.title", app)
    field.tap()
    field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20))
    field.typeText(title)
  }

  // MARK: - 贴到白板 entrypoints

  private func openPin(_ kind: String, _ context: Context, _ app: XCUIApplication) throws -> XCUIElement {
    switch kind {
    case "activity":
      wait("tab.itinerary", app).tap()
      let activity = try context.manifest("activity")
      let more = wait("object.more." + activity, app)
      for _ in 0..<6 where !more.isHittable { app.swipeUp() }
      more.tap()
      return wait("board.pin.activity." + activity, app)
    case "day":
      wait("tab.itinerary", app).tap()
      wait("itinerary.dayActions", app).tap()
      return wait("board.pin.day." + (try context.manifest("day")), app)
    case "place":
      wait("tab.map", app).tap()
      let title = try context.manifest("favoriteTitle")
      let pin = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", title)).firstMatch
      XCTAssertTrue(pin.waitForExistence(timeout: 30), app.debugDescription)
      pin.tap()
      let favorite = element("board.pin.favorite." + (try context.manifest("favorite")), app)
      if !favorite.waitForExistence(timeout: 5), app.navigationBars["收藏地点"].exists {
        app.collectionViews.buttons.firstMatch.tap()
      }
      XCTAssertTrue(favorite.waitForExistence(timeout: 20), app.debugDescription)
      return favorite
    default:
      wait("tab.ledger", app).tap()
      return wait("board.pin.expense", app)
    }
  }

  // MARK: - iOS → Web

  @MainActor func testNativeChangesAppearOnWeb() throws {
    let context = try Context()
    let app = try openBoard(context, boardID: "default-board")
    let comparison = try XCTUnwrap(try context.read("manifest.json")["comparisonIDs"] as? [String])
    for id in comparison { _ = wait("board.item." + id, app) }
    try context.write("native-ready.json", ["at": timestamp()])
    _ = try context.wait("web-ready.json", timeout: 180)
    let target = try XCTUnwrap(try context.read("pin-target-native.json")["title"] as? String)

    var pins: [[String: Any]] = []
    for (index, kind) in ["activity", "day", "place", "expense"].enumerated() {
      let step = index + 1
      let control = try openPin(kind, context, app)
      try context.write("native-step-\(number(step)).json", ["kind": kind, "startedAt": timestamp()])
      control.tap()
      let notice = element("board.pin.notice", app).waitForExistence(timeout: 5)
      let ack = try context.wait("native-ack-\(number(step)).json")
      let objectID = try XCTUnwrap(ack["objectId"] as? String)
      _ = wait("board.stage", app)
      _ = wait("board.item." + objectID, app)
      XCTAssertEqual(switcherTitle(app), target)
      XCTAssertLessThanOrEqual(try XCTUnwrap(ack["elapsedMs"] as? Double), 3000)
      pins.append(["kind": kind, "objectId": objectID, "notice": notice])
    }

    // 新建：the rename sheet opens on the new board.
    openSwitcher(app)
    try context.write("native-step-05.json", ["kind": "create", "startedAt": timestamp()])
    wait("board.create", app).tap()
    let created = try context.wait("native-ack-05.json")
    let boardID = try XCTUnwrap(created["objectId"] as? String)
    rename("B9 原生白板", app)
    try context.write("native-step-06.json", ["kind": "patch", "startedAt": timestamp()])
    wait("board.rename.save", app).tap()
    _ = try context.wait("native-ack-06.json")
    XCTAssertTrue(
      element("board.switcher", app).waitForLabel(containing: "B9 原生白板", timeout: 10),
      app.debugDescription)
    try context.screenshot(app, "ios-created-board.png")

    openSwitcher(app)
    XCTAssertTrue(wait("board.switch." + boardID, app).isSelected)
    try context.screenshot(app, "ios-switcher-menu.png")
    wait("board.delete", app).tap()
    try context.screenshot(app, "ios-delete-confirm.png")
    try context.write("native-step-07.json", ["kind": "delete", "startedAt": timestamp()])
    confirmDelete(app)
    _ = try context.wait("native-ack-07.json")
    XCTAssertTrue(element("board.switcher", app).waitForLabel(notContaining: "B9 原生白板", timeout: 10))
    let neighbour = switcherTitle(app)

    openSwitcher(app)
    wait("board.deletions", app).tap()
    let restore = wait("board.deleted.restore." + boardID, app)
    try context.screenshot(app, "ios-recent-deletions.png")
    try context.write("native-step-08.json", ["kind": "restore", "startedAt": timestamp()])
    restore.tap()
    _ = try context.wait("native-ack-08.json")
    XCTAssertTrue(element("board.switcher", app).waitForLabel(containing: "B9 原生白板", timeout: 10))
    try context.write(
      "native-complete.json",
      ["pins": pins, "boardId": boardID, "neighbourAfterDelete": neighbour, "count": 8])
  }

  // MARK: - Web → iOS

  @MainActor func testWebChangesAppearOnNative() throws {
    let context = try Context()
    // The web pins to the first active board in snapshot order; the runner names it.
    let target = try context.read("pin-target-receive.json")
    let app = try openBoard(context, boardID: try XCTUnwrap(target["boardId"] as? String))
    XCTAssertEqual(switcherTitle(app), try XCTUnwrap(target["title"] as? String))
    try context.write("native-receiver-ready.json", ["at": timestamp()])

    func observed(_ step: Int, _ payload: [String: Any], since update: [String: Any]) throws {
      var result = payload
      result["observedAt"] = result["observedAt"] ?? timestamp()
      try context.write("web-observed-\(number(step)).json", result)
      let observedAt = try XCTUnwrap(result["observedAt"] as? Double)
      let accepted = try XCTUnwrap(update["responseFinishedAt"] as? Double)
      XCTAssertLessThanOrEqual(max(0, observedAt - accepted), 3000, "\(update)")
    }

    for step in 1...3 {
      let update = try context.wait("web-step-\(number(step)).json", timeout: 180)
      let id = try XCTUnwrap(update["objectId"] as? String)
      let object = element("board.item." + id, app)
      let seen = poll(seconds: 8) { object.exists }
      try observed(step, ["objectId": id, "observedAt": try XCTUnwrap(seen, app.debugDescription),
                          "label": object.label], since: update)
    }

    // The web creates a board while the switcher is open: the new row appears in place.
    openSwitcher(app)
    try context.write("native-menu-open.json", ["at": timestamp()])
    let created = try context.wait("web-step-04.json", timeout: 180)
    let boardID = try XCTUnwrap(created["objectId"] as? String)
    let row = element("board.switch." + boardID, app)
    var listed = poll(seconds: 3) { row.exists }
    var reopened = 0
    while listed == nil && reopened < 5 {
      // A menu that does not refresh while open is checked by opening it again.
      closeMenu(app)
      openSwitcher(app)
      reopened += 1
      listed = poll(seconds: 1) { row.exists }
    }
    try observed(4, ["objectId": boardID, "observedAt": try XCTUnwrap(listed, app.debugDescription),
                     "label": row.label, "reopened": reopened], since: created)
    row.tap()
    _ = wait("board.stage", app)
    try context.write("native-opened-web-board.json", ["boardId": boardID, "title": switcherTitle(app)])

    let switcher = element("board.switcher", app)
    let renamed = try context.wait("web-step-05.json", timeout: 180)
    let title = try XCTUnwrap(renamed["title"] as? String)
    let shown = poll(seconds: 8) { switcher.label.contains(title) }
    try observed(5, ["objectId": boardID, "observedAt": try XCTUnwrap(shown, switcher.label),
                     "label": switcherTitle(app)], since: renamed)

    let deleted = try context.wait("web-step-06.json", timeout: 180)
    let left = poll(seconds: 8) { !switcher.label.contains(title) }
    try observed(6, ["objectId": boardID, "observedAt": try XCTUnwrap(left, switcher.label),
                     "label": switcherTitle(app)], since: deleted)
    openSwitcher(app)
    XCTAssertFalse(element("board.switch." + boardID, app).exists)
    wait("board.deletions", app).tap()
    _ = wait("board.deleted.restore." + boardID, app)
    try context.screenshot(app, "ios-web-deleted-board.png")
    wait("board.deletions.done", app).tap()
  }

  // MARK: - Export

  @MainActor func testExportTheBoardAndSaveToPhotos() throws {
    let context = try Context()
    let app = try launch(context)
    let exportBoard = try context.manifest("exportBoardID")
    let exportIDs = try XCTUnwrap(try context.read("manifest.json")["exportIDs"] as? [String])
    for scheme in ["light", "dark"] {
      try chooseTheme(scheme, app)
      wait("tab.board", app).tap()
      _ = wait("board.stage", app)
      switchBoard(to: exportBoard, app)
      // The board's items arrive in one response. Even at the 20% minimum zoom a phone shows
      // only the middle of this 2810-point-wide board, and items off screen are not in the
      // accessibility tree, so wait for any of them; verify-export checks every one in the PNG.
      let loaded = poll(seconds: 20) {
        exportIDs.contains { self.element("board.item." + $0, app).exists }
      }
      XCTAssertNotNil(loaded, "The 「导出验收」 items did not load\n" + app.debugDescription)
      openSwitcher(app)
      try context.screenshot(app, "ios-switcher-\(scheme).png")
      let export = wait("board.export", app)
      XCTAssertTrue(export.isEnabled)
      let startedAt = timestamp()
      export.tap()
      let sheet = app.navigationBars["已导出为图片"]
      XCTAssertTrue(sheet.waitForExistence(timeout: 90), app.debugDescription)
      let finishedAt = timestamp()
      let size = wait("board.export.size", app).label
      let file = wait("board.export.file", app).label
      try context.screenshot(app, "ios-export-sheet-\(scheme).png")
      // The file name uses the device's local day, so the runner checks it in this time zone.
      try context.write(
        "native-export-\(scheme).json",
        [
          "startedAt": startedAt, "finishedAt": finishedAt, "size": size, "file": file,
          "timeZone": TimeZone.current.identifier,
        ])
      _ = try context.wait("export-pulled-\(scheme).json", timeout: 120)
      if scheme == "light" {
        let save = wait("board.export.save", app)
        save.tap()
        let saved = XCTNSPredicateExpectation(
          predicate: NSPredicate(format: "label CONTAINS %@", "已存入相册"), object: save)
        let result = XCTWaiter.wait(for: [saved], timeout: 20)
        let error = element("board.export.saveError", app)
        try context.screenshot(app, "ios-export-saved.png")
        XCTAssertEqual(result, .completed, error.exists ? error.label : app.debugDescription)
        try context.write("native-photos.json", ["label": save.label, "at": timestamp()])
      }
      wait("board.export.done", app).tap()
      XCTAssertTrue(sheet.waitForNonExistence(timeout: 10))
    }
    try chooseTheme("light", app)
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

  // MARK: - Light and dark capture

  @MainActor func testCapturePinnedWidgets() throws {
    let context = try Context()
    let app = try launch(context)
    let ids = try XCTUnwrap(try context.read("capture-manifest.json")["ids"] as? [String])
    for scheme in ["light", "dark"] {
      try chooseTheme(scheme, app)
      wait("tab.board", app).tap()
      _ = wait("board.stage", app)
      switchBoard(to: "default-board", app)
      wait("board.zoom.fit", app).tap()
      let stage = wait("board.stage", app)
      stage.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.86)).tap()
      for id in ids { _ = wait("board.item." + id, app) }
      let handles = app.descendants(matching: .any).matching(
        NSPredicate(format: "identifier BEGINSWITH %@", "board.handle."))
      XCTAssertTrue(handles.firstMatch.waitForNonExistence(timeout: 8))
      XCTAssertFalse(element("board.create", app).exists)
      if scheme == "light" {
        func coordinates(_ frame: CGRect) -> [String: Double] {
          ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height]
        }
        try context.write(
          "native-ready.json",
          ["stage": coordinates(stage.frame.intersection(app.frame)), "screen": coordinates(app.frame)])
      }
      try context.screenshot(app, "ios-board-\(scheme)-full.png")
    }
    try chooseTheme("light", app)
  }

  // MARK: - VoiceOver

  @MainActor func testVoiceOverManagesBoardsAndPins() throws {
    #if compiler(>=6.4)
      guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
      let context = try Context()
      let app = try openBoard(context, boardID: "default-board")
      let exportBoard = try context.manifest("exportBoardID")
      let voiceOver = XCUIDevice.shared.voiceOverService
      var spoken: [String] = []
      var completed: [String] = []
      func record() throws {
        try context.write(
          "voiceover-speech.json",
          ["speech": spoken, "completed": completed, "enabled": voiceOver.isEnabled])
      }
      defer {
        try? record()
        try? voiceOver.disable()
      }
      let started = timestamp()
      try context.write("voiceover-start.json", ["at": started])
      try voiceOver.enable()
      func activate(_ id: String, phrase: String) throws {
        try activate(wait(id, app), id: id, phrase: phrase)
      }
      func activate(_ control: XCUIElement, id: String, phrase: String) throws {
        let point = control.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        point.tap()
        var text = try voiceOver.currentSpeech().utterance
        spoken.append(text)
        for _ in 0..<24 {
          if text.contains(phrase) { break }
          let next = try voiceOver.moveForward().utterance
          spoken.append(next)
          if next == text { break }
          text = next
        }
        try record()
        XCTAssertTrue(text.contains(phrase), "VoiceOver did not reach \(phrase): \(spoken.suffix(8))")
        point.doubleTap()
        completed.append(id)
        try record()
      }
      try activate("board.switcher", phrase: "当前白板")
      try activate("board.create", phrase: "新建白板")
      _ = wait("board.rename.title", app)
      app.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + "读屏白板")
      try activate("board.rename.save", phrase: "保存")
      XCTAssertTrue(element("board.switcher", app).waitForLabel(containing: "读屏白板", timeout: 10))
      try activate("board.switcher", phrase: "读屏白板")
      let row = app.descendants(matching: .any).matching(
        NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@", "board.switch.", "读屏白板")
      ).firstMatch
      XCTAssertTrue(row.waitForExistence(timeout: 10), app.debugDescription)
      let created = row.identifier
      try context.write("voiceover-created.json", ["switchIdentifier": created, "completed": completed])
      try activate("board.delete", phrase: "删除当前白板")
      let confirm = element("board.delete.confirm", app).waitForExistence(timeout: 5)
        ? element("board.delete.confirm", app) : app.buttons["删除"].firstMatch
      try activate(confirm, id: "board.delete.confirm", phrase: "删除")
      XCTAssertTrue(element("board.switcher", app).waitForLabel(notContaining: "读屏白板", timeout: 10))
      try activate("board.switcher", phrase: "当前白板")
      try activate("board.deletions", phrase: "最近删除")
      let boardID = String(created.dropFirst("board.switch.".count))
      try activate("board.deleted.restore." + boardID, phrase: "恢复")
      XCTAssertTrue(element("board.switcher", app).waitForLabel(containing: "读屏白板", timeout: 10))
      try activate("board.switcher", phrase: "读屏白板")
      try activate("board.switch." + exportBoard, phrase: "导出验收")
      try activate("board.switcher", phrase: "导出验收")
      try activate("board.export", phrase: "导出为图片")
      XCTAssertTrue(app.navigationBars["已导出为图片"].waitForExistence(timeout: 90))
      try activate("board.export.done", phrase: "完成")
      try activate("tab.ledger", phrase: "费用")
      try activate("board.pin.expense", phrase: "贴到白板")
      _ = wait("board.stage", app)
      // The pin lands on the first active board by id, which can already hold other pins, so
      // find this pin by its server receipt and wait for that very item.
      let pinned = try context.receipt(since: started) { operation in
        let content = (operation["patch"] as? [String: Any])?["content"] as? [String: Any]
        return operation["objectType"] as? String == "boardItem" && operation["kind"] as? String == "create"
          && content?["kind"] as? String == "expense"
      }
      let added = wait("board.item." + pinned, app)
      try context.write(
        "voiceover-flow.json",
        [
          "createdBoard": boardID, "pinned": added.identifier,
          "board": element("board.switcher", app).label, "completed": completed, "at": timestamp(),
        ])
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

  func waitForLabel(notContaining text: String, timeout: TimeInterval) -> Bool {
    let expectation = XCTNSPredicateExpectation(
      predicate: NSPredicate(format: "NOT (label CONTAINS %@)", text), object: self)
    return XCTWaiter.wait(for: [expectation], timeout: timeout) == .completed
  }
}
