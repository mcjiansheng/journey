import CoreGraphics
import Foundation
import UIKit

/// B3 content rules from the published web board. Rich-text editing follows in B4.
enum BoardEditContent {
  static func isLocked(_ item: JSON) -> Bool {
    JSRules.truthy(JSRules.coalesce(item["style"]["locked"], item["locked"]))
  }

  static func canEdit(_ item: JSON) -> Bool {
    ["note", "text", "todo", "section"].contains(item["content"]["type"].string) && !isLocked(item)
  }

  static func noteAllowsPlainEditing(_ item: JSON) -> Bool {
    guard item["content"]["type"].string == "note" else { return true }
    let html = item["content"]["html"].string
    let allowed = html.replacingOccurrences(of: "</?div>|<br>", with: "", options: [.regularExpression, .caseInsensitive])
    return !allowed.contains("<") && !allowed.contains(">")
  }

  static func plainToRichText(_ text: String) -> String {
    text.replacingOccurrences(of: "&(?!(?:[a-z]+|#[0-9]+|#x[0-9a-f]+);)", with: "&amp;", options: [.regularExpression, .caseInsensitive])
      .replacingOccurrences(of: "<", with: "&lt;")
      .replacingOccurrences(of: ">", with: "&gt;")
      .replacingOccurrences(of: "\n", with: "<br>")
  }

  /// The server's string limits count UTF-16 code units, as JavaScript does.
  static func limited(_ text: String, to count: Int) -> String {
    var length = 0
    return String(text.prefix { character in
      length += String(character).utf16.count
      return length <= count
    })
  }

  static func template(type: String, color: String = "yellow", char: String = "") -> JSON {
    let size: [Double]
    let content: JSON
    let style: JSON
    switch type {
    case "note":
      size = [200, 200]
      content = .object(["type": .string(type), "text": .string("")])
      style = .object(["color": .string(color)])
    case "emoji":
      size = [80, 80]
      content = .object(["type": .string(type), "char": .string(char)])
      style = .object([:])
    case "todo":
      size = [260, 180]
      content = .object(["type": .string(type), "title": .string("待办"), "items": .array([])])
      style = .object(["color": .string("gray"), "variant": .string("plain")])
    case "section":
      size = [640, 420]
      content = .object(["type": .string(type), "title": .string("")])
      style = .object(["color": .string(color == "yellow" ? "blue" : color), "variant": .string("plain")])
    default: return .null
    }
    return .object(["content": content, "style": style, "frame": .object(["w": .number(size[0]), "h": .number(size[1]), "scale": .number(1)])])
  }

  static func spawnPoint(size: CGSize, at: CGPoint?, viewport: BoardViewport, stage: CGSize, items: [JSON]) -> CGPoint {
    let center = at ?? viewport.toWorld(CGPoint(x: stage.width / 2, y: stage.height / 2))
    var point = CGPoint(x: rounded(center.x - size.width / 2), y: rounded(center.y - size.height / 2))
    if at == nil {
      while items.contains(where: { abs($0["frame"]["x"].number - point.x) < 12 && abs($0["frame"]["y"].number - point.y) < 12 }) {
        point.x += 24
        point.y += 24
      }
    }
    return point
  }

  static func textTemplate(at point: CGPoint, zoom: CGFloat) -> JSON {
    let scale = min(4, max(0.5, rounded(1 / zoom * 100) / 100))
    return .object([
      "content": .object(["type": .string("text"), "text": .string("")]),
      "style": .object(["size": .string("body"), "autoWidth": .bool(true)]),
      "frame": .object(["x": .number(rounded(point.x)), "y": .number(rounded(point.y - 16 * scale)),
                         "w": .number(rounded(40 * scale)), "h": .number(rounded(32 * scale)), "scale": .number(scale)]),
    ])
  }

  static func committedContent(_ draft: JSON, original: JSON) -> JSON {
    var content = draft
    switch content["type"].string {
    case "note": content["html"] = .string(plainToRichText(content["text"].string))
    case "section": content["title"] = .string(limited(content["title"].string.trimmingCharacters(in: .whitespacesAndNewlines), to: 40))
    case "todo":
      if content["title"] != original["title"] {
        content["title"] = .string(content["title"].string.trimmingCharacters(in: .whitespacesAndNewlines))
      }
      content["items"] = .array(content["items"].array.map { row in
        guard let previous = original["items"].array.first(where: { $0.id == row.id }), row["text"] != previous["text"] else { return row }
        var row = row
        let text = row["text"].string.trimmingCharacters(in: .whitespacesAndNewlines)
        row["text"] = text.isEmpty ? previous["text"] : .string(text)
        return row
      })
    default: break
    }
    return content
  }

  static func rounded(_ number: Double) -> Double { floor(number + 0.5) }

  static func label(_ item: JSON) -> String {
    let content = item["content"]
    let type: String
    switch content["type"].string {
    case "note": type = "便签"
    case "text": type = "文字"
    case "todo": type = "待办"
    case "section": type = "分区"
    case "emoji": type = "表情"
    case "image": type = "图片"
    case "gallery": type = "图库"
    case "widget": type = "小组件"
    case "stroke": type = BoardDisplay.isHighlighter(item) ? "荧光笔" : "笔迹"
    default: type = "对象"
    }
    let description = [content["text"].string, content["title"].string, content["char"].string, content["kind"].string].first { !$0.isEmpty } ?? ""
    return description.isEmpty ? type : "\(type)，\(description)"
  }

  static func recentTitle(_ item: JSON) -> String {
    let content = item["content"]
    switch content["type"].string {
    case "note": return content["text"].string.isEmpty ? "空白便签" : content["text"].string
    case "widget": return "小组件 · \(content["kind"].string)"
    case "text": return content["text"].string.isEmpty ? "文本" : content["text"].string
    case "emoji": return "表情 \(JSRules.coalesce(content["char"], content["emoji"])?.string ?? "")"
    case "image": return "图片"
    default: return "笔迹"
    }
  }

  @MainActor static func reflow(_ item: JSON, content: JSON? = nil) -> JSON {
    let content = content ?? item["content"]
    let type = content["type"].string
    var frame = item["frame"]
    let width = frame["w"].number
    switch type {
    case "text":
      let scale = frame["scale"].number == 0 ? 1 : frame["scale"].number
      let style = item["style"]
      let fontSize: CGFloat = style["size"].string == "title" ? 28 : ["small", "meta"].contains(style["size"].string) ? 14 : 18
      let variant = BoardDisplay.variant(item)
      let font: UIFont = variant == "hand" ? (UIFont(name: "Kaiti SC", size: fontSize) ?? .systemFont(ofSize: fontSize))
        : .systemFont(ofSize: fontSize, weight: variant == "outline" ? .heavy : style["size"].string == "title" ? .bold : .medium)
      let horizontal = variant == "label" ? fontSize * 1.6 : 8
      let vertical = variant == "label" ? fontSize * 0.5 : 8
      let auto = style["autoWidth"] != .bool(false)
      let measure = textSize(content["text"].string, width: auto ? 1_000_000 : max(1, width / scale - horizontal), font: font, spacing: fontSize * 0.15)
      if auto { frame["w"] = .number(max(24, ceil((measure.width + horizontal) * scale))) }
      frame["h"] = .number(max(20, ceil((measure.height + vertical) * scale)))
    case "note":
      let fontSize: CGFloat = item["style"]["fontSize"].string == "s" ? 13 : item["style"]["fontSize"].string == "l" ? 21 : 16
      let measured = textSize(content["text"].string, width: max(1, width - 32), font: .systemFont(ofSize: fontSize), spacing: fontSize * 0.2)
      let padding: CGFloat = BoardDisplay.variant(item) == "tape" ? 40 : 32
      frame["h"] = .number(max(frame["h"].number, min(1200, ceil(measured.height + padding))))
    case "todo":
      let rows = content["items"].array
      let rowsHeight = rows.reduce(CGFloat.zero) { result, row in
        result + max(28, textSize(row["text"].string, width: max(1, width - 50), font: .systemFont(ofSize: 14), spacing: 0).height) + 2
      }
      let height = rows.isEmpty ? 78 : 22 + 18 + 6 + 4 + 6 + rowsHeight
      frame["h"] = .number(max(frame["h"].number, min(1200, ceil(height))))
    default: break
    }
    return frame
  }

  private static func textSize(_ text: String, width: CGFloat, font: UIFont, spacing: CGFloat) -> CGSize {
    let paragraph = NSMutableParagraphStyle()
    paragraph.lineSpacing = spacing
    let bounds = ((text.isEmpty ? " " : text) as NSString).boundingRect(
      with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading],
      attributes: [.font: font, .paragraphStyle: paragraph], context: nil)
    return bounds.size
  }
}
