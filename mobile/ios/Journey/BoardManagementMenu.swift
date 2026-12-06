import SwiftUI

struct BoardManagementMenu: View {
  @EnvironmentObject private var store: JourneyStore
  @ObservedObject var session: BoardEditSession
  @State private var renaming: JSON?
  @State private var deleting: JSON?
  @State private var showDeleted = false
  @State private var working = false
  @State private var counts: [String: Int] = [:]
  let board: JSON
  let currentCount: Int
  let ready: Bool
  let exporting: Bool
  let renameRequest: String?
  let onSwitch: (String) -> Void
  let onCreate: () async throws -> Void
  let onRenamePresented: () -> Void
  let onExport: () -> Void

  var body: some View {
    Menu {
      ForEach(store.boardList) { row in
        let count = row.id == board.id ? currentCount : counts[row.id]
        Button {
          if row.id != board.id { onSwitch(row.id) }
        } label: {
          // A menu row shows a second text as its subtitle.
          Text(BoardList.title(row))
          if let count { Text("\(count) 项") }
          Image(systemName: row.id == board.id ? "checkmark" : "rectangle")
        }
        .accessibilityIdentifier("board.switch." + row.id)
        .accessibilityAddTraits(row.id == board.id ? [.isSelected] : [])
      }
      Divider()
      Button("新建白板", systemImage: "plus") { run(onCreate) }
        .disabled(store.boardList.count >= BoardList.limit)
        .accessibilityIdentifier("board.create")
      Button("重命名当前白板", systemImage: "pencil") { renaming = board }
        .accessibilityIdentifier("board.rename")
      Button("最近删除…", systemImage: "trash") { showDeleted = true }
        .accessibilityIdentifier("board.deletions")
      Button("导出为图片", systemImage: "photo") { onExport() }
        .disabled(!ready || currentCount == 0 || exporting)
        .accessibilityIdentifier("board.export")
      Button("删除当前白板", systemImage: "trash", role: .destructive) { deleting = board }
        .disabled(store.boardList.count <= 1 || !store.canDeleteBoard)
        .accessibilityIdentifier("board.delete")
    } label: {
      HStack(spacing: 6) {
        Image(systemName: "rectangle.split.2x2")
        Text(BoardList.title(board)).lineLimit(1)
        Image(systemName: "chevron.down").font(.caption.weight(.semibold))
      }
      .font(.headline)
      .frame(minHeight: 44)
      .contentShape(Rectangle())
    }
    .accessibilityLabel("当前白板：" + BoardList.title(board) + "，切换或管理白板")
    .accessibilityIdentifier("board.switcher")
    .disabled(working || exporting)
    .sheet(item: $renaming) { target in
      BoardManagementRenameView(board: target) { title in
        run { try await store.renameBoard(target, title: title) }
      }
    }
    .sheet(isPresented: $showDeleted) {
      BoardManagementDeletedView(session: session) { target in
        run {
          try await store.restoreBoard(target)
          showDeleted = false
          onSwitch(target.id)
        }
      }
    }
    .confirmationDialog("删除白板", isPresented: deletePresented, presenting: deleting) { target in
      Button("删除", role: .destructive) { delete(target) }
        .accessibilityIdentifier("board.delete.confirm")
      Button("取消", role: .cancel) { }
    } message: { target in
      Text("删除「" + BoardList.title(target) + "」？\n" + deleteMessage)
    }
    .task(id: store.boardList.map(\.id)) {
      guard let trip = store.selectedTrip else { return }
      var next: [String: Int] = [:]
      for row in store.boardList where row.id != board.id {
        next[row.id] = store.boards.cachedCount(tripID: trip, boardID: row.id)
      }
      counts = next
    }
    .onChange(of: renameRequest, initial: true) {
      if renameRequest == board.id {
        renaming = board
        onRenamePresented()
      }
    }
  }

  private var deletePresented: Binding<Bool> {
    Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })
  }

  private var deleteMessage: String {
    currentCount > 0
      ? "白板上的 \(currentCount) 个对象会一起移到最近删除，可以随白板一起恢复。"
      : "可以在「最近删除」中恢复。"
  }

  private func delete(_ target: JSON) {
    let boards = store.boardList
    guard boards.count > 1, store.canDeleteBoard,
          let index = boards.firstIndex(where: { $0.id == target.id }) else { return }
    let neighbor = boards[index + 1 < boards.count ? index + 1 : index - 1]
    run {
      try await store.deleteBoard(target)
      onSwitch(neighbor.id)
    }
  }

  private func run(_ action: @escaping @MainActor () async throws -> Void) {
    working = true
    Task { @MainActor in
      defer { working = false }
      do { try await action() }
      catch { session.error = error.localizedDescription }
    }
  }
}
