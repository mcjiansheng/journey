import SwiftUI

struct BoardDrawingTools: View {
  static let additionalHeight: CGFloat = 58

  @Environment(\.journeyPalette) private var palette
  let tool: BoardCanvasTool
  @Binding var options: BoardDrawingOptions
  let pointMode: Bool
  let selectTool: (BoardCanvasTool) -> Void
  let togglePoints: () -> Void

  private let penColors = [
    (id: "default", name: "墨色"), (id: "accent", name: "主题色"),
    (id: "red", name: "红"), (id: "orange", name: "橙"),
    (id: "blue", name: "蓝"), (id: "purple", name: "紫"),
  ]
  private let highlighterColors = [
    (id: "yellow", name: "黄"), (id: "green", name: "绿"),
    (id: "blue", name: "蓝"), (id: "pink", name: "粉"),
  ]

  var body: some View {
    VStack(spacing: 6) {
      HStack(spacing: 0) {
        toolButton("画笔", symbol: "pencil.tip", tool: .pen)
        toolButton("荧光笔", symbol: "highlighter", tool: .highlighter)
        toolButton("橡皮", symbol: "eraser", tool: .eraser)
        Button(action: togglePoints) {
          Label(pointMode ? "取消逐点绘制" : "逐点绘制", systemImage: pointMode ? "xmark" : "hand.point.up.left")
            .labelStyle(.iconOnly)
            .frame(width: 44, height: 44)
            .background(pointMode ? palette.accent.opacity(0.13) : .clear, in: RoundedRectangle(cornerRadius: 10))
            .contentShape(Rectangle())
        }
        .foregroundStyle(pointMode ? palette.accent : palette.text)
        .accessibilityIdentifier("board.drawing.points")
        .accessibilityAddTraits(pointMode ? [.isSelected] : [])
        .disabled(!tool.drawsStroke)
      }
      .padding(4)
      .modifier(BoardMenuSurface())
      .boardInputExcluded()

      if tool == .pen || tool == .highlighter {
        VStack(spacing: 0) {
          HStack(spacing: 0) {
            ForEach(tool == .pen ? penColors : highlighterColors, id: \.id) { choice in
              colorButton(choice.id, name: choice.name)
            }
          }
          if tool == .pen {
            HStack(spacing: 0) {
              ForEach([2, 4, 8], id: \.self) { size in
                Button {
                  options.penSize = size
                } label: {
                  Circle().fill(palette.text)
                    .frame(width: CGFloat(size) * 1.5, height: CGFloat(size) * 1.5)
                    .frame(width: 44, height: 44)
                    .background(options.penSize == size ? palette.accent.opacity(0.13) : .clear,
                                in: RoundedRectangle(cornerRadius: 10))
                    .contentShape(Rectangle())
                }
                .accessibilityLabel("粗细 \(size) 像素")
                .accessibilityIdentifier("board.drawing.size.\(size)")
                .accessibilityAddTraits(options.penSize == size ? [.isSelected] : [])
              }
            }
          }
        }
        .padding(4)
        .modifier(BoardMenuSurface())
        .boardInputExcluded()
        .accessibilityElement(children: .contain)
        .accessibilityLabel(tool == .pen ? "画笔选项" : "荧光笔选项")
      }
    }
    .buttonStyle(.plain)
    .font(.subheadline.weight(.medium))
  }

  private func toolButton(_ title: String, symbol: String, tool choice: BoardCanvasTool) -> some View {
    Button { selectTool(choice) } label: {
      Label(title, systemImage: symbol).labelStyle(.iconOnly)
        .frame(width: 44, height: 44)
        .background(tool == choice ? palette.accent.opacity(0.13) : .clear, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }
    .foregroundStyle(tool == choice ? palette.accent : palette.text)
    .accessibilityIdentifier("board.tools." + choice.rawValue)
    .accessibilityAddTraits(tool == choice ? [.isSelected] : [])
  }

  private func colorButton(_ id: String, name: String) -> some View {
    let pen = tool == .pen
    let selected = (pen ? options.penColor : options.highlighterColor) == id
    let token = BoardDisplay.strokeLook(tool: pen ? "pen" : "highlighter", color: id, size: nil).token
    return Button {
      if pen { options.penColor = id } else { options.highlighterColor = id }
    } label: {
      Circle().fill(palette.boardColor(token))
        .frame(width: 24, height: 24)
        .overlay {
          if selected {
            Circle().strokeBorder(palette.surface, lineWidth: 2).padding(3)
          }
        }
        .frame(width: 44, height: 44)
        .background(selected ? palette.accent.opacity(0.13) : .clear, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }
    .accessibilityLabel((pen ? "画笔颜色 " : "荧光笔颜色 ") + name)
    .accessibilityIdentifier("board.drawing.color." + id)
    .accessibilityAddTraits(selected ? [.isSelected] : [])
  }
}

struct BoardDrawingPointControls: View {
  @Environment(\.journeyPalette) private var palette
  let canFinish: Bool
  let move: (CGSize) -> Void
  let mark: () -> Void
  let finish: () -> Void

  var body: some View {
    HStack(spacing: 0) {
      direction("向左移动", symbol: "arrow.left", id: "left", offset: CGSize(width: -24, height: 0))
      direction("向右移动", symbol: "arrow.right", id: "right", offset: CGSize(width: 24, height: 0))
      direction("向上移动", symbol: "arrow.up", id: "up", offset: CGSize(width: 0, height: -24))
      direction("向下移动", symbol: "arrow.down", id: "down", offset: CGSize(width: 0, height: 24))
      pointButton("添加点", symbol: "plus.circle", id: "mark", action: mark)
      pointButton("完成笔迹", symbol: "checkmark", id: "finish", action: finish)
        .disabled(!canFinish)
    }
    .labelStyle(.iconOnly)
    .font(.subheadline.weight(.medium))
    .buttonStyle(.plain)
    .foregroundStyle(palette.text)
    .padding(4)
    .modifier(BoardMenuSurface())
    .boardInputExcluded()
  }

  private func direction(_ title: String, symbol: String, id: String, offset: CGSize) -> some View {
    pointButton(title, symbol: symbol, id: id) { move(offset) }
  }

  private func pointButton(_ title: String, symbol: String, id: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Label(title, systemImage: symbol)
        .frame(width: 44, height: 44)
        .contentShape(Rectangle())
    }
    .accessibilityIdentifier("board.drawing.point." + id)
  }
}
