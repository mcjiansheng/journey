import SwiftUI

struct BoardView: View {
  @EnvironmentObject private var store: JourneyStore
  let tabBarTop: CGFloat?

  var body: some View {
    if let trip = store.selectedTrip, !store.snapshot.isNull, let board = store.boardList.first {
      let key = "journey.boardViewport/\(store.user.id)/\(trip)/\(board.id)"
      BoardScreen(
        boards: store.boards, board: board, tripID: trip, baseURL: store.baseURL,
        viewportKey: key, tabBarTop: tabBarTop)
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
  let board: JSON
  let tripID: String
  let baseURL: String
  let viewportKey: String
  let tabBarTop: CGFloat?

  var body: some View {
    let current = boards.tripID == tripID && boards.boardID == board.id
    BoardCanvasView(
      items: BoardDisplay.arrangedItems(current ? boards.items : []),
      ready: current && !boards.loading, background: board["payload"]["background"].string,
      tripID: tripID, baseURL: baseURL, viewportKey: viewportKey, tabBarTop: tabBarTop)
  }
}
