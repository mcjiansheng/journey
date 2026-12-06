import SwiftUI

struct BoardManagementRenameView: View {
  @Environment(\.dismiss) private var dismiss
  @FocusState private var focused: Bool
  @State private var title: String
  let board: JSON
  let save: (String) -> Void

  init(board: JSON, save: @escaping (String) -> Void) {
    self.board = board
    self.save = save
    _title = State(initialValue: board["payload"]["title"].string)
  }

  var body: some View {
    NavigationStack {
      Form {
        TextField("白板名称", text: $title)
          .focused($focused)
          .submitLabel(.done)
          .accessibilityIdentifier("board.rename.title")
          .onChange(of: title) {
            title = BoardEditContent.limited(title, to: 30)
          }
          .onSubmit { submit() }
      }
      .navigationTitle("重命名白板")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button("保存") { submit() }
            .disabled(cleanTitle.isEmpty)
            .accessibilityIdentifier("board.rename.save")
        }
      }
      .onAppear { focused = true }
    }
  }

  private var cleanTitle: String { title.trimmingCharacters(in: .whitespacesAndNewlines) }

  private func submit() {
    guard !cleanTitle.isEmpty else { return }
    if cleanTitle != board["payload"]["title"].string { save(cleanTitle) }
    dismiss()
  }
}
