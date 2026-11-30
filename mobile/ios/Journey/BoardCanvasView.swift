import SwiftUI

struct BoardCanvasView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
  @Environment(\.scenePhase) private var scenePhase
  @AppStorage("journey.reducedMotion") private var motion = "system"
  @State private var savedViewport: BoardViewport?
  @State private var galleryIndices: [String: Int] = [:]
  @State private var manualGIFs: Set<String> = []
  @GestureState private var liveGesture: Gesture.Value?
  let items: [JSON]
  let arranged: [JSON]
  let ready: Bool
  let tripID: String
  let accountID: String
  let baseURL: String
  let viewportKey: String
  let tabBarTop: CGFloat?

  private typealias Gesture = SimultaneousGesture<DragGesture, MagnifyGesture>

  private var reduceMotion: Bool { motion == "true" || (motion == "system" && systemReduceMotion) }

  var body: some View {
    GeometryReader { geometry in
      // The custom tab bar can overlay TabView's content. Reserve only the overlap.
      let overlap = tabBarTop.map { max(0, geometry.frame(in: .global).maxY - $0) } ?? 0
      let size = CGSize(width: geometry.size.width, height: max(0, geometry.size.height - overlap))
      let viewport = currentViewport(at: size)
      let display = applying(liveGesture, to: viewport, in: size)
      let visible = worldArea(display, size: size)
      let eligible = BoardGIFPlayback.eligibleIDs(arranged, galleryIndices: galleryIndices,
                                                  viewport: display, stage: size)
      let playing = scenePhase == .active
        ? BoardGIFPlayback.selectedIDs(eligible, manual: reduceMotion ? manualGIFs : nil) : []
      let eligibleIDs = Set(eligible)
      ZStack(alignment: .bottomTrailing) {
        ZStack(alignment: .topLeading) {
          Rectangle().fill(palette.background)
          BoardPatternView(viewport: display)
          ForEach(arranged) { item in
            let frame = BoardViewport.frame(item)
            if onStage(frame, in: visible) || eligibleIDs.contains(item.id) {
              let playback: BoardGIFPlayback = playing.contains(item.id)
                ? (reduceMotion ? .once : .automatic) : .still
              BoardObjectView(
                item: item, size: frame.size, zoom: display.k, imageZoom: viewport.k,
                tripID: tripID, accountID: accountID, baseURL: baseURL,
                galleryIndex: galleryIndex(for: item.id), playback: playback, reduceMotion: reduceMotion,
                canPlayGIF: eligibleIDs.contains(item.id) && playing.count < BoardGIFPlayback.limit,
                playGIF: { _ = manualGIFs.insert(item.id) },
                finishGIF: { _ = manualGIFs.remove(item.id) })
                .position(display.toScreen(CGPoint(x: frame.midX, y: frame.midY)))
            }
          }
        }
        .frame(width: size.width, height: size.height)
        .clipped()
        .contentShape(Rectangle())
        .gesture(canvasGesture(in: size))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("board.stage")

        controls(in: size, viewport: display)
          .padding(12)

        if ready && items.isEmpty {
          Text("白板上还没有内容")
            .font(.subheadline).foregroundStyle(palette.muted)
            .frame(width: size.width, height: size.height)
            .allowsHitTesting(false)
        }
      }
      .onChange(of: eligibleIDs) { _, ids in manualGIFs.formIntersection(ids) }
      .onChange(of: scenePhase) { _, phase in if phase != .active { manualGIFs.removeAll() } }
      .onChange(of: reduceMotion) { manualGIFs.removeAll() }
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
    BoardViewport.center(items, viewport: size, maxZoom: BoardViewport.defaultZoom)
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

  private func applying(_ value: Gesture.Value?, to viewport: BoardViewport, in size: CGSize) -> BoardViewport {
    let translated = viewport.translated(by: value?.first?.translation ?? .zero)
    guard let pinch = value?.second else { return translated }
    let anchor = CGPoint(x: pinch.startAnchor.x * size.width, y: pinch.startAnchor.y * size.height)
    return translated.zoomed(to: viewport.k * pinch.magnification, around: anchor)
  }

  private func canvasGesture(in size: CGSize) -> some SwiftUI.Gesture {
    DragGesture(minimumDistance: 4).simultaneously(with: MagnifyGesture())
      .updating($liveGesture) { value, gesture, _ in gesture = value }
      .onEnded { value in save(applying(value, to: currentViewport(at: size), in: size)) }
  }

  private func zoom(to scale: CGFloat, in size: CGSize) {
    let area = BoardViewport.visibleArea(size)
    save(currentViewport(at: size).zoomed(to: scale, around: CGPoint(x: area.midX, y: area.midY)))
  }

  private func controls(in size: CGSize, viewport: BoardViewport) -> some View {
    let percentage = Double(viewport.k).formatted(FloatingPointFormatStyle<Double>.Percent().precision(.fractionLength(0)))
    return HStack(spacing: 0) {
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
}
