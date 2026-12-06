import SwiftUI

extension DesignTokens.Colors {
  /// `--peer-1` … `--peer-4` for a presence `colorIndex` (Board.jsx `peerColor`).
  func peer(_ colorIndex: Int) -> Color {
    [peer1, peer2, peer3, peer4][((colorIndex % 4) + 4) % 4]
  }
}

/// Another member's selection on an item (BoardItem.jsx `.box.peer` and `.who`): a 2-point
/// frame in their color, dashed while they edit it, with their name above the top-left
/// corner. Drawn in the item's own space, so it rotates with the item; line, corner and
/// label are divided by the zoom to keep their size on screen (`--ik` on the web).
struct BoardPeerBox: View {
  @Environment(\.journeyPalette) private var palette
  let selection: BoardPresence.Selection
  let zoom: CGFloat

  var body: some View {
    let k = 1 / max(zoom, 0.05)
    let color = palette.peer(selection.colorIndex)
    RoundedRectangle(cornerRadius: 6 * k)
      .strokeBorder(color, style: StrokeStyle(lineWidth: 2 * k, dash: selection.editing ? [6 * k, 6 * k] : []))
      .overlay(alignment: .topLeading) {
        // As `.who`: inside the 2-point border, 3 points above the box, scaled from its
        // bottom-left corner.
        Text(selection.name)
          .font(.system(size: 11)).lineLimit(1).fixedSize()
          .foregroundStyle(.white)
          .padding(.horizontal, 7).padding(.vertical, 4)
          .background(color, in: UnevenRoundedRectangle(
            topLeadingRadius: 6, bottomLeadingRadius: 0, bottomTrailingRadius: 6, topTrailingRadius: 6))
          .scaleEffect(k, anchor: .bottomLeading)
          .alignmentGuide(.top) { $0[.bottom] + k }
          .alignmentGuide(.leading) { $0[.leading] - 2 * k }
      }
      .allowsHitTesting(false)
      .accessibilityHidden(true)
  }
}

/// The other members in the board's top bar, as the web header's avatar stack: up to three
/// in join order, each one on this board ringed in their presence color (App.jsx
/// `.avatar.on-board`, a 2-point gap in the surface color and a 2-point ring).
struct BoardPeerAvatars: View {
  @Environment(\.journeyPalette) private var palette
  let members: [JSON]
  let onBoard: [String: Int]

  var body: some View {
    HStack(spacing: -4) {
      ForEach(Array(members.enumerated()), id: \.element.id) { index, member in
        let userID = member["userId"].string
        let name = member["displayName"].string.isEmpty ? "同伴" : member["displayName"].string
        let ring = onBoard[userID].map(palette.peer)
        Text(String(name.prefix(1)))
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(palette.primary)
          .frame(width: 28, height: 28)
          .background(palette.selected, in: Circle())
          .overlay { Circle().strokeBorder(palette.surface, lineWidth: 2) }
          .background {
            if let ring {
              Circle().fill(ring).padding(-4)
                .overlay { Circle().fill(palette.surface).padding(-2) }
            }
          }
          .zIndex(Double(members.count - index))
          .accessibilityElement(children: .ignore)
          .accessibilityLabel(ring == nil ? name : "\(name) 正在看这块白板")
          .accessibilityIdentifier("board.peer.avatar." + userID)
      }
    }
    .padding(.horizontal, 4)
  }
}
