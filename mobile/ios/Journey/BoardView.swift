import SwiftUI

struct BoardView: View {
  @EnvironmentObject private var store: JourneyStore
  @Binding var selectedBoardID: String?
  @State private var renameRequest: String?
  let tabBarTop: CGFloat?
  let onOpen: (BoardWidgetDestination) -> Void

  init(tabBarTop: CGFloat?, selectedBoardID: Binding<String?>, onOpen: @escaping (BoardWidgetDestination) -> Void) {
    self.tabBarTop = tabBarTop
    _selectedBoardID = selectedBoardID
    self.onOpen = onOpen
  }

  var body: some View {
    if let trip = store.selectedTrip, !store.snapshot.isNull,
       let board = store.boardList.first(where: { $0.id == store.currentBoardID(selected: selectedBoardID) }) {
      let key = "journey.boardViewport/\(store.user.id)/\(trip)/\(board.id)"
      BoardScreen(
        boards: store.boards, presence: store.presence, board: board, tripID: trip, accountID: store.user.id,
        baseURL: store.baseURL,
        viewportKey: key, tabBarTop: tabBarTop, renameRequest: renameRequest,
        onSwitch: select, onCreate: create, onRenamePresented: { renameRequest = nil }, onOpen: onOpen)
        .id(key)
        .task(id: key) { await open(board.id, trip: trip) }
        .navigationTitle(BoardList.title(board))
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: store.boardList.map(\.id)) {
          if !store.boardList.contains(where: { $0.id == selectedBoardID }) { select(board.id) }
        }
    }
  }

  private func open(_ boardID: String, trip: String) async {
    let account = store.user.id
    if boardID == BoardList.defaultID && BoardList.active(store.objects).isEmpty {
      do {
        try await store.mutate(
          kind: "create", type: "board", patch: .object(["title": .string(BoardList.defaultTitle)]),
          id: boardID, expectedTrip: trip, expectedAccount: account)
      } catch {
        store.error = error.localizedDescription
      }
    }
    if !Task.isCancelled && store.selectedTrip == trip && store.user.id == account {
      await store.boards.open(boardID)
    }
  }

  private func select(_ boardID: String) {
    guard let trip = store.selectedTrip else { return }
    selectedBoardID = boardID
    var context = store.cache.contexts[trip] ?? .object([:])
    context["board"]["boardId"] = .string(boardID)
    store.cache.contexts[trip] = context
    store.perform {
      _ = try await store.api("/api/navigation", method: "PUT", body: .object([
        "tripId": .string(trip), "context": context,
      ]))
    }
  }

  private func create() async throws {
    let trip = store.selectedTrip
    let account = store.user.id
    let id = try await store.createBoard()
    guard store.selectedTrip == trip, store.user.id == account else { return }
    renameRequest = id
    select(id)
  }
}

private struct BoardScreen: View {
  @EnvironmentObject private var journey: JourneyStore
  @Environment(\.journeyPalette) private var palette
  @Environment(\.journeyFlat) private var flat
  @Environment(\.colorScheme) private var colorScheme
  @ObservedObject var boards: BoardStore
  @ObservedObject var presence: BoardPresence
  @StateObject private var edits: BoardEditSession
  @StateObject private var imageExport = BoardImageExportController()
  @State private var exportRequest: UUID?
  let board: JSON
  let tripID: String
  let accountID: String
  let baseURL: String
  let viewportKey: String
  let tabBarTop: CGFloat?
  let renameRequest: String?
  let onSwitch: (String) -> Void
  let onCreate: () async throws -> Void
  let onRenamePresented: () -> Void
  let onOpen: (BoardWidgetDestination) -> Void

  init(boards: BoardStore, presence: BoardPresence, board: JSON, tripID: String, accountID: String,
       baseURL: String, viewportKey: String, tabBarTop: CGFloat?, renameRequest: String?,
       onSwitch: @escaping (String) -> Void, onCreate: @escaping () async throws -> Void,
       onRenamePresented: @escaping () -> Void, onOpen: @escaping (BoardWidgetDestination) -> Void) {
    self.boards = boards
    self.presence = presence
    self.board = board
    self.tripID = tripID
    self.accountID = accountID
    self.baseURL = baseURL
    self.viewportKey = viewportKey
    self.tabBarTop = tabBarTop
    self.renameRequest = renameRequest
    self.onSwitch = onSwitch
    self.onCreate = onCreate
    self.onRenamePresented = onRenamePresented
    self.onOpen = onOpen
    _edits = StateObject(wrappedValue: BoardEditSession(store: boards))
  }

  var body: some View {
    let current = boards.tripID == tripID && boards.boardID == board.id
    let items = current ? boards.activeItems : []
    let ready = current && !boards.loading
    let others = Array(journey.snapshot["members"].array.filter {
      !$0["userId"].string.isEmpty && $0["userId"].string != accountID
    }.prefix(3))
    BoardCanvasView(
      session: edits, presence: presence, items: items, arranged: BoardDisplay.arrangedItems(items), ready: ready,
      tripID: tripID, accountID: accountID, baseURL: baseURL, viewportKey: viewportKey,
      tabBarTop: tabBarTop, exportRequest: exportRequest, onExport: export, onOpen: onOpen)
      .environment(\.boardImageExportCapture, imageExport.capture)
      .onAppear {
        presence.attach(trip: tripID, board: board.id)
        if ready { presence.beat() }
      }
      .onDisappear { presence.detach(trip: tripID, board: board.id) }
      .onChange(of: ready) { if ready { presence.beat() } }
      .toolbar {
        if !others.isEmpty {
          ToolbarItem(placement: .topBarLeading) {
            BoardPeerAvatars(members: others, onBoard: presence.boardPeers)
          }.journeyOwnGlass()
        }
        ToolbarItem(placement: .principal) {
          BoardManagementMenu(
            session: edits, board: board, currentCount: items.count, ready: ready,
            exporting: imageExport.isExporting, renameRequest: renameRequest,
            onSwitch: onSwitch, onCreate: onCreate, onRenamePresented: onRenamePresented,
            onExport: { exportRequest = UUID() })
        }
      }
      .boardImageExportPresentation(imageExport)
      .onDisappear { imageExport.cancel() }
  }

  private func export(_ galleryIndices: [String: Int]) {
    guard boards.tripID == tripID, boards.boardID == board.id else { return }
    imageExport.start(BoardImageExportController.Request(
      items: boards.activeItems, snapshot: journey.snapshot, tripID: tripID, accountID: accountID,
      baseURL: baseURL, boardTitle: BoardList.title(board), palette: palette, flat: flat,
      colorScheme: colorScheme, galleryIndices: galleryIndices))
  }
}
