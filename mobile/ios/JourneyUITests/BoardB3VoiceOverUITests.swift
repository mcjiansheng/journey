#if compiler(>=6.4)
import XCTest

extension BoardB3AcceptanceUITests {
  @MainActor func testVoiceOverBoardActions() throws {
    guard #available(iOS 27, *) else { throw XCTSkip("VoiceOver automation requires iOS 27") }
    let context = try Context()
    let app = try openBoard(context)
    let voiceOver = XCUIDevice.shared.voiceOverService
    try voiceOver.enable()
    defer { try? voiceOver.disable() }
    XCTAssertTrue(voiceOver.isEnabled)

    var speech: [String] = []
    func focus(_ title: String) throws {
      for _ in 0..<72 {
        let current = try voiceOver.moveForward().utterance
        speech.append(current)
        if current.contains(title) { return }
      }
      XCTFail("VoiceOver could not reach \(title). Last announcements: \(speech.suffix(15))")
    }
    let stage = app.descendants(matching: .any)["board.stage"].firstMatch
    let gestureArea = stage.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.48))
    try focus("文字")
    gestureArea.doubleTap()
    let editor = app.descendants(matching: .any)["board.editor.text"].firstMatch
    XCTAssertTrue(editor.waitForExistence(timeout: 10))
    editor.typeText("VoiceOver")
    try focus("完成")
    gestureArea.doubleTap()
    XCTAssertTrue(editor.waitForNonExistence(timeout: 10))

    let item = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "VoiceOver")).firstMatch
    XCTAssertTrue(item.waitForExistence(timeout: 10))
    let initial = item.frame
    try focus("VoiceOver")
    let adjust = gestureArea.withOffset(CGVector(dx: 0, dy: 60))
    try rotorAction("向右移动", start: adjust, gestureArea: gestureArea, voiceOver: voiceOver, speech: &speech)
    XCTAssertGreaterThan(item.frame.minX, initial.minX)

    try focus("VoiceOver")
    try rotorAction("删除", start: adjust, gestureArea: gestureArea, voiceOver: voiceOver, speech: &speech)
    XCTAssertTrue(item.waitForNonExistence(timeout: 10))
    try focus("撤销")
    gestureArea.doubleTap()
    XCTAssertTrue(item.waitForExistence(timeout: 10))
    let transcript = XCTAttachment(string: speech.joined(separator: "\n"))
    transcript.name = "VoiceOver 新建、移动、删除、撤销"
    transcript.lifetime = .keepAlways
    add(transcript)
#if targetEnvironment(simulator)
    try context.write("voiceover-actions.json", ["spoken": speech, "passed": true])
#endif
  }

  @available(iOS 27, *)
  @MainActor private func rotorAction(
    _ action: String, start: XCUICoordinate, gestureArea: XCUICoordinate,
    voiceOver: XCUIVoiceOverService, speech: inout [String]
  ) throws {
    for _ in 0..<18 {
      start.press(forDuration: 0, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -96)))
      let text = try voiceOver.currentSpeech().utterance
      speech.append(text)
      if text.contains(action) { gestureArea.doubleTap(); return }
    }
    XCTFail("Could not run VoiceOver action \(action)")
  }
}
#endif
