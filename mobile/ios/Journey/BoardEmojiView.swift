import SwiftUI

struct BoardEmojiView: View {
  let item: JSON
  let size: CGSize

  private var fontSize: CGFloat { (min(size.width, size.height) * 0.72).rounded() }
  private var variant: String { BoardDisplay.variant(item) }
  private var outline: Color { variant == "sticker" ? .white : .clear }
  private var character: String {
    let char = item["content"]["char"].string
    let legacy = item["content"]["emoji"].string
    return char.isEmpty ? legacy.isEmpty ? "✨" : legacy : char
  }

  var body: some View {
    Text(character).font(.system(size: fontSize))
      .shadow(color: outline, radius: 0, x: fontSize * 0.04)
      .shadow(color: outline, radius: 0, x: -fontSize * 0.04)
      .shadow(color: outline, radius: 0, y: fontSize * 0.04)
      .shadow(color: outline, radius: 0, y: -fontSize * 0.04)
      .shadow(color: variant == "plain" ? .clear : .black.opacity(0.2), radius: fontSize * 0.06, y: fontSize * 0.1)
      .offset(y: variant == "shadow" ? -fontSize * 0.04 : 0)
      .frame(width: size.width, height: size.height)
      .accessibilityLabel("表情，\(character)")
  }
}
