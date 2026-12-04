import Foundation

/// Editable paragraphs and inline runs for the web note HTML subset.
struct BoardNoteDocument: Equatable {
  enum List: String { case none, bullet, number, check }
  enum Alignment: String { case left, center, right }

  struct Run: Equatable {
    var text: String
    var bold = false
    var italic = false
    var underline = false
    var strike = false
    var color: String? = nil
  }

  struct Paragraph: Equatable {
    var runs: [Run] = []
    var list: List = .none
    var alignment: Alignment = .left
    var checked = false
    var depth: Int = 0
    var group: Int? = nil
    var continuation = false
  }

  var paragraphs: [Paragraph]

  init(html: String) {
    let parser = Parser(html: BoardRichText.sanitize(html))
    paragraphs = parser.paragraphs()
  }

  init(paragraphs: [Paragraph]) {
    self.paragraphs = paragraphs
  }

  var html: String {
    var output = ""
    var lists: [OpenList] = []

    func closeList() {
      let list = lists.removeLast()
      if list.itemOpen { output += "</li>" }
      output += list.kind == .number ? "</ol>" : "</ul>"
    }

    for paragraph in paragraphs {
      if paragraph.list == .none {
        while !lists.isEmpty { closeList() }
        output += "<div\(Self.alignmentAttribute(paragraph.alignment))>\(Self.inlineHTML(paragraph.runs))</div>"
        continue
      }

      let depth = max(0, paragraph.depth)
      while lists.count > depth + 1 { closeList() }
      if let current = lists.last, lists.count == depth + 1,
         current.kind != paragraph.list || current.group != paragraph.group {
        closeList()
      }
      while lists.count < depth + 1 {
        if !lists.isEmpty, lists[lists.count - 1].itemOpen == false {
          output += "<li>"
          lists[lists.count - 1].itemOpen = true
        }
        output += paragraph.list == .number ? "<ol>" : paragraph.list == .check ? "<ul data-list=\"check\">" : "<ul>"
        lists.append(OpenList(kind: paragraph.list, group: paragraph.group))
      }
      if paragraph.continuation, lists[lists.count - 1].itemOpen {
        let content = Self.inlineHTML(paragraph.runs)
        if paragraph.alignment == lists[lists.count - 1].alignment {
          output += content
        } else {
          output += "<div\(Self.alignmentAttribute(paragraph.alignment))>\(content)</div>"
        }
        continue
      }
      if lists[lists.count - 1].itemOpen { output += "</li>" }
      let checked = paragraph.checked ? " data-checked=\"true\"" : ""
      output += "<li\(Self.alignmentAttribute(paragraph.alignment))\(checked)>\(Self.inlineHTML(paragraph.runs))"
      lists[lists.count - 1].itemOpen = true
      lists[lists.count - 1].alignment = paragraph.alignment
    }
    while !lists.isEmpty { closeList() }
    return BoardRichText.sanitize(output)
  }

  /// Changes one checkbox without normalizing the rest of an existing note.
  static func togglingChecklist(_ index: Int, in html: String) -> String? {
    guard index >= 0 else { return nil }
    let source = BoardRichText.sanitize(html)
    let expression = try! NSRegularExpression(pattern: #"</?([a-z]+)\b([^>]*)>"#)
    let string = source as NSString
    var stack: [(tag: String, checklist: Bool)] = []
    var current = 0
    for match in expression.matches(in: source, range: NSRange(location: 0, length: string.length)) {
      let token = string.substring(with: match.range)
      let tag = string.substring(with: match.range(at: 1))
      if token.hasPrefix("</") {
        if tag != "br", !stack.isEmpty { stack.removeLast() }
        continue
      }
      if tag == "li", stack.last?.checklist == true {
        if current == index {
          let changed = token.contains(" data-checked=\"true\"")
            ? token.replacingOccurrences(of: " data-checked=\"true\"", with: "")
            : String(token.dropLast()) + " data-checked=\"true\">"
          return string.replacingCharacters(in: match.range, with: changed)
        }
        current += 1
      }
      if tag != "br" { stack.append((tag, tag == "ul" && token.contains(" data-list=\"check\""))) }
    }
    return nil
  }

  private struct OpenList {
    var kind: List
    var group: Int?
    var itemOpen = false
    var alignment: Alignment = .left
  }

  private static func alignmentAttribute(_ alignment: Alignment) -> String {
    alignment == .left ? "" : " data-align=\"\(alignment.rawValue)\""
  }

  private static func inlineHTML(_ runs: [Run]) -> String {
    let html = runs.map { run in
      var text = BoardRichText.escapeLiteral(run.text)
        .replacingOccurrences(of: "\u{2028}", with: "<br>")
        .replacingOccurrences(of: "\n", with: "<br>")
      if run.strike { text = "<s>\(text)</s>" }
      if run.underline { text = "<u>\(text)</u>" }
      if run.italic { text = "<i>\(text)</i>" }
      if run.bold { text = "<b>\(text)</b>" }
      if let color = run.color { text = "<span data-color=\"\(color)\">\(text)</span>" }
      return text
    }.joined()
    return html.isEmpty ? "<br>" : html
  }

  private final class Node {
    let tag: String
    let attributes: [String: String]
    let text: String
    var children: [Node] = []

    init(tag: String = "", attributes: [String: String] = [:], text: String = "") {
      self.tag = tag
      self.attributes = attributes
      self.text = text
    }
  }

  private final class Parser {
    private let root = Node(tag: "root")
    private var result: [Paragraph] = []
    private var pending: Paragraph?
    private var nextGroup = 0
    private var activeItems: [ActiveListItem] = []

    private struct ActiveListItem {
      var group: Int?
      var depth: Int
      var emitted = false
    }

    init(html: String) {
      let expression = try! NSRegularExpression(pattern: #"</?([a-z]+)\b([^>]*)>|([^<]+)"#)
      let attributes = try! NSRegularExpression(pattern: #"([a-z-]+)="([^"]*)""#)
      let source = html as NSString
      var stack = [root]
      for match in expression.matches(in: html, range: NSRange(location: 0, length: source.length)) {
        if match.range(at: 3).location != NSNotFound {
          let text = BoardRichText.decodedEntities(source.substring(with: match.range(at: 3)))
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .replacingOccurrences(of: "\n", with: "\u{2028}")
          stack.last?.children.append(Node(text: text))
          continue
        }
        let tag = source.substring(with: match.range(at: 1))
        if source.substring(with: match.range).hasPrefix("</") {
          if stack.count > 1 { stack.removeLast() }
          continue
        }
        let rawAttributes = source.substring(with: match.range(at: 2)) as NSString
        var values: [String: String] = [:]
        for attribute in attributes.matches(in: rawAttributes as String, range: NSRange(location: 0, length: rawAttributes.length)) {
          values[rawAttributes.substring(with: attribute.range(at: 1))] = rawAttributes.substring(with: attribute.range(at: 2))
        }
        let node = Node(tag: tag, attributes: values)
        stack.last?.children.append(node)
        if tag != "br" { stack.append(node) }
      }
    }

    func paragraphs() -> [Paragraph] {
      visit(root.children, style: Run(text: ""), context: Paragraph(), listDepth: 0)
      flush()
      return result.isEmpty ? [Paragraph()] : result
    }

    private func visit(_ nodes: [Node], style: Run, context: Paragraph, listDepth: Int) {
      var sawListBlock = false
      for node in nodes {
        switch node.tag {
        case "": append(node.text, style: style, context: context)
        case "br": append("\u{2028}", style: style, context: context)
        case "ul", "ol":
          flush()
          let kind: List = node.tag == "ol" ? .number : node.attributes["data-list"] == "check" ? .check : .bullet
          let group = nextGroup
          nextGroup += 1
          var list = context
          list.list = kind
          list.depth = listDepth
          list.group = group
          visit(node.children, style: style, context: list, listDepth: listDepth + 1)
          flush()
        case "li":
          flush()
          var row = context
          row.runs = []
          row.continuation = false
          row.checked = node.attributes["data-checked"] == "true"
          row.alignment = Self.alignment(node, inherited: context.alignment)
          activeItems.append(ActiveListItem(group: row.group, depth: row.depth))
          pending = row
          if !Self.isEmptyLine(node) { visit(node.children, style: style, context: row, listDepth: listDepth) }
          flush()
          activeItems.removeLast()
        case "div" where context.list != .none:
          let hadPending = pending != nil
          if pending == nil { pending = paragraphContext(context) }
          if pending?.runs.isEmpty == false || (hadPending && sawListBlock) { append("\u{2028}", style: style, context: context) }
          sawListBlock = true
          if let alignment = node.attributes["data-align"].flatMap(Alignment.init(rawValue:)) {
            pending?.alignment = alignment
          }
          if !Self.isEmptyLine(node) { visit(node.children, style: style, context: context, listDepth: listDepth) }
        case "div":
          if pending?.runs.isEmpty == false { flush() }
          var paragraph = context
          paragraph.runs = []
          paragraph.alignment = Self.alignment(node, inherited: context.alignment)
          pending = paragraph
          if !Self.isEmptyLine(node) { visit(node.children, style: style, context: paragraph, listDepth: listDepth) }
          flush()
        default:
          var inline = style
          switch node.tag {
          case "b": inline.bold = true
          case "i": inline.italic = true
          case "u": inline.underline = true
          case "s": inline.strike = true
          case "span": if let color = node.attributes["data-color"] { inline.color = color }
          default: break
          }
          visit(node.children, style: inline, context: context, listDepth: listDepth)
        }
      }
    }

    private static func isEmptyLine(_ node: Node) -> Bool {
      node.children.count == 1 && node.children[0].tag == "br"
    }

    private static func alignment(_ node: Node, inherited: Alignment) -> Alignment {
      node.attributes["data-align"].flatMap(Alignment.init(rawValue:)) ?? inherited
    }

    private func append(_ text: String, style: Run, context: Paragraph) {
      guard !text.isEmpty else { return }
      var paragraph = pending ?? paragraphContext(context)
      var run = style
      run.text = text
      if var previous = paragraph.runs.last {
        let previousText = previous.text
        previous.text = text
        if previous == run {
          paragraph.runs[paragraph.runs.count - 1].text = previousText + text
          pending = paragraph
          return
        }
      }
      paragraph.runs.append(run)
      pending = paragraph
    }

    private func paragraphContext(_ context: Paragraph) -> Paragraph {
      var paragraph = context
      paragraph.runs = []
      if context.list != .none,
         let item = activeItems.last(where: { $0.group == context.group && $0.depth == context.depth }) {
        paragraph.continuation = item.emitted
      }
      return paragraph
    }

    private func flush() {
      if let pending {
        result.append(pending)
        if pending.list != .none,
           let index = activeItems.lastIndex(where: { $0.group == pending.group && $0.depth == pending.depth }) {
          activeItems[index].emitted = true
        }
      }
      pending = nil
    }
  }
}
