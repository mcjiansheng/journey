import SwiftUI

struct BoardMediaGalleryControls: View {
  @Environment(\.journeyPalette) private var palette
  var index: Int
  var count: Int
  var size: CGSize
  var previous: () -> Void
  var next: () -> Void

  var body: some View {
    ZStack(alignment: .bottom) {
      HStack {
        Button("上一张", systemImage: "chevron.left", action: previous).boardInputExcluded()
        Spacer(minLength: 0)
        Button("下一张", systemImage: "chevron.right", action: next).boardInputExcluded()
      }.labelStyle(.iconOnly).font(.system(size: 14, weight: .semibold))
        .buttonStyle(.plain).foregroundStyle(palette.text)
        .padding(.horizontal, 8).frame(height: size.height)
      Text("\(index + 1) / \(count)").font(.system(size: 10, weight: .semibold))
        .monospacedDigit().foregroundStyle(.white)
        .padding(.horizontal, 8).padding(.vertical, 4)
        .background(.black.opacity(0.38), in: Capsule()).padding(.bottom, 8)
    }.frame(width: size.width, height: size.height)
  }
}
