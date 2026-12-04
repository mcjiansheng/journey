import Testing
import UIKit

@testable import Journey

@MainActor struct BoardNoteEditorTests {
  @Test func checklistCommandChangesTheWholeExistingList() {
    let (draft, view) = editor("<ul><li>带伞</li><li>带票</li></ul><div>备注</div>")
    view.selectedRange = NSRange(location: 1, length: 0)
    draft.textViewDidChangeSelection(view)
    draft.apply(.check)
    #expect(draft.finishedHTML() == "<ul data-list=\"check\"><li>带伞</li><li>带票</li></ul><div>备注</div>")
    draft.apply(.check)
    #expect(draft.finishedHTML() == "<ul><li>带伞</li><li>带票</li></ul><div>备注</div>")
  }

  @Test func selectedTextKeepsTheRestOfItsRichNoteWhenCommandsCombine() {
    let (draft, view) = editor("<div><i>原文</i>票</div>")
    let location = ("原文" as NSString).length
    view.selectedRange = NSRange(location: location, length: 1)
    draft.textViewDidChangeSelection(view)
    draft.apply(.bold)
    draft.apply(.underline)
    draft.setColor("red")
    draft.apply(.right)
    draft.apply(.l)
    let content = BoardNoteTypography.content(draft.finishedHTML())
    #expect(content["text"].string == "原文票")
    #expect(content["html"].string == "<div data-align=\"right\"><i>原文</i><span data-color=\"red\"><b><u>票</u></b></span></div>")
    #expect(draft.fontSize == "l")
  }

  @Test func richLayoutAndNoteHeightUseTheSameParagraphs() {
    var note = BoardEditContent.template(type: "note")
    note["frame"]["w"] = .number(110)
    note["frame"]["h"] = .number(80)
    let source = "<ol>" + String(repeating: "<li><b>旅行准备</b></li>", count: 12) + "</ol>"
    note["content"] = BoardNoteTypography.content(source)
    let paragraphs = BoardNoteDocument(html: source).paragraphs
    let layout = BoardNoteLayout(paragraphs: paragraphs, typography: .init(fontSize: "m", displaying: true), width: 78)
    let frame = BoardEditContent.reflow(note)
    #expect(layout.markers.count == 12)
    #expect(layout.markers.last?.glyph == "12.")
    #expect(frame["w"].number == 110)
    let expectedHeight = Double(ceil(layout.height + 32))
    #expect(frame["h"].number == expectedHeight)
  }

  @Test func continuationTextDoesNotGetACheckboxOrShiftFollowingTargets() {
    let html = "<ul data-list=\"check\"><li>Parent<ol><li>Child</li></ol>Tail</li><li>Next</li></ul>"
    let rows = BoardNoteDocument(html: html).paragraphs
    let markers = BoardNoteLayout(paragraphs: rows, typography: .init(fontSize: "m"), width: 240).markers
    let checkboxes = markers.filter { $0.checklistIndex != nil }
    #expect(checkboxes.map(\.label) == ["Parent", "Next"])
    #expect(checkboxes.compactMap(\.checklistIndex) == [0, 1])
  }

  @Test func sanitizingAMaximumLengthNoteDoesNotProduceAnOversizedPayload() {
    let source = "<div><span data-color=\"orange\"><b>" + String(repeating: "旅行😀&amp;", count: 1000) + "</b></span></div>"
    let content = BoardNoteTypography.content(source)
    let html = content["html"].string
    #expect(html.utf16.count <= 8000)
    #expect(content["text"].string.utf16.count <= 500)
    #expect(html == BoardRichText.sanitize(html))
    #expect(html.hasSuffix("</b></span></div>"))
  }

  private func editor(_ html: String) -> (BoardNoteDraft, BoardNoteInput.Editor) {
    var item = BoardEditContent.template(type: "note")
    item["content"] = BoardNoteTypography.content(html)
    let draft = BoardNoteDraft(item)
    let view = BoardNoteInput.Editor(usingTextLayoutManager: false)
    draft.attach(view, palette: DesignTokens.forest, kraft: false)
    return (draft, view)
  }
}
