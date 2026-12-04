import SwiftUI

struct BoardView: View {
  @EnvironmentObject private var store: JourneyStore
  let tabBarTop: CGFloat?
  let onOpen: (BoardWidgetDestination) -> Void

  var body: some View {
    if let trip = store.selectedTrip, !store.snapshot.isNull, let board = store.boardList.first {
      let key = "journey.boardViewport/\(store.user.id)/\(trip)/\(board.id)"
      BoardScreen(
        boards: store.boards, board: board, tripID: trip, accountID: store.user.id, baseURL: store.baseURL,
        viewportKey: key, tabBarTop: tabBarTop, onOpen: onOpen)
        .id(key)
        .task(id: key) { await open(board.id, trip: trip) }
        .navigationTitle(BoardList.title(board))
        .navigationBarTitleDisplayMode(.inline)
    }
  }

  private func open(_ boardID: String, trip: String) async {
    if boardID == BoardList.defaultID && BoardList.active(store.objects).isEmpty {
      do {
        try await store.mutate(
          kind: "create", type: "board", patch: .object(["title": .string(BoardList.defaultTitle)]),
          id: boardID, expectedTrip: trip, expectedAccount: store.user.id)
      } catch {
        store.error = error.localizedDescription
      }
    }
    if !Task.isCancelled && store.selectedTrip == trip {
      await store.boards.open(boardID)
    }
  }
}

private struct BoardScreen: View {
  @ObservedObject var boards: BoardStore
  @StateObject private var edits: BoardEditSession
  let board: JSON
  let tripID: String
  let accountID: String
  let baseURL: String
  let viewportKey: String
  let tabBarTop: CGFloat?
  let onOpen: (BoardWidgetDestination) -> Void

  init(boards: BoardStore, board: JSON, tripID: String, accountID: String, baseURL: String,
       viewportKey: String, tabBarTop: CGFloat?, onOpen: @escaping (BoardWidgetDestination) -> Void) {
    self.boards = boards
    self.board = board
    self.tripID = tripID
    self.accountID = accountID
    self.baseURL = baseURL
    self.viewportKey = viewportKey
    self.tabBarTop = tabBarTop
    self.onOpen = onOpen
    _edits = StateObject(wrappedValue: BoardEditSession(store: boards))
  }

  var body: some View {
    let current = boards.tripID == tripID && boards.boardID == board.id
    let items = current ? boards.activeItems : []
    BoardCanvasView(
      session: edits, items: items, arranged: BoardDisplay.arrangedItems(items), ready: current && !boards.loading,
      tripID: tripID, accountID: accountID, baseURL: baseURL, viewportKey: viewportKey, tabBarTop: tabBarTop, onOpen: onOpen)
  }
}
