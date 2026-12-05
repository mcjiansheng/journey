import SwiftUI

struct BoardMediaTapeView: View {
  @Environment(\.colorScheme) private var colorScheme
  var size: CGSize
  var body: some View {
    ZStack(alignment: .topLeading) {
      Rectangle().fill(tape).frame(width: 64, height: 20)
        .rotationEffect(.degrees(-38)).offset(x: -18, y: -6)
      Rectangle().fill(tape).frame(width: 64, height: 20)
        .rotationEffect(.degrees(-38)).offset(x: size.width - 46, y: size.height - 14)
    }.frame(width: size.width, height: size.height, alignment: .topLeading)
      .shadow(color: .black.opacity(0.13), radius: 1, y: 1)
      .allowsHitTesting(false).accessibilityHidden(true)
  }
  private var tape: Color {
    colorScheme == .dark
      ? Color(red: 233 / 255, green: 212 / 255, blue: 143 / 255).opacity(160 / 255)
      : Color(red: 243 / 255, green: 227 / 255, blue: 166 / 255).opacity(184 / 255)
  }
}
