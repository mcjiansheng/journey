import ImageIO
import Photos
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// 导出为图片 (board-export.js): every active object inside its outer frame plus 64 points,
/// at `exportScale(W, H)` pixels per point, as one PNG to share or save to Photos.
@MainActor final class BoardImageExportController: ObservableObject {
  struct Request {
    let items: [JSON]
    let snapshot: JSON
    let tripID: String
    let accountID: String
    let baseURL: String
    let boardTitle: String
    let palette: DesignTokens.Colors
    let flat: Bool
    let colorScheme: ColorScheme
    let galleryIndices: [String: Int]
  }

  enum SaveState: Equatable {
    case idle, saving, saved
    case failed(String)
  }

  @Published private(set) var isExporting = false
  @Published private(set) var progress: Double = 0
  @Published private(set) var step = ""
  @Published var result: BoardImageExportResult?
  @Published var notice: String?
  @Published private(set) var saveState = SaveState.idle
  let capture = BoardImageExportCapture()
  private var task: Task<Void, Never>?
  private var shown: TimeInterval = 0

  func start(_ request: Request) {
    guard !isExporting else { return }
    guard let plan = BoardImageExportGeometry.plan(request.items) else {
      notice = "白板上还没有内容可以导出"
      return
    }
    isExporting = true
    result = nil
    saveState = .idle
    report(0, "正在准备", force: true)
    task = Task { [weak self] in
      guard let self else { return }
      do {
        let exported = try await self.export(request, plan: plan)
        self.result = exported
        UIAccessibility.post(notification: .announcement, argument: "已导出为图片")
      } catch is CancellationError {
        self.notice = "已取消导出"
      } catch {
        let message = error.localizedDescription
        self.notice = message.isEmpty ? "导出失败，请稍后重试" : message
      }
      self.isExporting = false
      self.task = nil
    }
  }

  func cancel() { task?.cancel() }

  func saveToPhotos() {
    guard let url = result?.url, saveState != .saving else { return }
    saveState = .saving
    Task {
      let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
      guard status == .authorized || status == .limited else {
        saveState = .failed("没有添加照片的权限，请在系统设置中允许")
        return
      }
      do {
        try await PHPhotoLibrary.shared().performChanges {
          PHAssetCreationRequest.forAsset().addResource(with: .photo, fileURL: url, options: nil)
        }
        saveState = .saved
        UIAccessibility.post(notification: .announcement, argument: "已存入相册")
      } catch {
        saveState = .failed("存入相册失败，请稍后重试")
      }
    }
  }

  private func export(_ request: Request, plan: BoardImageExportGeometry.Plan) async throws
    -> BoardImageExportResult
  {
    let items = BoardDisplay.arrangedItems(request.items)
    report(0.02, "正在整理内容", force: true)
    await Task.yield()
    // Listing pass: a tiny raster, only to learn which pictures and maps the board shows.
    let collector = BoardImageExportCollector()
    var resources = BoardImageExportResources(scale: plan.scale, collector: collector)
    _ = Self.render(items, request, plan: plan, resources: resources, rasterScale: min(plan.scale, 0.05))
    resources.collector = nil
    try Task.checkCancellation()

    report(0.08, "正在载入图片", force: true)
    let total = collector.photos.count + collector.maps.count
    var done = 0
    let capture = capture
    try await withThrowingTaskGroup(of: Loaded.self) { group in
      for photo in collector.photos.values {
        group.addTask { @MainActor in
          .photo(photo.key, await Self.loadPhoto(photo, accountID: request.accountID, capture: capture))
        }
      }
      for map in collector.maps.values {
        group.addTask { @MainActor in .map(map.key, await Self.loadMap(map, baseURL: request.baseURL)) }
      }
      for try await loaded in group {
        try Task.checkCancellation()
        switch loaded {
        case .photo(let key, let image): if let image { resources.photos[key] = image }
        case .map(let key, let map): resources.maps[key] = map
        }
        done += 1
        report(0.08 + 0.62 * Double(done) / Double(max(1, total)), "正在载入图片")
      }
    }
    try Task.checkCancellation()

    report(0.7, "正在绘制", force: true)
    try await Task.sleep(for: .milliseconds(16))
    guard let rendered = Self.render(items, request, plan: plan, resources: resources, rasterScale: plan.scale),
          let image = Self.fit(rendered, width: plan.pixelWidth, height: plan.pixelHeight)
    else { throw APIError(message: "导出失败，请稍后重试") }
    try Task.checkCancellation()

    report(0.9, "正在生成 PNG", force: true)
    let name = BoardImageExportGeometry.fileName(
      tripName: request.snapshot["trip"]["name"].string, boardTitle: request.boardTitle)
    let url = try await Task.detached(priority: .userInitiated) {
      try Self.write(try Self.png(image), name: name)
    }.value
    try Task.checkCancellation()
    report(1, "完成", force: true)
    return BoardImageExportResult(
      url: url, preview: Self.preview(image), pixelWidth: image.width, pixelHeight: image.height)
  }

  private enum Loaded {
    case photo(String, CGImage?)
    case map(String, BoardImageExportResources.Map)
  }

  /// At most about ten updates a second, like the web progress bar.
  private func report(_ value: Double, _ label: String, force: Bool = false) {
    let now = ProcessInfo.processInfo.systemUptime
    if !force && value < 1 && now - shown < 0.1 { return }
    shown = now
    progress = value
    step = label
  }

  static func render(
    _ items: [JSON], _ request: Request, plan: BoardImageExportGeometry.Plan,
    resources: BoardImageExportResources, rasterScale: CGFloat
  ) -> CGImage? {
    let canvas = BoardImageExportCanvas(
      items: items, plan: plan, snapshot: request.snapshot, tripID: request.tripID,
      accountID: request.accountID, baseURL: request.baseURL, galleryIndices: request.galleryIndices,
      background: request.palette.background)
      .environment(\.journeyPalette, request.palette)
      .environment(\.journeyFlat, request.flat)
      .environment(\.colorScheme, request.colorScheme)
      .environment(\.boardImageExportResources, resources)
    let renderer = ImageRenderer(content: canvas)
    renderer.proposedSize = ProposedViewSize(plan.size)
    renderer.scale = rasterScale
    renderer.isOpaque = true
    renderer.colorMode = .nonLinear
    return renderer.cgImage
  }

  private static func loadPhoto(
    _ photo: BoardImageExportCollector.Photo, accountID: String, capture: BoardImageExportCapture
  ) async -> CGImage? {
    if BoardMediaRequest.isGIF(photo.content), let frame = capture.image(for: photo.content) {
      return frame
    }
    guard let url = photo.request.url else { return nil }
    let assets = BoardMediaAssets.shared
    do {
      let data: Data
      do {
        data = try await assets.data(from: url, accountID: accountID)
      } catch let error as URLError where error.code == .fileDoesNotExist {
        guard let fallback = photo.request.fallbackURL else { throw error }
        data = try await assets.data(from: fallback, accountID: accountID)
      }
      let decoder = try BoardMediaDecoder(data: data, maxPixelSize: photo.request.maxPixelSize)
      return try await decoder.frame(0)
    } catch {
      // A picture that cannot be read is left out, as on the web.
      return nil
    }
  }

  private static func loadMap(_ map: BoardImageExportCollector.MapWindow, baseURL: String) async
    -> BoardImageExportResources.Map
  {
    let imagery = BoardWidgetMapImagery()
    await imagery.load(
      view: map.view, width: map.width, height: map.height, style: map.style, baseURL: baseURL,
      enabled: BoardWidgetMapConnectivity.shared.online)
    return BoardImageExportResources.Map(layer: imagery.layer, fallback: imagery.fallback)
  }

  /// The renderer may round a fractional pixel size up; the web rounds to the nearest pixel.
  /// A larger image loses its last background column or row, a smaller one is redrawn.
  nonisolated static func fit(_ image: CGImage, width: Int, height: Int) -> CGImage? {
    if image.width == width && image.height == height { return image }
    if image.width >= width && image.height >= height {
      return image.cropping(to: CGRect(x: 0, y: 0, width: width, height: height))
    }
    guard let space = CGColorSpace(name: CGColorSpace.sRGB),
          let context = CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: space,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
    else { return nil }
    context.interpolationQuality = .high
    context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
    return context.makeImage()
  }

  nonisolated static func png(_ image: CGImage) throws -> Data {
    let data = NSMutableData()
    guard
      let destination = CGImageDestinationCreateWithData(
        data, UTType.png.identifier as CFString, 1, nil)
    else { throw APIError(message: "导出失败，请稍后重试") }
    CGImageDestinationAddImage(destination, image, nil)
    guard CGImageDestinationFinalize(destination) else {
      throw APIError(message: "导出失败，请稍后重试")
    }
    return data as Data
  }

  /// Only the latest export is kept on the device.
  nonisolated static func write(_ data: Data, name: String) throws -> URL {
    let root = FileManager.default.temporaryDirectory.appending(
      path: "BoardExports", directoryHint: .isDirectory)
    try? FileManager.default.removeItem(at: root)
    let folder = root.appending(path: UUID().uuidString, directoryHint: .isDirectory)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let url = folder.appending(path: name)
    try data.write(to: url, options: .atomic)
    return url
  }

  private static func preview(_ image: CGImage) -> UIImage {
    let edge: CGFloat = 1200
    let ratio = min(1, edge / CGFloat(max(image.width, image.height)))
    let size = CGSize(width: max(1, CGFloat(image.width) * ratio), height: max(1, CGFloat(image.height) * ratio))
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    format.opaque = true
    return UIGraphicsImageRenderer(size: size, format: format).image { _ in
      UIImage(cgImage: image).draw(in: CGRect(origin: .zero, size: size))
    }
  }
}

struct BoardImageExportResult: Identifiable {
  let id = UUID()
  let url: URL
  let preview: UIImage
  let pixelWidth: Int
  let pixelHeight: Int
}

/// The objects at board scale, placed in the picture's coordinates. Selection, handles,
/// gallery arrows and GIF controls are left out (board-export.js `SKIP`).
struct BoardImageExportCanvas: View {
  let items: [JSON]
  let plan: BoardImageExportGeometry.Plan
  let snapshot: JSON
  let tripID: String
  let accountID: String
  let baseURL: String
  let galleryIndices: [String: Int]
  let background: Color

  var body: some View {
    let offset = plan.offset
    ZStack(alignment: .topLeading) {
      Rectangle().fill(background)
      ForEach(items) { item in
        let frame = BoardViewport.frame(item)
        BoardObjectView(
          item: item, size: frame.size, zoom: 1, imageZoom: 1, tripID: tripID,
          accountID: accountID, baseURL: baseURL, snapshot: snapshot,
          galleryIndex: .constant(galleryIndices[item.id, default: 0]), playback: .still,
          reduceMotion: true, canPlayGIF: false, playGIF: {}, finishGIF: {}, selected: false,
          toggleTodo: { _ in }, toggleNote: { _ in })
          .position(x: frame.midX + offset.x, y: frame.midY + offset.y)
      }
    }
    .frame(width: plan.size.width, height: plan.size.height, alignment: .topLeading)
    .clipped()
  }
}

extension View {
  /// Progress with 「取消」 while exporting, then the result with share and save.
  func boardImageExportPresentation(_ controller: BoardImageExportController) -> some View {
    modifier(BoardImageExportPresentation(controller: controller))
  }
}

private struct BoardImageExportPresentation: ViewModifier {
  @Environment(\.journeyPalette) private var palette
  @ObservedObject var controller: BoardImageExportController

  func body(content: Content) -> some View {
    content
      .overlay(alignment: .top) {
        if controller.isExporting {
          BoardImageExportProgressView(controller: controller).padding(.top, 8).padding(.horizontal, 16)
        }
      }
      .overlay(alignment: .bottom) {
        if let notice = controller.notice {
          Text(notice)
            .font(.subheadline).foregroundStyle(palette.text)
            .padding(.horizontal, 16).padding(.vertical, 12)
            .background(palette.surface, in: Capsule())
            .overlay { Capsule().strokeBorder(palette.border) }
            .padding(.bottom, 88)
            .allowsHitTesting(false)
            .accessibilityIdentifier("board.export.notice")
        }
      }
      .task(id: controller.notice) {
        guard let notice = controller.notice else { return }
        UIAccessibility.post(notification: .announcement, argument: notice)
        do { try await Task.sleep(for: .seconds(3)) } catch { return }
        controller.notice = nil
      }
      .sheet(item: $controller.result) { result in
        BoardImageExportResultView(controller: controller, result: result)
      }
  }
}

private struct BoardImageExportProgressView: View {
  @Environment(\.journeyPalette) private var palette
  @ObservedObject var controller: BoardImageExportController

  var body: some View {
    let percent = Int((controller.progress * 100).rounded())
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 10) {
        ProgressView().controlSize(.small)
        Text("正在导出图片 · \(percent)%").font(.subheadline.weight(.medium))
          .foregroundStyle(palette.text)
        Spacer(minLength: 8)
        Button("取消") { controller.cancel() }
          .frame(minWidth: 44, minHeight: 44)
          .accessibilityIdentifier("board.export.cancel")
      }
      ProgressView(value: max(0.03, controller.progress))
        .accessibilityLabel("导出进度")
        .accessibilityValue("\(percent)%")
      Text(controller.step).font(.caption).foregroundStyle(palette.muted)
    }
    .padding(.horizontal, 14).padding(.vertical, 10)
    .frame(maxWidth: 360)
    .background(palette.surface, in: RoundedRectangle(cornerRadius: 16))
    .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(palette.border) }
    .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("board.export.progress")
  }
}

private struct BoardImageExportResultView: View {
  @Environment(\.dismiss) private var dismiss
  @ObservedObject var controller: BoardImageExportController
  let result: BoardImageExportResult

  private var saveTitle: String {
    switch controller.saveState {
    case .saving: return "正在存入相册…"
    case .saved: return "已存入相册"
    default: return "存入相册"
    }
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(spacing: 14) {
          Image(uiImage: result.preview)
            .resizable().scaledToFit()
            .frame(maxHeight: 360)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(.secondary.opacity(0.3)) }
            .accessibilityLabel("导出的白板图片")
          VStack(spacing: 4) {
            Text(result.url.lastPathComponent).font(.footnote).multilineTextAlignment(.center)
              .accessibilityIdentifier("board.export.file")
            Text("\(result.pixelWidth) × \(result.pixelHeight) 像素")
              .font(.footnote).foregroundStyle(.secondary)
              .accessibilityIdentifier("board.export.size")
          }
          ShareLink(
            item: result.url,
            preview: SharePreview(result.url.lastPathComponent, image: Image(uiImage: result.preview))
          ) {
            Label("分享图片", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity, minHeight: 44)
          }
          .buttonStyle(.borderedProminent)
          .accessibilityIdentifier("board.export.share")
          Button { controller.saveToPhotos() } label: {
            Label(saveTitle, systemImage: controller.saveState == .saved ? "checkmark" : "photo.on.rectangle")
              .frame(maxWidth: .infinity, minHeight: 44)
          }
          .buttonStyle(.bordered)
          .disabled(controller.saveState == .saving || controller.saveState == .saved)
          .accessibilityIdentifier("board.export.save")
          if case .failed(let message) = controller.saveState {
            Text(message).font(.footnote).foregroundStyle(.red)
              .accessibilityIdentifier("board.export.saveError")
          }
        }
        .padding(20)
      }
      .navigationTitle("已导出为图片")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("完成") { dismiss() }.accessibilityIdentifier("board.export.done")
        }
      }
    }
  }
}
