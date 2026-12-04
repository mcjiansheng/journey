import CoreGraphics
import Testing
import UIKit

@testable import Journey

struct BoardEditContentTests {
  @Test func plainToRichTextMatchesEverySharedCase() throws {
    let examples = Fixtures.cases(try Fixtures.load("rich-text"), "plainToRichText")
    try #require(examples.isEmpty == false)
    for example in examples {
      #expect(BoardEditContent.plainToRichText(example.args.first?.string ?? "") == example.result.string)
    }
  }

  @Test func creationUsesPublishedWebTemplates() {
    for color in ["yellow", "green", "blue", "pink", "purple", "gray"] {
      let note = BoardEditContent.template(type: "note", color: color)
      #expect(note["content"] == .object(["type": .string("note"), "text": .string("")]))
      #expect(note["style"] == .object(["color": .string(color)]))
      #expect(note["frame"]["w"].number == 200)
      #expect(note["frame"]["h"].number == 200)
    }
    let todo = BoardEditContent.template(type: "todo")
    #expect(todo["content"] == .object(["type": .string("todo"), "title": .string("待办"), "items": .array([])]))
    #expect(todo["frame"]["w"].number == 260)
    #expect(todo["frame"]["h"].number == 180)
    #expect(todo["style"] == .object(["color": .string("gray"), "variant": .string("plain")]))
    let section = BoardEditContent.template(type: "section")
    #expect(section["frame"]["w"].number == 640)
    #expect(section["frame"]["h"].number == 420)
    #expect(section["style"]["color"].string == "blue")
    let emoji = BoardEditContent.template(type: "emoji", char: "🧳")
    #expect(emoji["content"] == .object(["type": .string("emoji"), "char": .string("🧳")]))
    #expect(emoji["frame"]["w"].number == 80)
    #expect(emoji["frame"]["h"].number == 80)
  }

  @Test func centerSpawnAvoidsNearbyTopLeftCornersAndContextSpawnUsesExactPoint() {
    let items: [JSON] = [
      .object(["frame": .object(["x": .number(100), "y": .number(100)])]),
      .object(["frame": .object(["x": .number(130), "y": .number(130)])]),
    ]
    let size = CGSize(width: 200, height: 200)
    let viewport = BoardViewport(k: 1)
    #expect(BoardEditContent.spawnPoint(size: size, at: nil, viewport: viewport,
                                         stage: CGSize(width: 400, height: 400), items: items) == CGPoint(x: 148, y: 148))
    #expect(BoardEditContent.spawnPoint(size: size, at: CGPoint(x: 200, y: 200), viewport: viewport,
                                         stage: CGSize(width: 400, height: 400), items: items) == CGPoint(x: 100, y: 100))
  }

  @Test func textCreationKeepsThePublishedScreenSizeAndZoomLimits() {
    let point = CGPoint(x: -0.5, y: 100.2)
    let normal = BoardEditContent.textTemplate(at: point, zoom: 1)
    #expect(normal["frame"] == .object(["x": .number(0), "y": .number(84), "w": .number(40), "h": .number(32), "scale": .number(1)]))
    #expect(normal["style"] == .object(["size": .string("body"), "autoWidth": .bool(true)]))
    #expect(BoardEditContent.textTemplate(at: point, zoom: 0.1)["frame"]["scale"].number == 4)
    #expect(BoardEditContent.textTemplate(at: point, zoom: 4)["frame"]["scale"].number == 0.5)
    #expect(BoardEditContent.textTemplate(at: point, zoom: 0.8)["frame"]["scale"].number == 1.25)
  }

  @Test(arguments: ["", "plain &amp; text", "<div>第一行</div><div><br>第二行</div>", "x&lt;y<br>z"])
  func plainNotesCanBeEdited(_ html: String) {
    #expect(BoardEditContent.noteAllowsPlainEditing(note(html: html)))
  }

  @Test(arguments: ["<b>粗体</b>", "<div style='color:red'>红字</div>", "<div data-list='check'>项目</div>", "<ul><li>列表</li></ul>", "<span>文字</span>"])
  func formattedNotesKeepTheirHTML(_ html: String) {
    #expect(BoardEditContent.noteAllowsPlainEditing(note(html: html)) == false)
  }

  @Test func checklistCommitTrimsChangedFieldsAndKeepsAnExistingRowWhenItsEditIsBlank() {
    let original: JSON = .object(["type": .string("todo"), "title": .string("行李"), "items": .array([
      .object(["id": .string("a"), "text": .string("带伞"), "done": .bool(false)]),
      .object(["id": .string("b"), "text": .string("证件"), "done": .bool(true)]),
    ])])
    var draft = original
    draft["title"] = .string("  出发前  ")
    var rows = draft["items"].array
    rows[0]["text"] = .string("   ")
    rows[1]["text"] = .string("  护照  ")
    draft["items"] = .array(rows)
    let committed = BoardEditContent.committedContent(draft, original: original)
    #expect(committed["title"].string == "出发前")
    #expect(committed["items"].array[0]["text"].string == "带伞")
    #expect(committed["items"].array[1]["text"].string == "护照")
    #expect(committed["items"].array[1]["done"].bool)
  }

  @Test func stringLimitsFollowUTF16WithoutSplittingEmoji() {
    #expect(BoardEditContent.limited("123😀", to: 4) == "123")
    #expect(BoardEditContent.limited("123😀", to: 5) == "123😀")
    #expect(BoardEditContent.limited("汉字", to: 1) == "汉")
    #expect(BoardEditContent.limited(String(repeating: "😀", count: 70), to: 120).utf16.count == 120)
  }

  @MainActor @Test func measurementGrowsNotesAndTodosAndWrapsFixedWidthText() {
    var item = note(html: "")
    item["frame"] = .object(["x": .number(10), "y": .number(20), "w": .number(100), "h": .number(80), "scale": .number(1)])
    item["content"]["text"] = .string(String(repeating: "旅程\n", count: 20))
    let noteHeight = BoardEditContent.reflow(item)["h"].number
    #expect(noteHeight > 80)
    #expect(noteHeight <= 1200)
    var todo = BoardEditContent.template(type: "todo")
    todo["content"]["items"] = .array((0..<20).map { .object(["id": .string("\($0)"), "text": .string("一项待办"), "done": .bool(false)]) })
    #expect(BoardEditContent.reflow(todo)["h"].number > 180)
    var text = BoardEditContent.textTemplate(at: .zero, zoom: 1)
    text["content"]["text"] = .string("旅行前要记得收拾行李和确认车票")
    let auto = BoardEditContent.reflow(text)
    text["frame"]["w"] = .number(100)
    text["style"]["autoWidth"] = .bool(false)
    let fixed = BoardEditContent.reflow(text)
    #expect(fixed["w"].number == 100)
    #expect(fixed["h"].number > auto["h"].number)
  }

  @MainActor @Test func emojiResourceHasTenGroupsAndChineseSearch() throws {
    let asset = try #require(NSDataAsset(name: "BoardEmoji"))
    let data = try JSONDecoder().decode(JSON.self, from: asset.data)
    #expect(data["groups"].array.count == 10)
    #expect(data["groups"].array.map { $0["label"].string }.allSatisfy { !$0.isEmpty })
    let result = BoardEmojiPicker.search("旅行", data: data)
    #expect(result.isEmpty == false)
    #expect(result.count <= 160)
    #expect(Set(result).count == result.count)
  }

  @Test func labelsAndRecentDeletionTitlesFollowPublishedWebRules() {
    let todo = BoardEditContent.template(type: "todo")
    #expect(BoardEditContent.label(todo) == "待办，待办")
    #expect(BoardEditContent.recentTitle(todo) == "笔迹")
    #expect(BoardEditContent.recentTitle(note(html: "")) == "空白便签")
    var locked = note(html: "")
    locked["style"]["locked"] = .bool(true)
    #expect(BoardEditContent.isLocked(locked))
    #expect(BoardEditContent.canEdit(locked) == false)
  }

  private func note(html: String) -> JSON {
    var item = BoardEditContent.template(type: "note")
    item["content"]["html"] = .string(html)
    return item
  }

  @Test func strokeHitUsesPaintedPath() {
    let stroke: JSON = .object([
      "id": .string("stroke"),
      "frame": BoardEditFrame(x: 0, y: 0, w: 100, h: 100).json,
      "content": .object([
        "type": .string("stroke"),
        "points": .array([.array([.number(0), .number(0)]), .array([.number(100), .number(100)])]),
      ]),
    ])
    let note: JSON = .object([
      "id": .string("note"),
      "frame": BoardEditFrame(x: 0, y: 0, w: 100, h: 100).json,
      "content": .object(["type": .string("note")]),
    ])
    let items = [note, stroke]
    #expect(BoardSelectionShape.hit(CGPoint(x: 90, y: 10), items: items, zoom: 1)?.id == "note")
    #expect(BoardSelectionShape.hit(CGPoint(x: 54, y: 50), items: items, zoom: 1)?.id == "stroke")
  }
}
