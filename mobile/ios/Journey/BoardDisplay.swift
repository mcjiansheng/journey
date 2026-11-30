import SwiftUI

/// Sticker and stroke presentation rules from app/src/board.js.
enum BoardDisplay {
  static let pen = tokens("ink", ["default", "accent", "red", "orange", "blue", "purple"])
  static let highlighter = tokens("hl", ["yellow", "green", "blue", "pink"])
  static let note = tokens("note", ["yellow", "green", "blue", "pink", "purple", "gray"])
  static let noteNames = [
    "yellow": "暖黄", "green": "薄荷", "blue": "晴空", "pink": "淡粉", "purple": "香芋", "gray": "浅灰",
  ]
  static let imageFrames = [
    ["none", "无边框"], ["polaroid", "拍立得"], ["tape", "胶带"], ["stamp", "邮票"],
    ["circle", "圆形"], ["card", "卡片"], ["sticker", "透明贴纸"],
  ]
  static let galleryInsets = [
    "none": [0, 0, 0, 0], "tape": [0, 0, 0, 0], "card": [6, 6, 6, 6], "polaroid": [8, 8, 30, 8],
  ]
  private static let mapCardVariants = [
    ["plain", "圆角卡片"], ["flat", "扁平"], ["polaroid", "相纸"], ["outline", "描边"],
  ]
  static let styleVariants = [
    "note": [["plain", "纯色"], ["lined", "横线"], ["grid", "方格"], ["kraft", "牛皮纸"], ["tape", "胶带"], ["torn", "撕边"]],
    "text": [["plain", "默认"], ["hand", "手写"], ["marker", "荧光底"], ["outline", "描边"], ["label", "标签"]],
    "emoji": [["plain", "原样"], ["sticker", "贴纸白边"], ["shadow", "投影"]],
    "todo": [["plain", "卡片"], ["paper", "便签纸"], ["glass", "玻璃"]],
    "section": [["plain", "浅底"], ["dashed", "虚线框"], ["solid", "实色标题"]],
    "countdown": [["plain", "渐变"], ["flip", "翻页"], ["calendar", "日历"], ["ring", "圆环"]],
    "clock": [["plain", "表盘"], ["digital", "数字"], ["minimal", "极简"], ["sky", "天色"]],
    "expense": [["plain", "卡片"], ["receipt", "小票"], ["ring", "圆环"], ["minimal", "极简"]],
    "place": mapCardVariants, "places": mapCardVariants, "route": mapCardVariants,
  ]
  static let mapStyles = [["standard", "标准"], ["light", "浅色"], ["dark", "深色"], ["satellite", "卫星"], ["sketch", "手绘"]]
  static let colorableTypes = ["note", "todo", "section"]
  private static let noteAliases = ["mint": "green", "sky": "blue", "lavender": "purple", "orange": "yellow"]
  static let widgetSizes = ["S": [168, 168], "M": [352, 168], "L": [352, 352]]
  static let widgetKinds = [
    "activity": ["S", "M"], "day": ["S", "M", "L"], "place": ["S", "M"], "route": ["M", "L"],
    "countdown": ["S", "M"], "clock": ["S", "M"], "expense": ["S", "M"], "places": ["M", "L"],
  ]
  static let highlighterWidth: CGFloat = 16
  static let highlighterOpacity = 0.45

  static func arrangedItems(_ items: [JSON]) -> [JSON] {
    BoardItems.active(items).filter { item in
      let type = item["content"]["type"].string
      return type != "link" && type != "shape"
    }.enumerated().sorted { left, right in
      let leftZ = left.element["z"].number
      let rightZ = right.element["z"].number
      return leftZ == rightZ ? left.offset < right.offset : leftZ < rightZ
    }.map(\.element)
  }

  private static func tokens(_ prefix: String, _ names: [String]) -> [String: String] {
    Dictionary(uniqueKeysWithValues: names.map { ($0, "\(prefix)-\($0)") })
  }

  static func noteColor(_ color: String) -> String {
    let color = noteAliases[color] ?? color
    return note[color] == nil ? "yellow" : color
  }

  static func noteToken(_ color: String) -> String { "note-\(noteColor(color))" }

  static func strokeLook(tool: String, color: String, size: CGFloat?) -> (token: String, width: CGFloat, opacity: Double) {
    if tool == "highlighter" {
      return (highlighter[color] ?? "hl-yellow", highlighterWidth, highlighterOpacity)
    }
    return (pen[color] ?? "ink-default", size ?? 4, 1)
  }

  static func isHighlighter(_ item: JSON) -> Bool {
    item["content"]["type"].string == "stroke"
      && (item["content"]["tool"].string == "highlighter" || item["style"]["tool"].string == "highlighter")
  }

  static func framesFor(_ item: JSON) -> [[String]]? {
    switch item["content"]["type"].string {
    case "image": imageFrames
    case "gallery": imageFrames.filter { galleryInsets[$0[0]] != nil }
    default: nil
    }
  }

  static func variantsFor(_ item: JSON) -> [[String]]? {
    let content = item["content"]
    let type = content["type"].string
    return styleVariants[type == "widget" ? content["kind"].string : type]
  }

  static func variant(_ item: JSON) -> String {
    let style = item["style"]["variant"].string
    return variantsFor(item)?.contains { $0[0] == style } == true ? style : "plain"
  }

  static func frameStyle(_ item: JSON) -> String {
    let style = item["style"]["frameStyle"].string
    if style.isEmpty && item["content"]["type"].string == "image" && item["style"]["polaroid"].bool {
      return "polaroid"
    }
    return framesFor(item)?.contains { $0[0] == style } == true ? style : "none"
  }

  static func widgetSize(_ item: JSON) -> String {
    let allowed = widgetKinds[item["content"]["kind"].string] ?? ["S"]
    let size = item["style"]["size"].string
    return allowed.contains(size) ? size : allowed[0]
  }

  static func galleryPadding(_ frameStyle: String) -> EdgeInsets {
    let values = galleryInsets[frameStyle] ?? [0, 0, 0, 0]
    return EdgeInsets(top: CGFloat(values[0]), leading: CGFloat(values[3]),
                      bottom: CGFloat(values[2]), trailing: CGFloat(values[1]))
  }

  static func ratioValue(_ ratio: String) -> CGFloat {
    let parts = ratio.split(separator: ":", omittingEmptySubsequences: false)
    guard parts.count >= 2, let a = Double(parts[0]), let b = Double(parts[1]), a > 0, b > 0 else {
      return 1
    }
    return a / b
  }

  static func galleryFrameSize(_ width: CGFloat, ratio: String, frameStyle: String) -> CGSize {
    let pad = galleryPadding(frameStyle)
    let inner = max(40, width - pad.leading - pad.trailing)
    return CGSize(width: floor(width + 0.5),
                  height: floor(inner / ratioValue(ratio) + pad.top + pad.bottom + 0.5))
  }

  static func itemRotation(_ item: JSON) -> Double {
    let rotation = item["frame"]["rotation"].number
    return rotation == 0 ? item["style"]["tilt"].number : rotation
  }
}

extension DesignTokens.Colors {
  func boardColor(_ name: String) -> Color {
    switch name {
    case "note-yellow": noteYellow
    case "note-green": noteGreen
    case "note-blue": noteBlue
    case "note-pink": notePink
    case "note-purple": notePurple
    case "note-gray": noteGray
    case "ink-accent": primary
    case "ink-red": inkRed
    case "ink-orange": inkOrange
    case "ink-blue": inkBlue
    case "ink-purple": inkPurple
    case "hl-yellow": hlYellow
    case "hl-green": hlGreen
    case "hl-blue": hlBlue
    case "hl-pink": hlPink
    case "ink-default", "text": text
    default: text
    }
  }
}
