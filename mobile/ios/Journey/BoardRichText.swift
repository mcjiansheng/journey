import Foundation

/// The published web note sanitizer and text conversion rules.
enum BoardRichText {
  private static let blockTags: Set<String> = ["div", "p", "ul", "ol", "li"]
  private static let inlineTags: Set<String> = ["b", "strong", "i", "em", "u", "s", "strike", "span", "font", "br"]
  private static let renamedTags = ["strong": "b", "em": "i", "strike": "s", "p": "div", "font": "span"]
  private static let skippedTags: Set<String> = ["script", "style", "template", "iframe"]
  static let colorIDs = ["ink", "red", "orange", "blue", "purple", "accent"]

  private static let tokens = try! NSRegularExpression(
    pattern: #"<!--[\s\S]*?-->|</?([a-zA-Z][a-zA-Z0-9]*)(?![a-zA-Z0-9_])([^>]*)>|([^<]+)|(<)"#)
  private static let whitespace = #"\u0009-\u000D\u0020\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF"#
  private static let attributes = try! NSRegularExpression(
    pattern: "([a-zA-Z-:]+)[\(whitespace)]*(?:=[\(whitespace)]*(?:\"([^\"]*)\"|'([^']*)'|([^\(whitespace)\"'>]+)))?")
  private static let bareAmpersands = try! NSRegularExpression(
    pattern: #"&(?!(?:[a-z]+|#[0-9]+|#x[0-9a-f]+);)"#, options: .caseInsensitive)
  private static let styleAlignment = try! NSRegularExpression(
    pattern: "text-align:[\(whitespace)]*(left|center|right)", options: .caseInsensitive)
  private static let entity = try! NSRegularExpression(
    pattern: #"&(#x[0-9a-f]+|#[0-9]+|[a-z][a-z0-9]+);"#, options: .caseInsensitive)
  private static let trimCharacters = CharacterSet(charactersIn:
    "\u{0009}\u{000A}\u{000B}\u{000C}\u{000D}\u{0020}\u{00A0}\u{1680}\u{2000}\u{2001}\u{2002}\u{2003}\u{2004}\u{2005}\u{2006}\u{2007}\u{2008}\u{2009}\u{200A}\u{2028}\u{2029}\u{202F}\u{205F}\u{3000}\u{FEFF}")

  static func sanitize(_ html: String) -> String {
    let source = html as NSString
    var output = ""
    var open: [String] = []
    var skipDepth = 0
    for match in tokens.matches(in: html, range: NSRange(location: 0, length: source.length)) {
      if let text = capture(3, in: match, source: source) ?? capture(4, in: match, source: source) {
        if skipDepth == 0 { output += escapeText(text) }
        continue
      }
      guard let rawName = capture(1, in: match, source: source) else { continue }
      let raw = rawName.lowercased()
      let token = source.substring(with: match.range)
      let isClose = token.hasPrefix("</")
      if skippedTags.contains(raw) {
        if !isClose && !token.hasSuffix("/>") { skipDepth += 1 }
        else if isClose && skipDepth > 0 { skipDepth -= 1 }
        continue
      }
      guard skipDepth == 0, blockTags.contains(raw) || inlineTags.contains(raw) else { continue }
      let tag = renamedTags[raw] ?? raw
      if tag == "br" {
        if !isClose { output += "<br>" }
        continue
      }
      if isClose {
        guard let index = open.lastIndex(of: tag) else { continue }
        while open.count > index { output += "</\(open.removeLast())>" }
      } else {
        let attrs = parseAttributes(capture(2, in: match, source: source) ?? "")
        output += "<\(tag)\(keptAttributes(tag: tag, attributes: attrs))>"
        open.append(tag)
      }
    }
    while let tag = open.popLast() { output += "</\(tag)>" }
    return output
  }

  static func plainText(_ html: String) -> String {
    sanitize(html)
      .replacingOccurrences(of: "<br>", with: "\n")
      .replacingOccurrences(of: #"</(div|li)>"#, with: "\n", options: .regularExpression)
      .replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
      .replacingOccurrences(of: "&nbsp;", with: " ")
      .replacingOccurrences(of: "&lt;", with: "<")
      .replacingOccurrences(of: "&gt;", with: ">")
      .replacingOccurrences(of: "&amp;", with: "&")
      .replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
      .trimmingCharacters(in: trimCharacters)
  }

  static func fromPlain(_ text: String) -> String {
    escapeText(text).replacingOccurrences(of: "\n", with: "<br>")
  }

  /// Escapes text inserted by the native editor, including an entity typed literally.
  static func escapeLiteral(_ text: String) -> String {
    text.replacingOccurrences(of: "&", with: "&amp;")
      .replacingOccurrences(of: "<", with: "&lt;")
      .replacingOccurrences(of: ">", with: "&gt;")
  }

  /// Decode a text node once for native display. The saved plain-text field uses plainText instead.
  static func decodedEntities(_ text: String) -> String {
    let source = text as NSString
    let output = NSMutableString(string: text)
    for match in entity.matches(in: text, range: NSRange(location: 0, length: source.length)).reversed() {
      let name = source.substring(with: match.range(at: 1))
      let replacement: String?
      if name.lowercased().hasPrefix("#x") {
        replacement = numericEntity(String(name.dropFirst(2)), radix: 16)
      } else if name.hasPrefix("#") {
        replacement = numericEntity(String(name.dropFirst()), radix: 10)
      } else {
        replacement = namedEntities[name]
      }
      if let replacement { output.replaceCharacters(in: match.range, with: replacement) }
    }
    return output as String
  }

  private static func escapeText(_ text: String) -> String {
    bareAmpersands.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "&amp;")
      .replacingOccurrences(of: "<", with: "&lt;")
      .replacingOccurrences(of: ">", with: "&gt;")
  }

  private static func parseAttributes(_ raw: String) -> [String: String] {
    let source = raw as NSString
    var result: [String: String] = [:]
    for match in attributes.matches(in: raw, range: NSRange(location: 0, length: source.length)) {
      let name = source.substring(with: match.range(at: 1)).lowercased()
      result[name] = capture(2, in: match, source: source)
        ?? capture(3, in: match, source: source)
        ?? capture(4, in: match, source: source) ?? ""
    }
    return result
  }

  private static func keptAttributes(tag: String, attributes: [String: String]) -> String {
    var kept: [String] = []
    if let color = attributes["data-color"], colorIDs.contains(color), tag == "span" || tag == "font" {
      kept.append("data-color=\"\(color)\"")
    }
    let style = attributes["style"] ?? ""
    let styleSource = style as NSString
    let styleMatch = styleAlignment.firstMatch(in: style, range: NSRange(location: 0, length: styleSource.length))
    let styleAlign = styleMatch.flatMap { capture(1, in: $0, source: styleSource) }
    let align = attributes["data-align"].flatMap { $0.isEmpty ? nil : $0 } ?? styleAlign
    if let align, ["left", "center", "right"].contains(align.lowercased()), ["div", "p", "li"].contains(tag) {
      kept.append("data-align=\"\(align.lowercased())\"")
    }
    if tag == "ul", attributes["data-list"] == "check" { kept.append("data-list=\"check\"") }
    if tag == "li", attributes["data-checked"] == "true" { kept.append("data-checked=\"true\"") }
    return kept.isEmpty ? "" : " " + kept.joined(separator: " ")
  }

  private static func capture(_ index: Int, in match: NSTextCheckingResult, source: NSString) -> String? {
    let range = match.range(at: index)
    return range.location == NSNotFound ? nil : source.substring(with: range)
  }

  private static func numericEntity(_ digits: String, radix: Int) -> String {
    guard let value = UInt32(digits, radix: radix), value > 0, let scalar = UnicodeScalar(value) else { return "\u{FFFD}" }
    return String(scalar)
  }

  private static let namedEntities = [
    "amp": "&", "AMP": "&", "lt": "<", "LT": "<", "gt": ">", "GT": ">",
    "quot": "\"", "QUOT": "\"", "apos": "'", "nbsp": "\u{00A0}",
    "copy": "©", "reg": "®", "trade": "™", "hellip": "…", "ndash": "–", "mdash": "—",
    "lsquo": "‘", "rsquo": "’", "ldquo": "“", "rdquo": "”", "laquo": "«", "raquo": "»",
    "bull": "•", "middot": "·", "times": "×", "divide": "÷", "plusmn": "±",
    "euro": "€", "pound": "£", "yen": "¥", "cent": "¢", "deg": "°",
    "ensp": "\u{2002}", "emsp": "\u{2003}", "thinsp": "\u{2009}", "zwnj": "\u{200C}", "zwj": "\u{200D}",
  ]
}
