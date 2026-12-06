import SwiftUI

struct BoardManagementDeletedView: View {
  @Environment(\.dismiss) private var dismiss
  @EnvironmentObject private var store: JourneyStore
  @ObservedObject var session: BoardEditSession
  let restoreBoard: (JSON) -> Void

  var body: some View {
    NavigationStack {
      List {
        if !store.deletedBoards.isEmpty {
          Section("白板") {
            ForEach(store.deletedBoards) { board in
              HStack {
                VStack(alignment: .leading, spacing: 4) {
                  Text(BoardList.title(board)).lineLimit(2)
                  Text("整块白板及其内容").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if store.canRestoreBoard {
                  Button("恢复") { restoreBoard(board) }
                    .accessibilityIdentifier("board.deleted.restore." + board.id)
                } else {
                  Text("需创建者或管理员恢复")
                    .font(.caption).foregroundStyle(.secondary)
                }
              }
            }
          }
        }
        Section {
          if session.recentItems.isEmpty {
            Text("没有已删除的内容").foregroundStyle(.secondary)
          } else {
            ForEach(session.recentItems) { item in
              HStack {
                VStack(alignment: .leading, spacing: 4) {
                  Text(BoardEditContent.recentTitle(item)).lineLimit(2)
                  if item["updatedAt"].number > 0 {
                    Text("删除于 " + Date(timeIntervalSince1970: item["updatedAt"].number / 1000)
                      .formatted(date: .omitted, time: .shortened))
                      .font(.caption).foregroundStyle(.secondary)
                  }
                }
                Spacer()
                Button("恢复") { Task { await session.restore(item.id) } }
                  .accessibilityIdentifier("board.deleted.restore." + item.id)
              }
            }
          }
        } header: {
          if !store.deletedBoards.isEmpty { Text("对象") }
        }
      }
      .navigationTitle("最近删除")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("完成") { dismiss() }.accessibilityIdentifier("board.deletions.done")
        }
      }
    }
  }
}
