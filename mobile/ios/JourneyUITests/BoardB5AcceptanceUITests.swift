import UIKit
import XCTest

final class BoardB5AcceptanceUITests: XCTestCase {
  override func setUpWithError() throws { continueAfterFailure = false }

  private struct Context {
    let evidence: URL
    let fixture: [String: String]

    init() throws {
      let environment = ProcessInfo.processInfo.environment
      guard let directory = environment["B5_EVIDENCE_DIR"], let data = environment["JOURNEY_FIXTURE_JSON"] else {
        throw XCTSkip("Run board-b5-ios-acceptance.mjs with a dedicated 4352 fixture")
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

  private func photoPoints(_ app: XCUIApplication, context: Context) throws -> [CGPoint] {
    let grid = app.descendants(matching: .image).matching(identifier: "PXGGridLayout-Info")
    if grid.firstMatch.waitForExistence(timeout: 32) {
      return grid.allElementsBoundByIndex.filter { $0.frame.intersects(app.frame) }
        .map { CGPoint(x: $0.frame.midX, y: $0.frame.midY) }
    }

    let tree = app.debugDescription
    try tree.write(to: context.evidence.appendingPathComponent("photos-picker-hierarchy.txt"),
                   atomically: true, encoding: .utf8)
    // Photos runs out of process. Some simulator versions expose the grid only in the snapshot.
    let pattern = #"Image, .*[{][{](-?[0-9.]+), (-?[0-9.]+)[}], [{]([0-9.]+), ([0-9.]+)[}][}], identifier: 'PXGGridLayout-Info'"#
    let regex = try NSRegularExpression(pattern: pattern)
    return regex.matches(in: tree, range: NSRange(tree.startIndex..., in: tree)).compactMap { match in
      let values = (1...4).compactMap { index -> Double? in
        guard let range = Range(match.range(at: index), in: tree) else { return nil }
        return Double(tree[range])
      }
      guard values.count == 4 else { return nil }
      let frame = CGRect(x: values[0], y: values[1], width: values[2], height: values[3])
      guard frame.intersects(app.frame), frame.width > 25, frame.height > 25 else { return nil }
      return CGPoint(x: frame.midX, y: frame.midY)
    }
  }

  private func at(_ point: CGPoint, in app: XCUIApplication) -> XCUICoordinate {
    app.coordinate(withNormalizedOffset: .zero)
      .withOffset(CGVector(dx: point.x - app.frame.minX, dy: point.y - app.frame.minY))
  }

  private func photoDone(_ app: XCUIApplication) -> XCUIElement {
    let identified = app.buttons.matching(identifier: "Add").firstMatch
    if identified.exists { return identified }
    return app.buttons.matching(NSPredicate(
      format: "label IN %@ OR label BEGINSWITH %@",
      ["Add", "添加", "加入", "新增", "完成", "选取"], "添加")).firstMatch
  }

  private func selectPhotos(_ count: Int, offset: Int = 0, app: XCUIApplication, context: Context,
                            beforeDone: () throws -> Void = {}) throws {
    let points = try photoPoints(app, context: context)
    XCTAssertGreaterThanOrEqual(points.count, count + offset, app.debugDescription)
    for point in points.dropFirst(offset).prefix(count) { at(point, in: app).tap() }
    try app.debugDescription.write(to: context.evidence.appendingPathComponent("photos-selection-hierarchy.txt"),
                                   atomically: true, encoding: .utf8)
    let done = photoDone(app)
    XCTAssertTrue(done.waitForExistence(timeout: 10), app.debugDescription)
    try beforeDone()
    done.tap()
    XCTAssertTrue(done.waitForNonExistence(timeout: 20))
  }

  private func choosePhotos(_ app: XCUIApplication) {
    wait("board.tools.upload", app).tap()
    let source = app.buttons["从相册选择"]
    XCTAssertTrue(source.waitForExistence(timeout: 12), app.debugDescription)
    source.tap()
  }

  @MainActor func testNativeMediaAppearsOnWeb() throws {
    let context = try Context()
    let app = try openBoard(context)
    try context.write("native-ready.json", ["at": timestamp(), "cameraAvailable": UIImagePickerController.isSourceTypeAvailable(.camera)])
    _ = try context.wait("web-ready.json", timeout: 180)
    for (index, type) in ["image", "gallery", "image"].enumerated() {
      if type == "gallery" {
        wait("board.tools.add", app).tap()
        let gallery = element("board.add.gallery", app)
        for _ in 0..<4 {
          if gallery.exists && gallery.isHittable { break }
          app.collectionViews.firstMatch.swipeUp()
        }
        XCTAssertTrue(gallery.isHittable, app.debugDescription)
        gallery.tap()
      } else {
        choosePhotos(app)
      }
      let number = String(format: "%03d", index + 1)
      try selectPhotos(type == "gallery" ? 2 : 1, offset: index == 2 ? 2 : 0, app: app, context: context) {
        try context.write("native-step-\(number).json", ["type": type, "startedAt": timestamp()])
      }
      let sample = try context.wait("native-ack-\(number).json")
      XCTAssertEqual(sample["type"] as? String, type)
      XCTAssertLessThanOrEqual(try XCTUnwrap(sample["elapsedMs"] as? Double), 3000)
    }
    try context.write("native-complete.json", ["count": 3])
  }

  @MainActor func testWebMediaAppearsOnNative() throws {
    let context = try Context()
    let app = try openBoard(context)
    let manifest = try context.read("manifest.json")
    let referenceID = try XCTUnwrap((manifest["ids"] as? [String: String])?["picture"])
    let reference = element("board.item." + referenceID, app).descendants(matching: .image).firstMatch
    XCTAssertTrue(reference.waitForExistence(timeout: 20))
    try context.write("native-receiver-ready.json", ["at": timestamp(), "referenceObjectId": referenceID])
    for index in 1...3 {
      let number = String(format: "%03d", index)
      let update = try context.wait("web-step-\(number).json", timeout: 180)
      let id = try XCTUnwrap(update["objectId"] as? String)
      let assetID = try XCTUnwrap(update["assetId"] as? String)
      let object = element("board.item." + id, app)
      let rendered = update["type"] as? String == "gallery"
        ? element("board.asset.ready." + assetID, app) : object.descendants(matching: .image).firstMatch
      let deadline = Date().addingTimeInterval(8)
      var observedAt: Double?
      repeat {
        if rendered.exists {
          observedAt = timestamp()
          break
        }
        Thread.sleep(forTimeInterval: 0.08)
      } while Date() < deadline
      let observed = try XCTUnwrap(observedAt, app.debugDescription)
      let acceptedAt = try XCTUnwrap(update["responseFinishedAt"] as? Double)
      try context.write("web-observed-\(number).json", [
        "objectId": id, "assetId": assetID, "observedAt": observed, "label": rendered.label
      ])
      XCTAssertLessThanOrEqual(max(0, observed - acceptedAt), 3000)
    }
    try context.write("native-receiver-complete.json", ["count": 3])
  }

  @MainActor func testFrameCropAndAccountSticker() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let app = try openBoard(context)
    wait("board.zoom.fit", app).tap()
    let startedAt = timestamp()
    let picture = wait("board.item." + (try XCTUnwrap(ids["picture"])), app)
    try openActions(for: picture, action: "board.action.style", app: app)
    wait("board.action.style", app).tap()
    wait("board.frame.polaroid", app).tap()

    try openActions(for: picture, action: "board.action.save-sticker", app: app)
    wait("board.action.save-sticker", app).tap()
    let saved = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "已收藏到我的表情")).firstMatch
    XCTAssertTrue(saved.waitForExistence(timeout: 10), app.debugDescription)
    wait("board.action.save-sticker", app).tap()
    let duplicate = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "已经在我的表情里了")).firstMatch
    XCTAssertTrue(duplicate.waitForExistence(timeout: 10), app.debugDescription)

    let gallery = wait("board.item." + (try XCTUnwrap(ids["gallery"])), app)
    try openActions(for: gallery, action: "board.action.edit", app: app)
    wait("board.action.edit", app).tap()
    let zoom = element("board.gallery.zoomIn", app)
    for _ in 0..<4 {
      if zoom.exists && zoom.isHittable { break }
      app.scrollViews.firstMatch.swipeUp()
    }
    XCTAssertTrue(zoom.isHittable, app.debugDescription)
    zoom.tap()
    wait("board.gallery.done", app).tap()
    XCTAssertTrue(element("board.gallery.done", app).waitForNonExistence(timeout: 10))
    if !element("board.handle.side-e", app).exists { gallery.tap() }
    let east = wait("board.handle.side-e", app)
    let anchor = east.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    anchor.press(forDuration: 0.08, thenDragTo: anchor.withOffset(CGVector(dx: 83, dy: 0)))

    openAccountStickers(app)
    let stickerID = try XCTUnwrap(manifest["stickerID"] as? String)
    let sticker = wait("board.stickers.add." + stickerID, app)
    sticker.tap()
    XCTAssertTrue(sticker.waitForNonExistence(timeout: 20))
    try context.write("native-actions.json", ["picture": try XCTUnwrap(ids["picture"]), "gallery": try XCTUnwrap(ids["gallery"]),
                                               "stickerID": stickerID, "startedAt": startedAt, "sawDuplicateNotice": true])
  }

  private func openAccountStickers(_ app: XCUIApplication) {
    wait("board.tools.add", app).tap()
    let emoji = element("board.add.emoji", app)
    for _ in 0..<4 {
      if emoji.exists && emoji.isHittable { break }
      app.collectionViews.firstMatch.swipeUp()
    }
    emoji.tap()
    _ = wait("board.stickers.upload", app)
  }

  @MainActor func testAccountUploadAndDeleteFromPhotos() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let seededSticker = try XCTUnwrap(manifest["stickerID"] as? String)
    let app = try openBoard(context)
    openAccountStickers(app)
    _ = wait("board.stickers.add." + seededSticker, app)
    let entries = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "board.stickers.add."))
    let before = Set(entries.allElementsBoundByIndex.map(\.identifier))
    wait("board.stickers.upload", app).tap()
    try selectPhotos(1, offset: 2, app: app, context: context)

    let newEntry = entries.matching(NSPredicate(format: "NOT (identifier IN %@)", Array(before))).firstMatch
    XCTAssertTrue(newEntry.waitForExistence(timeout: 20), app.debugDescription)
    let newID = String(newEntry.identifier.dropFirst("board.stickers.add.".count))
    XCTAssertFalse(newID.isEmpty)
    wait("board.stickers.manage", app).tap()
    let remove = wait("board.stickers.remove." + newID, app)
    remove.tap()
    XCTAssertTrue(remove.waitForNonExistence(timeout: 20))
    wait("board.stickers.manage", app).tap()
    XCTAssertTrue(element("board.stickers.add." + seededSticker, app).exists)
    try context.write("native-account-actions.json", ["uploadedStickerId": newID, "seededStickerId": seededSticker])
  }

  private func openActions(for item: XCUIElement, action: String, app: XCUIApplication) throws {
    item.tap()
    if !element(action, app).waitForExistence(timeout: 3) { item.tap() }
    XCTAssertTrue(element(action, app).waitForExistence(timeout: 12), app.debugDescription)
  }

  @MainActor func testCameraEntryPresentsTheSystemPicker() throws {
    let context = try Context()
    let available = UIImagePickerController.isSourceTypeAvailable(.camera)
    try context.write("camera-entry.json", ["sourceAvailable": available])
    if !available { throw XCTSkip("Camera source unavailable on this simulator") }

    let app = try openBoard(context)
    wait("board.tools.upload", app).tap()
    let camera = app.buttons["拍照"]
    XCTAssertTrue(camera.waitForExistence(timeout: 12))
    camera.tap()
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let permission = springboard.alerts.firstMatch
    let presented = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
      permission.exists || !self.element("board.stage", app).isHittable
    }, object: app)
    XCTAssertEqual(XCTWaiter.wait(for: [presented], timeout: 15), .completed)
    let tree = app.debugDescription
    try tree.write(to: context.evidence.appendingPathComponent("camera-hierarchy.txt"),
                   atomically: true, encoding: .utf8)
    try context.write("camera-entry.json", [
      "sourceAvailable": true, "cameraButtonPresent": true,
      "systemPermissionPrompt": permission.exists, "capturedPhoto": false,
    ])
  }

  @MainActor func testCaptureMediaComparison() throws {
    let context = try Context()
    let manifest = try context.read("manifest.json")
    let ids = try XCTUnwrap(manifest["ids"] as? [String: String])
    let referenceID = try XCTUnwrap(ids["picture"])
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
      stage.coordinate(withNormalizedOffset: CGVector(dx: 0.42, dy: 0.83)).tap()
      let handles = app.descendants(matching: .any)
        .matching(NSPredicate(format: "identifier BEGINSWITH %@", "board.handle."))
      XCTAssertTrue(handles.firstMatch.waitForNonExistence(timeout: 8))
      for id in ids.values {
        let object = wait("board.item." + id, app)
        XCTAssertTrue(object.descendants(matching: .image).firstMatch.waitForExistence(timeout: 10), id)
      }
      let reference = wait("board.item." + referenceID, app)
      if scheme == "light" {
        func coordinates(_ frame: CGRect) -> [String: Double] {
          ["x": frame.minX, "y": frame.minY, "width": frame.width, "height": frame.height]
        }
        try context.write("native-ready.json", [
          "stage": coordinates(stage.frame.intersection(app.frame)), "screen": coordinates(app.frame),
          "referenceID": referenceID, "referenceFrame": coordinates(reference.frame),
        ])
      }
      try app.screenshot().pngRepresentation.write(
        to: context.evidence.appendingPathComponent("ios-board-\(scheme)-full.png"), options: .atomic)
    }
  }

  @MainActor func testVoiceOverCanOpenPhotos() throws {
#if compiler(>=6.4)
    guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
    let context = try Context()
    let app = try openBoard(context)
    let boardObjects = app.descendants(matching: .any)
      .matching(NSPredicate(format: "identifier BEGINSWITH %@", "board.item."))
    let previousIDs = Set(boardObjects.allElementsBoundByIndex.map(\.identifier))
    let voiceOver = XCUIDevice.shared.voiceOverService
    try voiceOver.enable()
    defer { try? voiceOver.disable() }
    var spoken: [String] = []
    func record(_ utterance: String) throws {
      spoken.append(utterance)
      try context.write("voiceover-speech.json", ["speech": spoken, "enabled": voiceOver.isEnabled])
    }
    func activate(_ id: String, phrase: String) throws {
      let control = wait(id, app)
      let point = control.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      point.tap()
      var text = try voiceOver.currentSpeech().utterance
      try record(text)
      for _ in 0..<30 where !text.contains(phrase) {
        text = try voiceOver.moveForward().utterance
        try record(text)
      }
      XCTAssertTrue(text.contains(phrase), "VoiceOver did not reach \(phrase): \(spoken.suffix(8))")
      point.doubleTap()
    }
    try activate("board.tools.upload", phrase: "上传")
    try activate("从相册选择", phrase: "从相册选择")
    let points = try photoPoints(app, context: context)
    let point = try XCTUnwrap(points.dropFirst().first)
    let photo = at(point, in: app)
    photo.tap()
    let photoSpeech = try voiceOver.currentSpeech().utterance
    try record(photoSpeech)
    XCTAssertTrue(["Photo", "Image", "照片", "图片"].contains { photoSpeech.localizedCaseInsensitiveContains($0) })
    photo.doubleTap()
    let done = app.buttons.matching(identifier: "Add").firstMatch
    XCTAssertTrue(done.waitForExistence(timeout: 15), "The system picker did not expose Add after choosing a photo")
    XCTAssertTrue(done.isEnabled)
    let donePoint = done.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    donePoint.tap()
    try record(voiceOver.currentSpeech().utterance)
    donePoint.doubleTap()
    XCTAssertTrue(done.waitForNonExistence(timeout: 20))
    let added = boardObjects.matching(NSPredicate(format: "NOT (identifier IN %@)", Array(previousIDs))).firstMatch
    XCTAssertTrue(added.waitForExistence(timeout: 25), "No new image appeared on the board after confirming Add")
    try context.write("voiceover-upload.json", ["objectIdentifier": added.identifier])
#else
    throw XCTSkip("This compiler does not provide VoiceOver UI automation")
#endif
  }
}
