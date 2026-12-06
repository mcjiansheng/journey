import SwiftUI

struct BoardCanvasView: View {
  @EnvironmentObject private var journey: JourneyStore
  @State private var scheduleItem: JSON?
  @Environment(\.journeyPalette) private var palette
  @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
  @Environment(\.scenePhase) private var scenePhase
  @AppStorage("journey.reducedMotion") private var motion = "system"
  @State private var savedViewport: BoardViewport?
  @State private var galleryIndices: [String: Int] = [:]
  @State private var manualGIFs: Set<String> = []
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
  @AppStorage("journey.boardSnap") private var snapping = true
  @ObservedObject var session: BoardEditSession
  /// 白板在线提示 (B8): what this device reports and what the other members do.
  @ObservedObject var presence: BoardPresence
  @State private var tool: BoardCanvasTool = .select
  @State private var drawingOptions = BoardDrawingOptions()
  @State private var drawing = BoardDrawingInteraction()
  @State private var press: Press?
  @State private var drag: BoardObjectTransform?
  @State private var preview = BoardTransformPreview()
  @State private var movingViewport: BoardViewport?
  @State private var pinchBase: BoardViewport?
  @State private var marquee: CGRect?
  @State private var marqueeBase: Set<String>?
  @State private var reclick: Task<Void, Never>?
  @State private var lastTap: (id: String, point: CGPoint, at: TimeInterval)?
  @State private var context: ContextMenu?
  @State private var popupVisible = false
  @State private var excluded: [CGRect] = []
  @State private var showStickers = false
  @State private var pendingSticker: Sticker?
  @StateObject private var media = BoardMediaImports()
  @State private var mediaPicker: MediaPicker?
  @State private var showPhotoSources = false
  @State private var imagePoint: CGPoint?

  private enum MediaTarget { case image(CGPoint?), gallery, append(String) }
  private struct MediaPicker: Identifiable {
    let id = UUID()
    let target: MediaTarget
    let limit: Int
    var camera = false
  }

  private struct Press {
    var point: CGPoint
    var viewport: BoardViewport
    var item: JSON?
    var handle: String?
  }

  private struct ContextMenu {
    var point: CGPoint
    var item: Bool
  }

  private enum Sticker {
    case basic(type: String, color: String, char: String)
    case widget(BoardWidgetChoice)
    case accountSticker(JSON)
    case gallery
  }
  let items: [JSON]
  let arranged: [JSON]
  let ready: Bool
  let tripID: String
  let accountID: String
  let baseURL: String
  let viewportKey: String
  let tabBarTop: CGFloat?
  let exportRequest: UUID?
  let onExport: ([String: Int]) -> Void
  let onOpen: (BoardWidgetDestination) -> Void

  private var reduceMotion: Bool { motion == "true" || (motion == "system" && systemReduceMotion) }

  private var mediaContext: BoardMediaContext {
    BoardMediaContext(session: session, journey: journey, tripID: tripID, accountID: accountID)
  }

  var body: some View {
    GeometryReader { geometry in
      // The custom tab bar can overlay TabView's content. Reserve only the overlap.
      let overlap = tabBarTop.map { max(0, geometry.frame(in: .global).maxY - $0) } ?? 0
      let size = CGSize(width: geometry.size.width, height: max(0, geometry.size.height - overlap))
      let viewport = currentViewport(at: size)
      let display = movingViewport ?? viewport
      let visible = worldArea(display, size: size)
      let eligible = Array(BoardGIFPlayback.eligibleIDs(arranged, galleryIndices: galleryIndices,
                                                        viewport: display, stage: size).prefix(BoardGIFPlayback.limit))
      let playing = scenePhase == .active
        ? BoardGIFPlayback.selectedIDs(eligible, manual: reduceMotion ? manualGIFs : nil) : []
      let eligibleIDs = Set(eligible)
      let remote = presence.remoteLive
      let peers = presence.selections
      // This device's gesture wins over a peer's live frame (Board.jsx `frameOf`).
      let selection = BoardSelectionShape(items: session.selectedItems,
                                          resizing: remote.merging(preview.frames) { $1 },
                                          widgetSizes: preview.widgetSizes)

      ZStack(alignment: .topLeading) {
        ZStack(alignment: .topLeading) {
          Rectangle().fill(palette.background)
          BoardPatternView(viewport: display)
          ForEach(arranged) { original in
            let item = rendered(original, remote: remote)
            let frame = BoardViewport.frame(item)
            let bounds = BoardSelectionShape.displayFrame(item)
            if !drawing.erased.contains(item.id),
               onStage(BoardEditGeometry.frameBounds(bounds), in: visible) || eligibleIDs.contains(item.id) {
              let playback: BoardGIFPlayback = playing.contains(item.id)
                ? (reduceMotion ? .once : .automatic) : .still
              BoardObjectView(
                item: item, size: frame.size, zoom: display.k, imageZoom: viewport.k,
                tripID: tripID, accountID: accountID, baseURL: baseURL, snapshot: journey.snapshot,
                galleryIndex: galleryIndex(for: item.id), playback: playback, reduceMotion: reduceMotion,
                canPlayGIF: eligibleIDs.contains(item.id) && playing.count < BoardGIFPlayback.limit,
                playGIF: { _ = manualGIFs.insert(item.id) },
                finishGIF: { _ = manualGIFs.remove(item.id) },
                selected: session.selectedIDs.contains(item.id),
                toggleTodo: { row in Task { await session.toggleTodo(original, rowID: row) } },
                toggleNote: { index in Task { await session.toggleNoteChecklist(original, index: index) } },
                peer: peers[item.id])
                .accessibilityAction { choose(original) }
                .accessibilityActions { objectActions(original) }
                .modifier(BoardStrokeEraserAccessibility(
                  enabled: voiceOver && tool == .eraser && BoardDrawingInteraction.canErase(original),
                  item: original, erase: { Task { await session.eraseStrokes([original.id]) } }))
                .modifier(BoardVoiceOverTap(enabled: voiceOver) { activate(original) })
                .allowsHitTesting(!tool.isDrawing || voiceOver)
                .overlay {
                  // After the item's accessibility element, so its frame stays the item's own
                  // (the name sits above the item), and outside the highlighter's blend, as the
                  // web's `.box.peer` beside the stroke.
                  if let peer = peers[item.id] {
                    BoardPeerBox(selection: peer, zoom: display.k)
                      .frame(width: frame.width, height: frame.height)
                      .rotationEffect(.degrees(BoardDisplay.itemRotation(item)))
                      .scaleEffect(display.k)
                  }
                }
                .position(display.toScreen(CGPoint(x: frame.midX, y: frame.midY)))
            }
          }
          ForEach(media.pending) { upload in
            let rect = screenRect(upload.frame, display)
            BoardUploadPlaceholderView(upload: upload, size: rect.size,
                                       retry: { Task { await media.retry(upload.id, context: mediaContext) } },
                                       remove: { media.remove(upload.id) })
              .position(x: rect.midX, y: rect.midY)
          }
          if ready && arranged.isEmpty && media.pending.isEmpty {
            Text("白板上还没有内容").font(.subheadline).foregroundStyle(palette.muted)
              .frame(width: size.width, height: size.height)
              .allowsHitTesting(false)
          }
          BoardDrawingOverlay(drawing: drawing, ink: drawingOptions.ink(for: tool), viewport: display)
          BoardSelectionOverlay(selection: selection, viewport: display, marquee: marquee,
                                preview: preview, items: session.selectedItems,
                                transforming: drag?.anchor != nil)
            .allowsHitTesting(false)
        }
        .frame(width: size.width, height: size.height)
        .clipped()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("board.stage")
        .background {
          BoardStageInput(
            shouldStart: { point in canHandleInput(point) },
            onEvent: { event in input(event, in: size) },
            allowsHold: !tool.isDrawing, collectsCoalescedMoves: tool.drawsStroke)
        }

        VStack(spacing: 6) {
          tools(size, viewport: display)
          BoardDrawingTools(
            tool: tool, options: $drawingOptions, pointMode: drawing.cursor != nil,
            selectTool: chooseDrawingTool, togglePoints: { drawing.togglePoints(in: size) })
            .disabled(!ready)
        }
        .padding(.top, 8)
        .frame(maxWidth: .infinity, alignment: .center)

        if drawing.cursor != nil {
          BoardDrawingPointControls(
            canFinish: drawing.vertices.count >= 2,
            move: { drawing.moveCursor(by: $0, in: size) },
            mark: { drawing.mark(in: display) },
            finish: { saveStroke(drawing.finishPoints()) })
            .padding(.bottom, 64)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }

        controls(in: size, viewport: display)
          .boardInputExcluded()
          .padding(12)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)

        if let selection, session.actionsOpen, drag == nil, marquee == nil, context == nil {
          BoardActionMenus(session: session, popupVisible: $popupVisible, bounds: screenRect(selection.bounds, display), stage: size,
                           align: align, onOpen: onOpen, onSchedule: { scheduleItem = $0 },
                           onGalleryAdd: showGalleryPicker, onSaveSticker: saveSticker)
        }

        if let context {
          contextMenu(context, size: size, viewport: display)
        }

        if let message = media.notice {
          Text(message).font(.subheadline).padding(.horizontal, 14).padding(.vertical, 10)
            .modifier(BoardMenuSurface())
            .padding(.bottom, 122)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .accessibilityIdentifier("board.media.notice")
        }
        if let message = session.deletionToast {
          HStack(spacing: 12) {
            Text(message).accessibilityIdentifier("board.deleted.toast")
            Button("撤销") { Task { await session.undoDeletion() } }
              .accessibilityIdentifier("board.deleted.undo")
          }
          .padding(.horizontal, 14).frame(minHeight: 44)
          .modifier(BoardMenuSurface()).boardInputExcluded()
          .padding(.bottom, 66)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }
      }
      .frame(width: size.width, height: size.height)
      .coordinateSpace(name: "board-stage")
      .onPreferenceChange(BoardInputExclusions.self) { excluded = $0 }
      .sheet(isPresented: $showStickers, onDismiss: {
        if let picked = pendingSticker {
          pendingSticker = nil
          Task {
            switch picked {
            case let .basic(type, color, char):
              await session.add(type: type, color: color, char: char, viewport: display, stage: size)
            case .widget(let choice):
              await session.addWidget(choice, viewport: display, stage: size)
            case .accountSticker(let sticker):
              await media.addSticker(sticker, viewport: display, stage: size, context: mediaContext)
            case .gallery:
              mediaPicker = MediaPicker(target: .gallery, limit: 30)
            }
          }
        }
      }) {
        BoardStickerPicker(baseURL: baseURL) { type, color, char in
          pendingSticker = .basic(type: type, color: color, char: char)
          showStickers = false
        } onWidget: { choice in
          pendingSticker = .widget(choice)
          showStickers = false
        } onSticker: { sticker in
          pendingSticker = .accountSticker(sticker)
          showStickers = false
        } onGallery: {
          pendingSticker = .gallery
          showStickers = false
        }
      }
      .confirmationDialog("上传图片", isPresented: $showPhotoSources, titleVisibility: .visible) {
        Button("从相册选择") { mediaPicker = MediaPicker(target: .image(imagePoint), limit: 12) }
        if UIImagePickerController.isSourceTypeAvailable(.camera) {
          Button("拍照") { mediaPicker = MediaPicker(target: .image(imagePoint), limit: 1, camera: true) }
        }
      }
      .sheet(item: $mediaPicker) { request in
        if request.camera {
          BoardCameraPicker { sources in receive(sources, request: request, viewport: display, stage: size) }
        } else {
          BoardPhotoPicker(limit: request.limit) { sources in
            receive(sources, request: request, viewport: display, stage: size)
          }
        }
      }
      .sheet(item: $scheduleItem) { item in
        BoardWidgetScheduleSheet(days: journey.days, trip: journey.trip) { dayID in
          Task {
            do {
              try await BoardWidgetScheduling.schedule(item, chosenDayID: dayID, journey: journey,
                                                       boards: session.store, tripID: tripID, accountID: accountID)
            } catch { session.error = error.localizedDescription }
          }
        }
      }
      .sheet(item: $session.editingItem) { item in
        if item["content"]["type"].string == "note" {
          BoardNoteEditor(session: session, item: item)
        } else if item["content"]["type"].string == "gallery" {
          BoardLiveGalleryEdit(store: session.store, itemID: item.id, context: mediaContext,
                               baseURL: baseURL, initialIndex: galleryIndices[item.id, default: 0], imports: media)
        } else {
          BoardContentEditor(session: session, item: item)
        }
      }
      .alert("白板", isPresented: Binding(
        get: { session.error != nil }, set: { if !$0 { session.error = nil } })) {
          Button("好") { session.error = nil }
      } message: { Text(session.error ?? "") }
      .onDisappear { cancelTap(); session.clear() }
      .onChange(of: presenceSelection) { _, value in
        if let value { presence.select(value.ids, editing: value.editing) }
      }
      .onChange(of: eligibleIDs) { _, ids in manualGIFs.formIntersection(ids) }
      .onChange(of: scenePhase) { _, phase in if phase != .active { manualGIFs.removeAll() } }
      .onChange(of: reduceMotion) { manualGIFs.removeAll() }
      .onChange(of: exportRequest) {
        if exportRequest != nil { startExport() }
      }
      .onChange(of: tool) {
        drawing.cancelDrag()
        drawing.stopPoints()
      }
      .onChange(of: ready, initial: true) {
        if ready, savedViewport == nil {
          let stored = UserDefaults.standard.data(forKey: viewportKey)
            .flatMap { try? JSONDecoder().decode(BoardViewport.self, from: $0) }
          if let stored {
            savedViewport = stored
          } else {
            save(initialViewport(in: size))
          }
        }
      }
    }
    .background(palette.background)
  }

  private func galleryIndex(for itemID: String) -> Binding<Int> {
    Binding(
      get: { galleryIndices[itemID, default: 0] },
      set: {
        galleryIndices[itemID] = $0
        manualGIFs.remove(itemID)
      })
  }

  private func currentViewport(at size: CGSize) -> BoardViewport {
    if let savedViewport { return savedViewport }
    if let data = UserDefaults.standard.data(forKey: viewportKey),
       let viewport = try? JSONDecoder().decode(BoardViewport.self, from: data) {
      return viewport
    }
    return ready ? initialViewport(in: size) : BoardViewport()
  }

  private func initialViewport(in size: CGSize) -> BoardViewport {
    items.isEmpty ? BoardViewport() : fit(in: size)
  }

  private func fit(in size: CGSize) -> BoardViewport {
    BoardViewport.center(items, viewport: size, insets: .init(top: BoardDrawingTools.additionalHeight),
                         maxZoom: BoardViewport.defaultZoom)
  }

  private func save(_ viewport: BoardViewport) {
    savedViewport = viewport
    if let data = try? JSONEncoder().encode(viewport) {
      UserDefaults.standard.set(data, forKey: viewportKey)
    }
  }

  private func worldArea(_ viewport: BoardViewport, size: CGSize) -> CGRect {
    // Match the web's 200 world-unit margin around the stage.
    let origin = viewport.toWorld(.zero)
    return CGRect(x: origin.x, y: origin.y, width: size.width / viewport.k, height: size.height / viewport.k)
      .insetBy(dx: -200, dy: -200)
  }

  private func onStage(_ frame: CGRect, in area: CGRect) -> Bool {
    frame.maxX >= area.minX && frame.minX <= area.maxX
      && frame.maxY >= area.minY && frame.minY <= area.maxY
  }

  private func zoom(to scale: CGFloat, in size: CGSize) {
    let area = BoardViewport.visibleArea(size)
    save(currentViewport(at: size).zoomed(to: scale, around: CGPoint(x: area.midX, y: area.midY)))
  }

  private func controls(in size: CGSize, viewport: BoardViewport) -> some View {
    let percentage = Double(viewport.k).formatted(FloatingPointFormatStyle<Double>.Percent().precision(.fractionLength(0)))
    return HStack(spacing: 0) {
      Button {
        snapping.toggle()
      } label: {
        Image(systemName: snapping ? "ruler.fill" : "ruler")
          .font(.subheadline.weight(.medium)).foregroundStyle(snapping ? palette.accent : palette.muted)
          .frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .accessibilityLabel("对齐吸附")
      .accessibilityValue(snapping ? "开" : "关")
      .accessibilityIdentifier("board.zoom.snap")
      control("适应全板", symbol: "arrow.up.left.and.arrow.down.right", id: "fit") { save(fit(in: size)) }
      control("缩小", symbol: "minus", id: "out") {
        zoom(to: viewport.k / BoardViewport.zoomStep, in: size)
      }.disabled(viewport.k <= BoardViewport.minimumZoom)
      Button {
        if abs(viewport.k - BoardViewport.defaultZoom) < 0.01 { save(fit(in: size)) }
        else { zoom(to: BoardViewport.defaultZoom, in: size) }
      } label: {
        Text(percentage)
          .font(.caption.monospacedDigit().weight(.semibold)).frame(minWidth: 44, minHeight: 44)
          .contentShape(Rectangle())
      }
        .accessibilityLabel("缩放比例")
        .accessibilityValue(percentage)
        .accessibilityIdentifier("board.zoom.value")
      control("放大", symbol: "plus", id: "in") {
        zoom(to: viewport.k * BoardViewport.zoomStep, in: size)
      }.disabled(viewport.k >= BoardViewport.maximumZoom)
      Button { zoom(to: 1, in: size) } label: {
        Text("100%").font(.caption.weight(.semibold)).frame(width: 46, height: 44)
          .contentShape(Rectangle())
      }
      .accessibilityLabel("缩放到 100%").accessibilityIdentifier("board.zoom.actual")
    }
    .buttonStyle(.plain)
    .foregroundStyle(palette.text)
    .padding(.horizontal, 4)
    .background(palette.surface, in: Capsule())
    .overlay { Capsule().strokeBorder(palette.border) }
    .shadow(color: palette.shadow, radius: 8, y: 2)
  }

  private func control(_ title: String, symbol: String, id: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Image(systemName: symbol).font(.subheadline.weight(.medium))
        .frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .accessibilityLabel(title)
    .accessibilityIdentifier("board.zoom." + id)
  }

  private func canHandleInput(_ point: CGPoint) -> Bool {
    ready && !voiceOver && !popupVisible && !showStickers && session.editingItem == nil
      && scheduleItem == nil && session.error == nil && !excluded.contains { $0.contains(point) }
  }

  private func input(_ event: BoardStageInput.Event, in size: CGSize) {
    let viewport = currentViewport(at: size)
    if let result = drawing.handle(event, tool: tool, viewport: viewport, items: arranged) {
      switch result {
      case .draw(let points):
        saveStroke(points)
      case .erase(let ids) where !ids.isEmpty:
        Task { await session.eraseStrokes(ids) }
      default:
        break
      }
      return
    }
    switch event {
    case .began(let point):
      reclick?.cancel()
      if context != nil {
        context = nil
        return
      }
      let selection = BoardSelectionShape(items: session.selectedItems)
      press = Press(
        point: point, viewport: viewport,
        item: BoardSelectionShape.hit(viewport.toWorld(point), items: arranged, zoom: viewport.k),
        handle: tool == .select ? selection?.handle(at: point, viewport: viewport) : nil)
    case .moved(let point, _):
      move(to: point, in: size)
    case .ended(let point):
      guard let press else { return }
      move(to: point, in: size)
      if let drag {
        let anchor = drag.anchor
        // The frames are committed first, then the peers are told the gesture ended.
        commit(preview.frames, rotation: anchor == "rotate", fixedTextWidth: anchor?.hasPrefix("side-") == true,
               widgetSizes: preview.widgetSizes, galleryRatios: preview.galleryRatios,
               then: presence.endMove)
      } else if marquee != nil {
        tool = .select
      } else if let movingViewport {
        save(movingViewport)
      } else if press.handle == nil {
        tap(press, in: size)
      }
      clearPreview(endsLive: false)
    case .hold(let point):
      guard let press else { return }
      cancelTap()
      tool = .select
      session.actionsOpen = false
      if let item = press.item, !session.selectedIDs.contains(item.id) {
        session.select([item.id])
      } else if press.item == nil {
        session.select([])
      }
      context = ContextMenu(point: point, item: press.item != nil)
      clearPreview()
    case .pinchBegan:
      cancelTap()
      let displayed = movingViewport ?? viewport
      clearPreview(restoreMarquee: true)
      pinchBase = displayed
      movingViewport = displayed
      session.actionsOpen = false
    case .pinch(let origin, let midpoint, let factor):
      guard let pinchBase else { return }
      movingViewport = pinchBase.zoomed(to: pinchBase.k * factor, around: origin)
        .translated(by: CGSize(width: midpoint.x - origin.x, height: midpoint.y - origin.y))
    case .pinchEnded:
      if let movingViewport { save(movingViewport) }
      clearPreview()
    case .cancelled:
      clearPreview(restoreMarquee: true)
    }
  }

  private func move(to point: CGPoint, in size: CGSize) {
    guard let press else { return }
    let offset = CGSize(width: point.x - press.point.x, height: point.y - press.point.y)
    let start = press.viewport.toWorld(press.point)
    let world = press.viewport.toWorld(point)
    if tool == .marquee {
      guard marquee != nil || abs(offset.width) >= 3 || abs(offset.height) >= 3 else { return }
      if marqueeBase == nil { marqueeBase = session.selectedIDs }
      let box = BoardEditGeometry.rectFrom(start, world)
      let hits = arranged.filter { item in
        let bounds = BoardEditGeometry.frameBounds(BoardEditFrame(item["frame"]))
        return item["content"]["type"].string == "section"
          ? BoardEditGeometry.contains(box, bounds) : BoardEditGeometry.intersects(box, bounds)
      }
      marquee = box
      session.select(Set(hits.map(\.id)))
      return
    }

    guard drag != nil || movingViewport != nil || hypot(offset.width, offset.height) >= 3 else { return }
    cancelTap()
    if drag == nil, movingViewport == nil {
      session.actionsOpen = false
      if let anchor = press.handle {
        drag = BoardObjectTransform.handle(anchor, selection: session.selectedItems, start: start)
      } else if let item = press.item, tool == .select {
        if !session.selectedIDs.contains(item.id) { session.select([item.id]) }
        guard !BoardEditContent.isLocked(item) else { return }
        let visible = CGRect(origin: press.viewport.toWorld(.zero),
                             size: CGSize(width: size.width / press.viewport.k, height: size.height / press.viewport.k))
        drag = BoardObjectTransform.move(session.selectedItems, around: arranged, visible: visible, start: start)
      } else {
        session.select([])
        movingViewport = press.viewport
      }
    }

    if let drag {
      preview = drag.preview(at: world, zoom: press.viewport.k, snapping: snapping, previousWidgetSizes: preview.widgetSizes)
      presence.move(preview.frames)
    } else if movingViewport != nil {
      movingViewport = press.viewport.translated(by: offset)
    }
  }

  /// Ends the gesture on screen. A drag that is not committed here (cancelled, or a pinch
  /// took over) tells the peers at once; `.ended` sends `live: null` after its commit.
  private func clearPreview(restoreMarquee: Bool = false, endsLive: Bool = true) {
    drawing.cancelDrag()
    if restoreMarquee, let marqueeBase { session.select(marqueeBase) }
    if endsLive, drag != nil { presence.endMove() }
    press = nil
    drag = nil
    preview = BoardTransformPreview()
    movingViewport = nil
    pinchBase = nil
    marquee = nil
    marqueeBase = nil
  }

  private func tap(_ press: Press, in size: CGSize) {
    switch tool {
    case .text:
      tool = .select
      if press.item == nil {
        Task { await session.addText(at: press.viewport.toWorld(press.point), zoom: press.viewport.k) }
      } else if let item = press.item {
        choose(item)
      }
    case .marquee:
      session.select([])
      tool = .select
    case .select:
      guard let item = press.item else {
        cancelTap()
        session.select([])
        return
      }
      let now = ProcessInfo.processInfo.systemUptime
      if let lastTap, lastTap.id == item.id, now - lastTap.at < 0.32,
         hypot(lastTap.point.x - press.point.x, lastTap.point.y - press.point.y) < 28 {
        cancelTap()
        session.actionsOpen = false
        if let target = BoardWidgetDestination(item), !BoardEditContent.isLocked(item) {
          onOpen(target)
        } else {
          session.beginEditing(item)
        }
        return
      }
      if session.selectedIDs.contains(item.id) {
        reclick?.cancel()
        reclick = Task { @MainActor in
          do { try await Task.sleep(for: .milliseconds(230)) } catch { return }
          if session.selectedIDs.contains(item.id) { session.actionsOpen.toggle() }
        }
      } else {
        session.select([item.id])
      }
      lastTap = (item.id, press.point, now)
    case .pen, .highlighter, .eraser:
      break
    }
  }

  private func chooseDrawingTool(_ next: BoardCanvasTool) {
    cancelTap()
    context = nil
    session.select([])
    session.actionsOpen = false
    tool = next
  }

  private func saveStroke(_ points: [CGPoint]) {
    let item = drawingOptions.ink(for: tool).item(for: points)
    Task { await session.addStroke(item) }
  }

  private func cancelTap() {
    lastTap = nil
    reclick?.cancel()
    reclick = nil
  }

  private func choose(_ item: JSON) {
    if session.selectedIDs.contains(item.id) { session.actionsOpen.toggle() }
    else { session.select([item.id]) }
  }

  /// VoiceOver's double tap on an item, as its element announces it: erase a stroke while the
  /// eraser is on, otherwise choose the item.
  private func activate(_ item: JSON) {
    if tool == .eraser && BoardDrawingInteraction.canErase(item) {
      Task { await session.eraseStrokes([item.id]) }
    } else {
      choose(item)
    }
  }

  /// The item as shown: this device's gesture first, then a peer's live frame (B8), else as
  /// stored (Board.jsx `frameOf`).
  private func rendered(_ item: JSON, remote: [String: BoardEditFrame]) -> JSON {
    guard let frame = preview.frames[item.id] else {
      return remote[item.id].map { BoardPresence.displayed(item, frame: $0) } ?? item
    }
    let patch = BoardObjectTransform.patch(item, frame: frame, rotation: drag?.anchor == "rotate",
                                           fixedTextWidth: drag?.anchor?.hasPrefix("side-") == true,
                                           widgetSize: preview.widgetSizes[item.id], galleryRatio: preview.galleryRatios[item.id])
    var next = item
    for (key, value) in patch.dictionary { next[key] = value }
    return next
  }

  /// What the peers are told is selected and edited. Nothing while a marquee is drawn:
  /// its result goes out once it ends, as Board.jsx sends the marquee's hits.
  private var presenceSelection: PresenceSelection? {
    guard marquee == nil else { return nil }
    let selected = session.selectedIDs
    return PresenceSelection(ids: arranged.map(\.id).filter(selected.contains), editing: session.editingItem?.id)
  }

  private struct PresenceSelection: Equatable {
    let ids: [String]
    let editing: String?
  }

  /// Saves the frames; `then` runs once the operations are queued (or at once when nothing
  /// changed).
  private func commit(_ frames: [String: BoardEditFrame], rotation: Bool = false, fixedTextWidth: Bool = false,
                      widgetSizes: [String: String] = [:], galleryRatios: [String: String] = [:],
                      then: (() -> Void)? = nil) {
    let changes = arranged.compactMap { item -> (String, JSON)? in
      guard let frame = frames[item.id], !BoardEditContent.isLocked(item) else { return nil }
      let patch = BoardObjectTransform.patch(item, frame: frame, rotation: rotation, fixedTextWidth: fixedTextWidth,
                                             widgetSize: widgetSizes[item.id], galleryRatio: galleryRatios[item.id])
      guard patch.dictionary.contains(where: { item[$0.key] != $0.value }) else { return nil }
      return (item.id, patch)
    }
    guard !changes.isEmpty else {
      then?()
      return
    }
    Task {
      await session.applyPatches(changes)
      then?()
    }
  }

  private func align(_ mode: String) {
    let unlocked = session.unlockedItems
    let frames = Dictionary(uniqueKeysWithValues: unlocked.map { ($0.id, BoardEditFrame($0["frame"])) })
    commit(BoardEditGeometry.alignFrames(frames, mode: mode, order: unlocked.map(\.id)))
  }

  private func screenRect(_ rect: CGRect, _ viewport: BoardViewport) -> CGRect {
    CGRect(origin: viewport.toScreen(rect.origin),
           size: CGSize(width: rect.width * viewport.k, height: rect.height * viewport.k))
  }

  private func tools(_ size: CGSize, viewport: BoardViewport) -> some View {
    HStack(spacing: 0) {
      toolButton("贴纸", "plus", "add") { cancelTap(); showStickers = true }
      toolButton("上传", "photo.badge.plus", "upload") { showImageSources(at: nil) }
      toolButton("选择", "cursorarrow", "select", active: tool == .select) { tool = .select }
      toolButton("文字", "textformat", "text", active: tool == .text) {
        if voiceOver {
          addTextAtCenter(size, viewport: viewport)
        } else {
          tool = tool == .text ? .select : .text
          session.select([])
        }
      }
      toolButton("框选", "rectangle.dashed", "marquee", active: tool == .marquee) {
        tool = tool == .marquee ? .select : .marquee
        session.actionsOpen = false
      }
      toolButton("撤销", "arrow.uturn.backward", "undo") { Task { await session.undo() } }.disabled(!session.canUndo)
      toolButton("重做", "arrow.uturn.forward", "redo") { Task { await session.redo() } }.disabled(!session.canRedo)
      Menu {
        Button("全选") { session.select(Set(arranged.map(\.id))); session.actionsOpen = true }
          .accessibilityIdentifier("board.tools.selectAll").disabled(arranged.isEmpty)
        if voiceOver, session.selectedItems.count > 1, !session.unlockedItems.isEmpty {
          Menu("变换所选对象") {
            Button("向上移动") { offset(session.selectedItems, dx: 0, dy: -10) }
            Button("向下移动") { offset(session.selectedItems, dx: 0, dy: 10) }
            Button("向左移动") { offset(session.selectedItems, dx: -10, dy: 0) }
            Button("向右移动") { offset(session.selectedItems, dx: 10, dy: 0) }
            Button("放大") { transformSelection(scale: 1.1) }
            Button("缩小") { transformSelection(scale: 1 / 1.1) }
            Button("顺时针旋转") { transformSelection(rotation: 15) }
            Button("逆时针旋转") { transformSelection(rotation: -15) }
          }
        }
      } label: {
        Image(systemName: "ellipsis").font(.subheadline.weight(.medium))
          .frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .accessibilityLabel("更多").accessibilityIdentifier("board.tools.more")
    }
    .padding(4).modifier(BoardMenuSurface()).boardInputExcluded()
    .disabled(!ready)
  }

  private func toolButton(_ title: String, _ symbol: String, _ id: String, active: Bool = false,
                          action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Image(systemName: symbol).font(.subheadline.weight(.medium))
        .foregroundStyle(active ? palette.accent : palette.text)
        .frame(width: 44, height: 44)
        .background(active ? palette.accent.opacity(0.13) : .clear, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }
    .accessibilityLabel(title).accessibilityIdentifier("board.tools." + id)
    .accessibilityAddTraits(active ? [.isSelected] : [])
  }

  private func showImageSources(at point: CGPoint?) {
    cancelTap()
    imagePoint = point
    showPhotoSources = true
  }

  private func showGalleryPicker(_ item: JSON) {
    let remaining = 30 - item["content"]["images"].array.count
    if remaining > 0 { mediaPicker = MediaPicker(target: .append(item.id), limit: remaining) }
  }

  private func receive(_ sources: [BoardPhotoSource], request: MediaPicker, viewport: BoardViewport, stage: CGSize) {
    mediaPicker = nil
    let entryContext = mediaContext
    Task {
      switch request.target {
      case .image(let point):
        await media.addImages(sources, at: point, viewport: viewport, stage: stage, context: entryContext)
      case .gallery:
        await media.addGallery(sources, at: nil, viewport: viewport, stage: stage, context: entryContext)
      case .append(let id):
        await media.append(sources, to: id, context: entryContext)
      }
    }
  }

  private func saveSticker(_ item: JSON) {
    Task {
      do { media.notify(try await BoardAccountStickers.saveFromBoard(item: item, tripID: tripID, journey: journey)) }
      catch { media.notify(error.localizedDescription) }
    }
  }

  /// Board.jsx `exportImage`: drop the selection, editing and menus first.
  private func startExport() {
    cancelTap()
    context = nil
    session.select([])
    session.editingItem = nil
    onExport(galleryIndices)
  }

  private func addTextAtCenter(_ size: CGSize, viewport: BoardViewport) {
    let point = viewport.toWorld(CGPoint(x: size.width / 2, y: size.height / 2))
    Task { await session.addText(at: point, zoom: viewport.k) }
  }

  private func contextMenu(_ menu: ContextMenu, size: CGSize, viewport: BoardViewport) -> some View {
    let width: CGFloat = 212
    let height: CGFloat = menu.item ? 412 : 322
    return Group {
      if menu.item {
        BoardActionMenus(session: session, popupVisible: $popupVisible, bounds: .zero, stage: size, context: true,
                         close: { context = nil }, align: align, onOpen: onOpen, onSchedule: { scheduleItem = $0 },
                         onGalleryAdd: showGalleryPicker, onSaveSticker: saveSticker)
      } else {
        VStack(alignment: .leading, spacing: 0) {
          contextButton("在这里贴便签", "note.text") { spawn("note", at: menu.point, viewport: viewport, size: size) }
          contextButton("在这里加待办", "checklist") { spawn("todo", at: menu.point, viewport: viewport, size: size) }
          contextButton("在这里画分区", "rectangle.dashed") { spawn("section", at: menu.point, viewport: viewport, size: size) }
          contextButton("上传图片…", "photo.badge.plus") { showImageSources(at: viewport.toWorld(menu.point)) }
          Divider()
          contextButton("全选", "selection.pin.in.out") { session.select(Set(arranged.map(\.id))) }.disabled(arranged.isEmpty)
          contextButton("适应全板", "arrow.up.left.and.arrow.down.right") { save(fit(in: size)) }.disabled(arranged.isEmpty)
          Divider()
          contextButton("导出为图片", "photo") { startExport() }.disabled(arranged.isEmpty)
            .accessibilityIdentifier("board.context.export")
        }.buttonStyle(.plain)
      }
    }
    .padding(.vertical, 4).frame(width: width)
    .modifier(BoardMenuSurface()).boardInputExcluded()
    .position(x: min(max(menu.point.x, width / 2 + 8), max(width / 2 + 8, size.width - width / 2 - 8)),
              y: min(max(menu.point.y, height / 2 + 8), max(height / 2 + 8, size.height - height / 2 - 8)))
  }

  private func contextButton(_ title: String, _ symbol: String, action: @escaping () -> Void) -> some View {
    Button {
      context = nil
      action()
    } label: {
      Label(title, systemImage: symbol).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .padding(.horizontal, 12).contentShape(Rectangle())
    }
  }

  private func spawn(_ type: String, at point: CGPoint, viewport: BoardViewport, size: CGSize) {
    Task { await session.add(type: type, at: viewport.toWorld(point), viewport: viewport, stage: size) }
  }

  @ViewBuilder private func objectActions(_ item: JSON) -> some View {
    Button(session.selectedIDs.contains(item.id) ? "取消选中" : "加入选择") {
      var selected = session.selectedIDs
      if selected.contains(item.id) { selected.remove(item.id) } else { selected.insert(item.id) }
      session.select(selected)
      session.actionsOpen = !selected.isEmpty
    }
    if let target = BoardWidgetDestination(item) { Button(target.title) { onOpen(target) } }
    if !BoardEditContent.isLocked(item) {
      if BoardWidgetScheduling.canSchedule(item) {
        Button("加入行程") { scheduleItem = item }
      }
      if item["content"]["type"].string == "widget" {
        ForEach(BoardWidgetResize.accessibleSizes(item), id: \.size) { choice in
          Button("切换为" + BoardWidgetResize.title(choice.size)) {
            let current = BoardSelectionShape.displayFrame(item)
            let frame = BoardWidgetResize.frameForSize(item, frame: current, size: choice.size, edge: choice.edge)
            commit([item.id: frame], widgetSizes: [item.id: choice.size])
          }
        }
      }
      if item["content"]["type"].string == "gallery" {
        Button("调整显示") { session.beginEditing(item) }
        if item["content"]["images"].array.count < 30 {
          Button("添加图片") { showGalleryPicker(item) }
        }
        ForEach(BoardGalleryResize.ratios.filter { $0 != item["style"]["ratio"].string }, id: \.self) { ratio in
          Button("切换为比例 " + ratio) {
            Task { await session.applyPatches([(item.id, BoardGalleryResize.resize(item, ratio: ratio))]) }
          }
        }
      } else if BoardEditContent.canEdit(item) {
        Button("编辑") { session.beginEditing(item) }
      }
      Button("向上移动") { offset([item], dx: 0, dy: -10) }
      Button("向下移动") { offset([item], dx: 0, dy: 10) }
      Button("向左移动") { offset([item], dx: -10, dy: 0) }
      Button("向右移动") { offset([item], dx: 10, dy: 0) }
      Button("放大") { resize(item, factor: 1.1) }
      Button("缩小") { resize(item, factor: 1 / 1.1) }
      if item["content"]["type"].string != "section" {
        Button("顺时针旋转") { rotate(item, by: 15) }
        Button("逆时针旋转") { rotate(item, by: -15) }
      }
    }
    if item["content"]["type"].string == "image", !item["content"]["assetId"].string.isEmpty {
      Button("收藏到我的表情") { saveSticker(item) }
    }
    if tool == .eraser, BoardDrawingInteraction.canErase(item) {
      Button("擦除笔迹") { Task { await session.eraseStrokes([item.id]) } }
    }
    Button("置于顶层") { perform(on: item) { await session.bringToFront() } }
    Button("置于底层") { perform(on: item) { await session.sendToBack() } }
    Button("复制一份") { perform(on: item) { await session.duplicate() } }
    Button(BoardEditContent.isLocked(item) ? "解锁" : "锁定") { perform(on: item) { await session.toggleLock() } }
    Button("删除") { perform(on: item) { await session.deleteSelected() } }
  }

  private func perform(on item: JSON, action: @escaping () async -> Void) {
    session.select([item.id])
    Task { await action() }
  }

  private func offset(_ selection: [JSON], dx: CGFloat, dy: CGFloat) {
    let start = CGPoint.zero
    guard let drag = BoardObjectTransform.move(selection, around: arranged, visible: .null, start: start) else { return }
    commit(drag.preview(at: CGPoint(x: dx, y: dy), zoom: 1, snapping: false).frames)
  }

  private func transformSelection(scale: CGFloat = 1, rotation: CGFloat = 0) {
    let items = Dictionary(uniqueKeysWithValues: session.unlockedItems.map { ($0.id, $0) })
    let frames = items.mapValues { BoardEditFrame($0["frame"]) }
    guard let bounds = BoardEditGeometry.groupBounds(Array(frames.values)) else { return }
    let center = CGPoint(x: bounds.midX, y: bounds.midY)
    if rotation != 0 {
      commit(BoardEditGeometry.rotateFrames(frames, center: center, delta: rotation), rotation: true)
    } else {
      let end = CGPoint(x: center.x + bounds.width * scale, y: center.y + bounds.height * scale)
      commit(BoardEditGeometry.groupScale(frames, items: items, bounds: bounds, fixed: center, point: end))
    }
  }

  private func resize(_ item: JSON, factor: CGFloat) {
    let frame = BoardSelectionShape.displayFrame(item)
    let resized = BoardEditGeometry.scaled(item, frame, frame.rect.size, factor, factor, anchor: "c")
    commit([item.id: resized])
  }

  private func rotate(_ item: JSON, by degrees: CGFloat) {
    var frame = BoardSelectionShape.displayFrame(item)
    frame.rotation = BoardEditGeometry.normalizeAngle(frame.rotation + degrees)
    commit([item.id: frame], rotation: true)
  }
}

/// When VoiceOver activates an item and the item's accessibility action is not taken, VoiceOver
/// taps the item's centre instead (seen on the iOS 27.0 simulator, B6 and B8). The stage ignores
/// touches while VoiceOver runs (`canHandleInput`), so the item takes that tap itself.
private struct BoardVoiceOverTap: ViewModifier {
  let enabled: Bool
  let action: () -> Void

  @ViewBuilder func body(content: Content) -> some View {
    if enabled {
      content.onTapGesture(perform: action)
    } else {
      content
    }
  }
}
