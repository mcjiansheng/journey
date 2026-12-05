import SwiftUI

@MainActor struct BoardMediaContext {
  let session: BoardEditSession
  let journey: JourneyStore
  let tripID: String
  let accountID: String
  private let boardID: String

  init(session: BoardEditSession, journey: JourneyStore, tripID: String, accountID: String) {
    self.session = session
    self.journey = journey
    self.tripID = tripID
    self.accountID = accountID
    boardID = session.store.boardID
  }

  var active: Bool {
    !boardID.isEmpty && session.store.boardID == boardID && session.store.tripID == tripID
      && journey.selectedTrip == tripID && journey.user.id == accountID
  }
}

@MainActor final class BoardMediaImports: ObservableObject {
  enum Work {
    case image(BoardPhotoSource, sticker: Bool)
    case gallery([BoardPhotoSource])
  }

  struct Pending: Identifiable {
    let id = UUID()
    let frame: CGRect
    let work: Work
    var failure: String?
  }

  @Published private(set) var pending: [Pending] = []
  @Published private(set) var notice: String?
  private var noticeTask: Task<Void, Never>?

  func notify(_ message: String) {
    noticeTask?.cancel()
    notice = message
    noticeTask = Task { @MainActor in
      do { try await Task.sleep(for: .seconds(4)) } catch { return }
      notice = nil
    }
  }

  func remove(_ id: UUID) { pending.removeAll { $0.id == id } }

  func addImages(_ sources: [BoardPhotoSource], at point: CGPoint?, viewport: BoardViewport,
                 stage: CGSize, context: BoardMediaContext) async {
    guard context.active else { return }
    let items = context.session.store.activeItems
    let size = CGSize(width: 240, height: 180)
    let start = BoardEditContent.spawnPoint(size: size, at: point, viewport: viewport, stage: stage, items: items)
    let batch = sources.prefix(12).enumerated().map { index, source in
      let offset = CGFloat(index * 28)
      return Pending(frame: CGRect(origin: CGPoint(x: start.x + offset, y: start.y + offset), size: size),
                     work: .image(source, sticker: false))
    }
    pending.append(contentsOf: batch)
    for work in batch { await run(work, context: context) }
  }

  func addGallery(_ sources: [BoardPhotoSource], at point: CGPoint?, viewport: BoardViewport,
                  stage: CGSize, context: BoardMediaContext) async {
    guard context.active, !sources.isEmpty else { return }
    let size = CGSize(width: 320, height: 320)
    let origin = BoardEditContent.spawnPoint(size: size, at: point, viewport: viewport, stage: stage,
                                            items: context.session.store.activeItems)
    let work = Pending(frame: CGRect(origin: origin, size: size), work: .gallery(Array(sources.prefix(30))))
    pending.append(work)
    await run(work, context: context)
  }

  func append(_ sources: [BoardPhotoSource], to galleryID: String, context: BoardMediaContext) async {
    guard context.active, let gallery = editableGallery(galleryID, session: context.session) else { return }
    let capacity = 30 - gallery["content"]["images"].array.count
    do {
      let photos = try await galleryPhotos(Array(sources.prefix(max(0, capacity))), context: context)
      guard context.active, !photos.isEmpty, let latest = editableGallery(galleryID, session: context.session) else { return }
      var content = latest["content"]
      content["images"] = .array(Array((content["images"].array + photos).prefix(30)))
      await context.session.applyPatches([(galleryID, .object(["content": content]))])
    } catch is CancellationError {} catch {
      if context.active { notify("图片上传失败：" + error.localizedDescription) }
    }
  }

  func addSticker(_ sticker: JSON, viewport: BoardViewport, stage: CGSize, context: BoardMediaContext) async {
    guard context.active else { return }
    let size = stickerSize(width: sticker["width"].number, height: sticker["height"].number)
    let origin = BoardEditContent.spawnPoint(size: size, at: nil, viewport: viewport, stage: stage,
                                            items: context.session.store.activeItems)
    let source = BoardPhotoSource {
      try await context.journey.raw("/api/me/stickers/" + sticker.id)
    }
    let work = Pending(frame: CGRect(origin: origin, size: size), work: .image(source, sticker: true))
    pending.append(work)
    await run(work, context: context)
  }

  func retry(_ id: UUID, context: BoardMediaContext) async {
    guard let index = pending.firstIndex(where: { $0.id == id && $0.failure != nil }) else { return }
    pending[index].failure = nil
    await run(pending[index], context: context)
  }

  private func run(_ job: Pending, context: BoardMediaContext) async {
    do {
      switch job.work {
      case let .image(source, sticker):
        let uploaded = try await upload(source, context: context)
        let frame: CGRect
        if sticker {
          frame = job.frame
        } else {
          let w = CGFloat(min(320, uploaded.width))
          let h = max(1, (w * CGFloat(uploaded.height) / CGFloat(uploaded.width)).rounded())
          frame = CGRect(x: (job.frame.midX - w / 2).rounded(), y: (job.frame.midY - h / 2).rounded(),
                         width: w, height: h)
        }
        var content = asset(uploaded)
        content["type"] = .string("image")
        content["caption"] = .string("")
        try await context.session.createMedia(content: content, style: .object([
          "frameStyle": .string(sticker ? "sticker" : "none"),
        ]), frame: frame)
      case let .gallery(sources):
        let photos = try await galleryPhotos(sources, context: context)
        guard let first = photos.first else { remove(job.id); return }
        let ratio = BoardGalleryResize.snapRatio(first["width"].number / first["height"].number)
        let width: CGFloat = BoardDisplay.ratioValue(ratio) >= 1 ? 360 : 260
        let size = BoardDisplay.galleryFrameSize(width, ratio: ratio, frameStyle: "none")
        try await context.session.createMedia(content: .object(["type": .string("gallery"), "images": .array(photos)]),
                                              style: .object(["ratio": .string(ratio)]),
                                              frame: CGRect(origin: job.frame.origin, size: size))
      }
      remove(job.id)
    } catch is CancellationError {
      remove(job.id)
    } catch {
      if let index = pending.firstIndex(where: { $0.id == job.id }) {
        pending[index].failure = error.localizedDescription
      }
    }
  }

  private func upload(_ source: BoardPhotoSource, context: BoardMediaContext) async throws -> BoardUploadedImage {
    try requireActive(context)
    let data = try await source.load()
    try requireActive(context)
    let uploaded = try await BoardMediaUpload.upload(data, tripID: context.tripID, journey: context.journey)
    try requireActive(context)
    if uploaded.converted { notify("动图超过 5MB，已转成静态图片") }
    return uploaded
  }

  private func galleryPhotos(_ sources: [BoardPhotoSource], context: BoardMediaContext) async throws -> [JSON] {
    var photos: [JSON] = []
    var failure: Error?
    for source in sources {
      do {
        let uploaded = try await upload(source, context: context)
        var photo = asset(uploaded)
        photo["crop"] = .object(["x": .integer(0), "y": .integer(0), "zoom": .integer(1)])
        photos.append(photo)
      } catch is CancellationError {
        throw CancellationError()
      } catch {
        failure = error
      }
    }
    if let failure {
      if photos.isEmpty { throw failure }
      notify("部分图片上传失败：" + failure.localizedDescription)
    }
    try requireActive(context)
    return photos
  }

  private func requireActive(_ context: BoardMediaContext) throws {
    try Task.checkCancellation()
    if !context.active { throw CancellationError() }
  }

  private func editableGallery(_ id: String, session: BoardEditSession) -> JSON? {
    session.store.activeItems.first {
      $0.id == id && $0["content"]["type"].string == "gallery" && !BoardEditContent.isLocked($0)
    }
  }

  private func stickerSize(width: Double, height: Double) -> CGSize {
    let w = width > 0 ? width : 140
    let h = height > 0 ? height : 140
    return CGSize(width: max(1, (140 * w / max(w, h)).rounded()),
                  height: max(1, (140 * h / max(w, h)).rounded()))
  }

  private func asset(_ uploaded: BoardUploadedImage) -> JSON {
    .object([
      "assetId": .string(uploaded.assetID), "mime": .string(uploaded.mime), "width": .integer(uploaded.width),
      "height": .integer(uploaded.height), "animated": .bool(uploaded.animated),
    ])
  }
}

struct BoardUploadPlaceholderView: View {
  @Environment(\.journeyPalette) private var palette
  let upload: BoardMediaImports.Pending
  let size: CGSize
  let retry: () -> Void
  let remove: () -> Void

  var body: some View {
    VStack(spacing: 4) {
      if let failure = upload.failure {
        Text(failure).font(.caption).foregroundStyle(palette.text).lineLimit(3)
          .accessibilityIdentifier("board.upload.error")
        HStack {
          Button("重试", action: retry).accessibilityIdentifier("board.upload.retry")
          Button("移除", action: remove).accessibilityIdentifier("board.upload.remove")
        }.font(.caption.weight(.semibold)).buttonStyle(.borderless)
      } else {
        ProgressView()
        Text("上传中").font(.caption).foregroundStyle(palette.text)
      }
    }
    .padding(6)
    .frame(width: size.width, height: size.height)
    .background(palette.surface.opacity(0.96), in: RoundedRectangle(cornerRadius: 10))
    .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(palette.border, style: StrokeStyle(dash: [5, 3])) }
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("board.upload.placeholder")
    .boardInputExcluded()
  }
}
