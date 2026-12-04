import SwiftUI
import UIKit

@MainActor struct BoardNoteTypography {
  typealias Paragraph = BoardNoteDocument.Paragraph
  typealias Run = BoardNoteDocument.Run

  static let paragraphKey = NSAttributedString.Key("JourneyNoteParagraph")
  static let colorKey = NSAttributedString.Key("JourneyNoteColor")
  static let emphasisKey = NSAttributedString.Key("JourneyNoteEmphasis")
  static let fontSizes: [String: CGFloat] = ["s": 13, "m": 16, "l": 21]
  static let colors: [(id: String, label: String)] = [
    ("ink", "默认"), ("red", "红"), ("orange", "橙"), ("blue", "蓝"), ("purple", "紫"), ("accent", "主题色"),
  ]

  let size: CGFloat
  let palette: DesignTokens.Colors?
  let kraft: Bool
  let displaying: Bool

  init(fontSize: String, palette: DesignTokens.Colors? = nil, kraft: Bool = false, displaying: Bool = false) {
    size = Self.fontSizes[fontSize] ?? 16
    self.palette = palette
    self.kraft = kraft
    self.displaying = displaying
  }

  var themeInk: UIColor { palette.map { UIColor($0.text) } ?? .label }

  var ink: UIColor {
    if kraft { return UIColor(red: 60 / 255, green: 42 / 255, blue: 22 / 255, alpha: 1) }
    return themeInk
  }

  func color(_ id: String?) -> UIColor {
    guard let id, id != "ink", let palette else { return ink }
    return UIColor(palette.boardColor("ink-" + id))
  }

  func paragraphAttributes(_ paragraph: Paragraph) -> [NSAttributedString.Key: Any] {
    let style = NSMutableParagraphStyle()
    style.alignment = paragraph.alignment == .center ? .center : paragraph.alignment == .right ? .right : .left
    style.minimumLineHeight = size * 1.45
    style.lineBreakMode = .byWordWrapping
    let indent = CGFloat(paragraph.depth) * size * 1.35
    if paragraph.list != .none {
      style.paragraphSpacingBefore = size * 0.05
      style.paragraphSpacing = size * 0.05
    }
    style.headIndent = indent + (paragraph.list == .check ? size * 1.55 : paragraph.list == .none ? 0 : size * 1.35)
    style.firstLineHeadIndent = style.headIndent
    let group = paragraph.group.map(String.init) ?? ""
    let metadata = [paragraph.list.rawValue, paragraph.alignment.rawValue, paragraph.checked ? "1" : "0",
                    String(paragraph.depth), group, paragraph.continuation ? "1" : "0"].joined(separator: "|")
    return [.paragraphStyle: style, Self.paragraphKey: metadata]
  }

  func attributes(_ run: Run, paragraph: Paragraph) -> [NSAttributedString.Key: Any] {
    var result = runAttributes(run, checked: displaying && paragraph.checked && paragraph.list == .check)
    result.merge(paragraphAttributes(paragraph)) { _, new in new }
    return result
  }

  func runAttributes(_ run: Run, checked: Bool = false) -> [NSAttributedString.Key: Any] {
    let base = UIFont.systemFont(ofSize: size, weight: run.bold ? .bold : .regular)
    let font: UIFont
    if run.italic {
      let traits = base.fontDescriptor.symbolicTraits.union(.traitItalic)
      let descriptor = base.fontDescriptor.withSymbolicTraits(traits)
        ?? base.fontDescriptor.withMatrix(CGAffineTransform(a: 1, b: 0, c: 0.18, d: 1, tx: 0, ty: 0))
      font = UIFont(descriptor: descriptor, size: size)
    } else {
      font = base
    }
    return [
      .font: font,
      .foregroundColor: checked && (run.color == nil || run.color == "ink") ? themeInk.withAlphaComponent(0.5) : color(run.color),
      .underlineStyle: run.underline ? NSUnderlineStyle.single.rawValue : 0,
      .strikethroughStyle: run.strike || checked ? NSUnderlineStyle.single.rawValue : 0,
      Self.colorKey: run.color ?? "",
      Self.emphasisKey: (run.bold ? 1 : 0) | (run.italic ? 2 : 0),
    ]
  }

  func formatted(_ paragraphs: [Paragraph]) -> NSAttributedString {
    let result = NSMutableAttributedString()
    for (index, paragraph) in paragraphs.enumerated() {
      for run in paragraph.runs {
        result.append(NSAttributedString(string: run.text, attributes: attributes(run, paragraph: paragraph)))
      }
      if index + 1 < paragraphs.count {
        result.append(NSAttributedString(string: "\n", attributes: attributes(Run(text: ""), paragraph: paragraph)))
      }
    }
    return result
  }

  static func source(_ content: JSON) -> String {
    let html = content["html"].string
    return html.isEmpty ? BoardRichText.fromPlain(content["text"].string) : BoardRichText.sanitize(html)
  }

  static func content(_ html: String) -> JSON {
    var source = html
    var clean = BoardRichText.sanitize(source)
    while clean.utf16.count > 8000 {
      let excess = clean.utf16.count - 8000
      source = BoardEditContent.limited(source, to: max(0, source.utf16.count - excess))
      clean = BoardRichText.sanitize(source)
    }
    return .object([
      "type": .string("note"),
      "html": .string(clean),
      "text": .string(BoardEditContent.limited(BoardRichText.plainText(clean), to: 500)),
    ])
  }

  static func paragraph(_ attributes: [NSAttributedString.Key: Any]) -> Paragraph {
    guard let metadata = attributes[paragraphKey] as? String else { return Paragraph() }
    let parts = metadata.components(separatedBy: "|")
    return Paragraph(list: BoardNoteDocument.List(rawValue: parts[0]) ?? .none,
                     alignment: BoardNoteDocument.Alignment(rawValue: parts[1]) ?? .left,
                     checked: parts[2] == "1", depth: Int(parts[3]) ?? 0, group: Int(parts[4]),
                     continuation: parts[5] == "1")
  }

  static func run(text: String = "", attributes: [NSAttributedString.Key: Any]) -> Run {
    let traits = (attributes[.font] as? UIFont)?.fontDescriptor.symbolicTraits ?? []
    let emphasis = attributes[emphasisKey] as? Int
    let bold = emphasis.map { ($0 & 1) != 0 } ?? traits.contains(.traitBold)
    let italic = emphasis.map { ($0 & 2) != 0 } ?? traits.contains(.traitItalic)
    let color = attributes[colorKey] as? String
    return Run(text: text, bold: bold, italic: italic,
               underline: (attributes[.underlineStyle] as? Int ?? 0) != 0,
               strike: (attributes[.strikethroughStyle] as? Int ?? 0) != 0,
               color: color?.isEmpty == false ? color : nil)
  }

  // Use LF for paragraph boundaries. A note's <br> uses U+2028 and stays with its row.
  static func rows(_ string: String) -> [(range: NSRange, attributesRange: NSRange)] {
    let lines = string.components(separatedBy: "\n")
    var offset = 0
    return lines.enumerated().map { index, line in
      let width = line.utf16.count
      let range = NSRange(location: offset, length: width)
      let attributed = NSRange(location: offset, length: width + (index + 1 < lines.count ? 1 : 0))
      offset += attributed.length
      return (range, attributed)
    }
  }

  static func document(_ value: NSAttributedString, tail: [NSAttributedString.Key: Any]) -> BoardNoteDocument {
    let paragraphs = rows(value.string).map { row in
      var paragraph = paragraph(row.attributesRange.length == 0 ? tail : value.attributes(at: row.range.location, effectiveRange: nil))
      value.enumerateAttributes(in: row.range, options: []) { attrs, range, _ in
        paragraph.runs.append(run(text: (value.string as NSString).substring(with: range), attributes: attrs))
      }
      return paragraph
    }
    return BoardNoteDocument(paragraphs: paragraphs)
  }
}
