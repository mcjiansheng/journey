import SwiftUI

struct BoardStickerPicker: View {
  @Environment(\.dismiss) private var dismiss
  @Environment(\.journeyPalette) private var palette
  let baseURL: String
  let onChoose: (String, String, String) -> Void
  let onWidget: (BoardWidgetChoice) -> Void
  let onSticker: (JSON) -> Void
  let onGallery: () -> Void

  var body: some View {
    NavigationStack {
      List {
        NavigationLink {
          BoardWidgetLibrary(baseURL: baseURL) { choice in onWidget(choice); dismiss() }
        } label: { Label("小组件", systemImage: "square.grid.2x2") }
          .accessibilityIdentifier("board.add.widgets")
        Section("便签") {
          LazyVGrid(columns: [GridItem(.adaptive(minimum: 88))], spacing: 12) {
            ForEach(["yellow", "green", "blue", "pink", "purple", "gray"], id: \.self) { color in
              Button {
                onChoose("note", color, "")
                dismiss()
              } label: {
                Text(BoardDisplay.noteNames[color] ?? color)
                  .foregroundStyle(palette.text).frame(maxWidth: .infinity, minHeight: 64)
                  .background(palette.boardColor(BoardDisplay.noteToken(color)), in: RoundedRectangle(cornerRadius: 8))
              }.buttonStyle(.plain).accessibilityLabel("\(BoardDisplay.noteNames[color] ?? color)便签")
                .accessibilityIdentifier("board.add.note." + color)
            }
          }.padding(.vertical, 8)
        }
        Button("图库", systemImage: "photo.on.rectangle.angled") { onGallery(); dismiss() }
          .accessibilityIdentifier("board.add.gallery")
        Button("待办", systemImage: "checklist") { onChoose("todo", "gray", ""); dismiss() }
          .accessibilityIdentifier("board.add.todo")
        Button("分区", systemImage: "rectangle.dashed") { onChoose("section", "blue", ""); dismiss() }
          .accessibilityIdentifier("board.add.section")
        NavigationLink {
          BoardEmojiPicker(onChoose: { char in
            onChoose("emoji", "", char)
            dismiss()
          }, onSticker: { sticker in
            onSticker(sticker)
            dismiss()
          })
        } label: { Label("表情", systemImage: "face.smiling") }
          .accessibilityIdentifier("board.add.emoji")
      }
      .navigationTitle("添加内容")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
    }.presentationDetents([.medium, .large])
  }
}
