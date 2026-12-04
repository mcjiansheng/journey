import SwiftUI
import UIKit

struct BoardNoteEditor: View {
  @Environment(\.dismiss) private var dismiss
  @Environment(\.journeyPalette) private var palette
  @ObservedObject var session: BoardEditSession
  @StateObject private var draft: BoardNoteDraft
  @State private var saved = false
  let item: JSON

  init(session: BoardEditSession, item: JSON) {
    self.session = session
    self.item = item
    _draft = StateObject(wrappedValue: BoardNoteDraft(item))
  }

  var body: some View {
    NavigationStack {
      VStack(spacing: 0) {
        formatBar
        Divider()
        BoardNoteInput(draft: draft, palette: palette, kraft: BoardDisplay.variant(item) == "kraft")
          .frame(maxWidth: .infinity, maxHeight: .infinity)
      }
      .navigationTitle("编辑文字")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("完成") {
            save()
            dismiss()
          }.accessibilityIdentifier("board.editor.save")
        }
      }
    }
    .presentationDetents([.large])
    .onDisappear { save() }
  }

  private var formatBar: some View {
    VStack(spacing: 0) {
      HStack(spacing: 0) {
        format("粗体", "bold", .bold)
        format("斜体", "italic", .italic)
        format("下划线", "underline", .underline)
        format("删除线", "strikethrough", .strike)
        format("项目符号列表", "list.bullet", .bullet)
        format("编号列表", "list.number", .number)
        format("勾选清单", "checklist", .check)
      }
      HStack(spacing: 0) {
        format("左对齐", "text.alignleft", .left)
        format("居中", "text.aligncenter", .center)
        format("右对齐", "text.alignright", .right)
        format("小字", "textformat.size.smaller", .s)
        format("中字", "textformat.size", .m)
        format("大字", "textformat.size.larger", .l)
        Menu {
          ForEach(BoardNoteTypography.colors, id: \.id) { entry in
            Button(entry.label) { draft.setColor(entry.id) }
              .accessibilityIdentifier("board.note.color." + entry.id)
          }
        } label: {
          Image(systemName: "paintpalette").frame(minWidth: 44, minHeight: 44)
        }
        .accessibilityLabel("文字颜色")
        .accessibilityIdentifier("board.note.format.color")
      }
    }
    .frame(maxWidth: .infinity)
    .padding(.vertical, 4)
    .foregroundStyle(palette.text)
  }

  private func format(_ label: String, _ symbol: String, _ command: BoardNoteDraft.Command) -> some View {
    let selected = draft.active.contains(command) || draft.fontSize == command.rawValue
    return Button {
      draft.apply(command)
    } label: {
      Image(systemName: symbol)
        .foregroundStyle(selected ? palette.accent : palette.text)
        .frame(width: 44, height: 44)
        .background {
          if selected { RoundedRectangle(cornerRadius: 8).fill(palette.accent.opacity(0.13)).padding(3) }
        }
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(label)
    .accessibilityAddTraits(selected ? .isSelected : [])
    .accessibilityIdentifier("board.note.format." + command.rawValue)
  }

  private func save() {
    guard !saved else { return }
    saved = true
    let content = BoardNoteTypography.content(draft.finishedHTML())
    let size = draft.sizeChanged ? draft.fontSize : nil
    Task { await session.commitContent(item.id, content: content, noteFontSize: size) }
  }
}

@MainActor final class BoardNoteDraft: NSObject, ObservableObject, UITextViewDelegate {
  enum Command: String {
    case bold, italic, underline, strike
    case bullet, number, check
    case left, center, right
    case s, m, l
  }

  @Published private(set) var active: Set<Command> = []
  @Published private(set) var fontSize: String
  private(set) var sizeChanged = false
  private(set) var html: String
  private var typography = BoardNoteTypography(fontSize: "m")
  private var tail = BoardNoteDocument.Paragraph()
  private weak var view: BoardNoteInput.Editor?
  private var updating = false

  init(_ item: JSON) {
    let size = item["style"]["fontSize"].string
    fontSize = BoardNoteTypography.fontSizes[size] == nil ? "m" : size
    html = BoardNoteTypography.source(item["content"])
  }

  func attach(_ view: BoardNoteInput.Editor, palette: DesignTokens.Colors, kraft: Bool) {
    self.view = view
    typography = BoardNoteTypography(fontSize: fontSize, palette: palette, kraft: kraft)
    let document = BoardNoteDocument(html: html)
    tail = document.paragraphs.last ?? BoardNoteDocument.Paragraph()
    view.attributedText = typography.formatted(document.paragraphs)
    view.typingAttributes = typography.attributes(.init(text: ""), paragraph: tail)
    view.draft = self
    view.delegate = self
    view.setNeedsDisplay()
  }

  func beginTyping() {
    guard let view else { return }
    if view.becomeFirstResponder(), view.textStorage.length > 0 {
      view.selectedRange = NSRange(location: 0, length: view.textStorage.length)
    }
    refreshSelection(view)
  }

  func updateAppearance(palette: DesignTokens.Colors, kraft: Bool) {
    guard let view else { return }
    let next = BoardNoteTypography(fontSize: fontSize, palette: palette, kraft: kraft)
    let document = currentDocument(view)
    let selection = view.selectedRange
    typography = next
    replace(document, selection: selection, in: view)
    refreshSelection(view)
  }

  fileprivate func drawListMarkers(in view: UITextView) {
    let inset = view.textContainerInset
    let markers = BoardNoteLayout.markers(currentDocument(view).paragraphs, in: view.layoutManager, size: typography.size)
    BoardNoteLayout.drawMarkers(markers, typography: typography, at: CGPoint(x: inset.left, y: inset.top))
  }

  func finishedHTML() -> String {
    if let view, view.markedTextRange != nil {
      view.unmarkText()
      html = currentDocument(view).html
    }
    return html
  }

  func textViewDidChange(_ textView: UITextView) {
    guard !updating else { return }
    // Keep the draft current if the sheet is dismissed during IME composition.
    html = currentDocument(textView).html
    if textView.markedTextRange == nil { refreshSelection(textView) }
    textView.setNeedsDisplay()
  }

  func textViewDidChangeSelection(_ textView: UITextView) {
    guard !updating else { return }
    refreshSelection(textView)
  }

  func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
    guard textView.markedTextRange == nil, text == "\n", range.length == 0 else { return true }
    let rows = BoardNoteTypography.rows(textView.textStorage.string)
    guard let row = rows.last(where: { $0.range.location <= range.location }) else { return true }
    let document = currentDocument(textView)
    guard let index = rows.firstIndex(where: { $0.range == row.range }) else { return true }
    let paragraph = document.paragraphs[index]
    guard paragraph.list != .none else { return true }
    if row.range.length == 0 {
      changeParagraphs(textView) {
        $0.list = .none
        $0.group = nil
        $0.checked = false
        $0.continuation = false
        $0.depth = 0
      }
    } else {
      let storage = textView.textStorage
      var newRow = paragraph
      newRow.checked = false
      newRow.continuation = false
      var attributes = textView.typingAttributes
      attributes.merge(typography.paragraphAttributes(paragraph)) { _, new in new }
      storage.insert(NSAttributedString(string: "\n", attributes: attributes), at: range.location)
      let next = BoardNoteTypography.rows(storage.string)[index + 1]
      storage.addAttributes(typography.paragraphAttributes(newRow), range: next.attributesRange)
      if next.attributesRange.length == 0 { tail = newRow }
      textView.selectedRange = NSRange(location: range.location + 1, length: 0)
      textView.typingAttributes.merge(typography.paragraphAttributes(newRow)) { _, new in new }
      saveChanges(textView)
    }
    return false
  }

  func apply(_ command: Command) {
    guard let view else { return }
    refreshSelection(view)
    switch command {
    case .bold, .italic, .underline, .strike:
      let enabled = !active.contains(command)
      changeRuns(view) {
        switch command {
        case .bold: $0.bold = enabled
        case .italic: $0.italic = enabled
        case .underline: $0.underline = enabled
        case .strike: $0.strike = enabled
        default: break
        }
      }
    case .left, .center, .right:
      guard let alignment = BoardNoteDocument.Alignment(rawValue: command.rawValue) else { return }
      changeParagraphs(view) { $0.alignment = alignment }
    case .bullet, .number, .check:
      guard let list = BoardNoteDocument.List(rawValue: command.rawValue) else { return }
      let current = BoardNoteTypography.paragraph(attributesAtSelection(view))
      if list == .check, let group = current.group, current.list == .bullet || current.list == .check {
        changeParagraphs(view, listGroup: group) {
          $0.list = current.list == .check ? .bullet : .check
        }
        return
      }
      let group = (currentDocument(view).paragraphs.compactMap(\.group).max() ?? 0) + 1
      let next: BoardNoteDocument.List = active.contains(command) ? (list == .check ? .bullet : .none) : list
      changeParagraphs(view) {
        $0.list = next
        $0.checked = false
        $0.continuation = false
        $0.depth = 0
        $0.group = next == .none ? nil : group
      }
    case .s, .m, .l:
      guard fontSize != command.rawValue else { return }
      fontSize = command.rawValue
      sizeChanged = true
      if let palette = typography.palette { updateAppearance(palette: palette, kraft: typography.kraft) }
    }
  }

  func setColor(_ id: String) {
    guard let view else { return }
    changeRuns(view) { $0.color = id == "ink" ? nil : id }
  }

  private func changeRuns(_ view: UITextView, _ edit: (inout BoardNoteDocument.Run) -> Void) {
    let storage = view.textStorage
    let selection = view.selectedRange
    var typing = BoardNoteTypography.run(attributes: view.typingAttributes)
    edit(&typing)
    if selection.length > 0 {
      var changes: [(NSRange, [NSAttributedString.Key: Any])] = []
      storage.enumerateAttributes(in: selection, options: []) { attributes, range, _ in
        var run = BoardNoteTypography.run(attributes: attributes)
        edit(&run)
        changes.append((range, typography.runAttributes(run)))
      }
      storage.beginEditing()
      for (range, attributes) in changes { storage.addAttributes(attributes, range: range) }
      storage.endEditing()
    }
    view.typingAttributes.merge(typography.runAttributes(typing)) { _, new in new }
    if selection.length == 0 { refreshSelection(view) } else { saveChanges(view) }
  }

  private func changeParagraphs(_ view: UITextView, listGroup: Int? = nil,
                                _ edit: (inout BoardNoteDocument.Paragraph) -> Void) {
    let storage = view.textStorage
    let selection = view.selectedRange
    let rows = BoardNoteTypography.rows(storage.string)
    guard let first = rows.lastIndex(where: { $0.range.location <= selection.location }),
          let last = rows.lastIndex(where: { $0.range.location <= max(selection.location, NSMaxRange(selection) - 1) })
    else { return }
    let paragraphs = currentDocument(view).paragraphs
    let indices = listGroup.map { group in paragraphs.indices.filter { paragraphs[$0].group == group } }
      ?? Array(first...last)
    storage.beginEditing()
    for index in indices {
      let row = rows[index].attributesRange
      var next = paragraphs[index]
      edit(&next)
      let attrs = typography.paragraphAttributes(next)
      if row.length == 0 { tail = next } else { storage.addAttributes(attrs, range: row) }
      if index == first { view.typingAttributes.merge(attrs) { _, new in new } }
    }
    storage.endEditing()
    saveChanges(view)
  }

  private func currentDocument(_ view: UITextView) -> BoardNoteDocument {
    BoardNoteTypography.document(view.textStorage, tail: typography.paragraphAttributes(tail))
  }

  private func replace(_ document: BoardNoteDocument, selection: NSRange, in view: UITextView) {
    updating = true
    let typing = BoardNoteTypography.run(attributes: view.typingAttributes)
    tail = document.paragraphs.last ?? BoardNoteDocument.Paragraph()
    view.attributedText = typography.formatted(document.paragraphs)
    view.selectedRange = selection
    let attrs = attributesAtSelection(view)
    view.typingAttributes = typography.attributes(typing, paragraph: BoardNoteTypography.paragraph(attrs))
    updating = false
    view.setNeedsDisplay()
  }

  private func saveChanges(_ view: UITextView) {
    html = currentDocument(view).html
    refreshSelection(view)
    view.setNeedsDisplay()
  }

  private func attributesAtSelection(_ view: UITextView) -> [NSAttributedString.Key: Any] {
    let storage = view.textStorage
    let index = view.selectedRange.location
    if index < storage.length { return storage.attributes(at: index, effectiveRange: nil) }
    if index == storage.length && storage.string.hasSuffix("\n") { return typography.paragraphAttributes(tail) }
    return index > 0 && storage.length > 0 ? storage.attributes(at: storage.length - 1, effectiveRange: nil) : view.typingAttributes
  }

  private func refreshSelection(_ view: UITextView) {
    let attrs = attributesAtSelection(view)
    let run = BoardNoteTypography.run(attributes: view.selectedRange.length == 0 ? view.typingAttributes : attrs)
    let paragraph = BoardNoteTypography.paragraph(attrs)
    var next: Set<Command> = []
    if run.bold { next.insert(.bold) }
    if run.italic { next.insert(.italic) }
    if run.underline { next.insert(.underline) }
    if run.strike { next.insert(.strike) }
    if let list = Command(rawValue: paragraph.list.rawValue) { next.insert(list) }
    if let alignment = Command(rawValue: paragraph.alignment.rawValue) { next.insert(alignment) }
    if active != next { active = next }
  }
}

struct BoardNoteInput: UIViewRepresentable {
  let draft: BoardNoteDraft
  let palette: DesignTokens.Colors
  let kraft: Bool

  func makeUIView(context: Context) -> Editor {
    let view = Editor(usingTextLayoutManager: false)
    view.backgroundColor = .clear
    view.adjustsFontForContentSizeCategory = false
    view.textContainerInset = UIEdgeInsets(top: 16, left: 16, bottom: 16, right: 16)
    view.textContainer.lineFragmentPadding = 0
    view.accessibilityLabel = "便签文字"
    view.accessibilityIdentifier = "board.editor.text"
    view.autocorrectionType = .default
    view.keyboardDismissMode = .interactive
    draft.attach(view, palette: palette, kraft: kraft)
    return view
  }

  func updateUIView(_ view: Editor, context: Context) {}

  final class Editor: UITextView {
    weak var draft: BoardNoteDraft?
    private var focusedOnce = false

    override func didMoveToWindow() {
      super.didMoveToWindow()
      guard window != nil, !focusedOnce else { return }
      focusedOnce = true
      Task { @MainActor [weak self] in self?.draft?.beginTyping() }
    }

    override func draw(_ rect: CGRect) {
      super.draw(rect)
      draft?.drawListMarkers(in: self)
    }
  }
}
