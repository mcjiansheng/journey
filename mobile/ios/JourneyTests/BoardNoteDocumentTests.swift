import Foundation
import Testing

@testable import Journey

struct BoardNoteDocumentTests {
  @Test func formatsAndParagraphAttributesSurviveEditing() throws {
    let source = "<div data-align=\"center\"><b>出发</b><br><span data-color=\"red\"><i><u><s>提醒</s></u></i></span></div><ul data-list=\"check\"><li data-checked=\"true\">车票</li><li>雨伞</li></ul><ol><li>第一站</li></ol>"
    let document = BoardNoteDocument(html: source)
    try #require(document.paragraphs.count == 4)
    #expect(document.paragraphs[0].alignment == .center)
    #expect(document.paragraphs[0].runs.first?.bold == true)
    let colored = try #require(document.paragraphs[0].runs.last)
    #expect(colored.color == "red")
    #expect(colored.italic)
    #expect(colored.underline)
    #expect(colored.strike)
    #expect(document.paragraphs[1].list == .check)
    #expect(document.paragraphs[1].checked)
    #expect(document.paragraphs[2].checked == false)
    #expect(document.paragraphs[3].list == .number)
    #expect(BoardNoteDocument(html: document.html) == document)
  }

  @Test func nestedListsKeepDepthOrderAndSeparateGroups() {
    let source = "<ul><li>外层<ul data-list=\"check\"><li>内层</li></ul></li><li>另一项</li></ul><ul><li>新列表</li></ul>"
    let document = BoardNoteDocument(html: source)
    #expect(document.paragraphs.map(\.depth) == [0, 1, 0, 0])
    #expect(document.paragraphs.map(\.list) == [.bullet, .check, .bullet, .bullet])
    #expect(document.paragraphs[0].group == document.paragraphs[2].group)
    #expect(document.paragraphs[0].group != document.paragraphs[3].group)
    #expect(BoardNoteDocument(html: document.html) == document)
  }

  @Test func emptyParagraphsAndSoftBreaksRemainVisible() {
    let document = BoardNoteDocument(html: "<div><br></div><div>第一行<br>第二行</div><div></div>")
    #expect(document.paragraphs.count == 3)
    #expect(document.paragraphs[0].runs.isEmpty)
    #expect(document.paragraphs[1].runs.map(\.text).joined() == "第一行\u{2028}第二行")
    #expect(document.paragraphs[2].runs.isEmpty)
    #expect(document.html == "<div><br></div><div>第一行<br>第二行</div><div><br></div>")
    #expect(BoardNoteDocument(html: document.html) == document)
    let nested = BoardNoteDocument(html: "<div><div>一行</div></div>")
    #expect(nested.paragraphs.count == 1)
    let rawNewline = BoardNoteDocument(html: "一行\r\n下一行")
    #expect(rawNewline.paragraphs.first?.runs.first?.text == "一行\u{2028}下一行")
    #expect(BoardNoteDocument(html: rawNewline.html) == rawNewline)
  }

  @Test func blocksWithinAListItemKeepOneMarkerAndTheirLineBreaks() {
    let document = BoardNoteDocument(html: "<ul><li><div><br></div><div>文字</div><div><br></div></li></ul>")
    #expect(document.paragraphs.count == 1)
    #expect(document.paragraphs[0].runs.map(\.text).joined() == "\u{2028}文字\u{2028}")
    #expect(BoardNoteDocument(html: document.html) == document)
  }

  @Test func insertedTextIsEscapedOnceAndReceivedMarkupIsSanitized() {
    let typed = BoardNoteDocument(paragraphs: [.init(runs: [.init(text: "<script> &lt; & 🎉")])])
    #expect(typed.html == "<div>&lt;script&gt; &amp;lt; &amp; 🎉</div>")
    #expect(BoardNoteDocument(html: typed.html) == typed)
    let received = BoardNoteDocument(html: "<script>bad()</script><span onclick=\"bad()\" data-color=\"blue\">安全 &amp; &#x1F389;</span>")
    #expect(received.paragraphs.first?.runs.first?.text == "安全 & 🎉")
    #expect(received.paragraphs.first?.runs.first?.color == "blue")
    #expect(received.html.contains("onclick") == false)
    #expect(received.html.contains("bad()") == false)
  }

  @Test func checkboxToggleTouchesOnlyTheRequestedDirectChild() {
    let source = "<div>前</div><ul data-list=\"check\"><li data-align=\"right\" data-checked=\"true\"><b>车票</b><ul><li>普通子项</li></ul></li><li><i>雨伞</i></li></ul><div>后</div>"
    #expect(BoardNoteDocument.togglingChecklist(0, in: source) == source.replacingOccurrences(of: " data-checked=\"true\"", with: ""))
    let second = source.replacingOccurrences(of: "<li><i>雨伞", with: "<li data-checked=\"true\"><i>雨伞")
    #expect(BoardNoteDocument.togglingChecklist(1, in: source) == second)
    #expect(BoardNoteDocument.togglingChecklist(1, in: second) == source)
    #expect(BoardNoteDocument.togglingChecklist(-1, in: source) == nil)
    #expect(BoardNoteDocument.togglingChecklist(2, in: source) == nil)
  }

  @Test func parentTextAfterANestedListContinuesTheSameChecklistItem() {
    let source = "<ul data-list=\"check\"><li>Parent<ol><li>Child</li></ol>Tail</li><li>Next</li></ul>"
    let document = BoardNoteDocument(html: source)
    #expect(document.paragraphs.map(\.continuation) == [false, false, true, false])
    #expect(document.paragraphs.map(\.depth) == [0, 1, 0, 0])
    #expect(document.paragraphs.map { $0.runs.map(\.text).joined() } == ["Parent", "Child", "Tail", "Next"])
    #expect(document.html == source)
    #expect(BoardNoteDocument(html: document.html) == document)
    let markers = document.paragraphs.filter { $0.list == .check && !$0.continuation }
    #expect(markers.map { $0.runs.map(\.text).joined() } == ["Parent", "Next"])
    #expect(BoardNoteDocument.togglingChecklist(0, in: source) == source.replacingOccurrences(of: "<li>Parent", with: "<li data-checked=\"true\">Parent"))
    #expect(BoardNoteDocument.togglingChecklist(1, in: source) == source.replacingOccurrences(of: "<li>Next", with: "<li data-checked=\"true\">Next"))
    #expect(BoardNoteDocument.togglingChecklist(2, in: source) == nil)
  }

  @Test func wrappedParentTextBeforeAndAfterNestedListsKeepsItsSourceItem() {
    let source = "<ul data-list=\"check\"><li><b>Parent<ol><li>Child</li></ol><i>Tail</i></b></li><li>Next</li></ul>"
    let expected = "<ul data-list=\"check\"><li><b>Parent</b><ol><li><b>Child</b></li></ol><b><i>Tail</i></b></li><li>Next</li></ul>"
    let document = BoardNoteDocument(html: source)
    #expect(document.paragraphs.map(\.continuation) == [false, false, true, false])
    #expect(document.html == expected)
    #expect(BoardNoteDocument(html: document.html) == document)
    let blocks = BoardNoteDocument(html: "<ul data-list=\"check\"><li><div>Parent</div><ol><li>Child</li></ol><div>Tail</div></li><li>Next</li></ul>")
    #expect(blocks.html == "<ul data-list=\"check\"><li>Parent<ol><li>Child</li></ol>Tail</li><li>Next</li></ul>")
    #expect(blocks.paragraphs.map(\.continuation) == [false, false, true, false])
  }

  @Test func eachNestedChecklistMarkerKeepsItsOwnToggleIndex() {
    let source = "<ul data-list=\"check\"><li data-checked=\"true\">Parent<ul data-list=\"check\"><li>Child<ol><li>Detail</li></ol>Child tail</li><li>Second child</li></ul>Parent tail</li><li>Next</li></ul>"
    let document = BoardNoteDocument(html: source)
    let markers = document.paragraphs.filter { $0.list == .check && !$0.continuation }
    #expect(markers.map { $0.runs.map(\.text).joined() } == ["Parent", "Child", "Second child", "Next"])
    #expect(document.html == source)
    #expect(BoardNoteDocument(html: document.html) == document)
    for (index, text) in ["Parent", "Child", "Second child", "Next"].enumerated() {
      let opening = text == "Parent" ? "<li data-checked=\"true\">" : "<li>"
      let changed = text == "Parent" ? "<li>" : "<li data-checked=\"true\">"
      #expect(BoardNoteDocument.togglingChecklist(index, in: source) == source.replacingOccurrences(of: opening + text, with: changed + text))
    }
    #expect(BoardNoteDocument.togglingChecklist(markers.count, in: source) == nil)
  }

  @Test func formatScopesEndAtTheirClosingTag() throws {
    let document = BoardNoteDocument(html: "<b>粗<i>粗斜</i></b>普通<span data-color=\"purple\">紫<span data-color=\"ink\">默认</span>紫</span>")
    let runs = try #require(document.paragraphs.first?.runs)
    try #require(runs.count == 6)
    #expect(runs[0].bold)
    #expect(runs[0].italic == false)
    #expect(runs[1].bold && runs[1].italic)
    #expect(runs[2].bold == false)
    #expect(runs[3].color == "purple")
    #expect(runs[4].color == "ink")
    #expect(runs[5].color == "purple")
  }
}
