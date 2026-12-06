import PhotosUI
import SwiftUI

@MainActor enum BoardAccountStickers {
  static func list(in journey: JourneyStore) -> [JSON] {
    journey.user["preferences"]["stickers"].array
  }

  static func refresh(journey: JourneyStore) async throws {
    let response = try await journey.api("/api/session")
    journey.user["preferences"]["stickers"] = response["user"]["preferences"]["stickers"]
  }

  static func upload(_ data: Data, journey: JourneyStore) async throws -> JSON {
    let accountID = journey.user.id
    let prepared = try await BoardMediaUpload.prepareInBackground(data, keepAlpha: true)
    guard journey.user.id == accountID else {
      throw APIError(message: "账号已切换，请重新选择表情", code: "SESSION_CHANGED")
    }
    let id = UUID().uuidString.lowercased()
    let response = try await journey.raw(
      "/api/me/stickers/\(id)?w=\(prepared.width)&h=\(prepared.height)", method: "PUT",
      body: prepared.full, contentType: prepared.mime)
    let sticker = try JSONDecoder().decode(JSON.self, from: response)
    remember(sticker, journey: journey)
    return sticker
  }

  static func remove(_ sticker: JSON, journey: JourneyStore) async throws {
    _ = try await journey.raw("/api/me/stickers/" + sticker.id, method: "DELETE")
    journey.user["preferences"]["stickers"] = .array(list(in: journey).filter { $0.id != sticker.id })
  }

  static func saveFromBoard(item: JSON, tripID: String, journey: JourneyStore) async throws -> String {
    let content = item["content"]
    let width = content["width"].number > 0 ? Int(content["width"].number) : 200
    let height = content["height"].number > 0 ? Int(content["height"].number) : 200
    let sticker = try await journey.api(
      "/api/trips/\(tripID)/assets/\(content["assetId"].string)/to-stickers?w=\(width)&h=\(height)",
      method: "POST")
    if sticker["duplicate"].bool { return "已经在我的表情里了" }
    remember(sticker, journey: journey)
    return "已收藏到我的表情，所有旅程都能用"
  }

  private static func remember(_ sticker: JSON, journey: JourneyStore) {
    var fields = sticker.dictionary
    fields.removeValue(forKey: "duplicate")
    let entry = JSON.object(fields)
    journey.user["preferences"]["stickers"] = .array(
      [entry] + list(in: journey).filter { $0.id != entry.id })
  }
}

struct BoardAccountStickerSection: View {
  @EnvironmentObject private var journey: JourneyStore
  @State private var managing = false
  @State private var selectedPhotos: [PhotosPickerItem] = []
  @State private var busy = false
  @State private var message: String?
  let onChoose: (JSON) -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack {
        Text("我的表情").font(.headline)
        Text(BoardAccountStickers.list(in: journey).count, format: .number)
          .font(.subheadline).foregroundStyle(.secondary)
        Spacer()
        if !BoardAccountStickers.list(in: journey).isEmpty {
          Button(managing ? "完成" : "管理") { managing.toggle() }
            .accessibilityIdentifier("board.stickers.manage")
            .disabled(busy)
        }
      }
      LazyVGrid(columns: [GridItem(.adaptive(minimum: 72))], spacing: 12) {
        PhotosPicker(
          selection: $selectedPhotos, maxSelectionCount: 0, matching: .images,
          preferredItemEncoding: .current
        ) {
          Group {
            if busy { ProgressView() } else { Image(systemName: "plus") }
          }
          .frame(maxWidth: .infinity, minHeight: 72)
          .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
        }
        .accessibilityLabel("上传自己的表情")
        .accessibilityIdentifier("board.stickers.upload")
        .disabled(busy)

        ForEach(BoardAccountStickers.list(in: journey)) { sticker in
          Button {
            if managing { remove(sticker) } else { onChoose(sticker) }
          } label: {
            BoardAccountStickerThumbnail(sticker: sticker)
              .frame(maxWidth: .infinity, minHeight: 72, maxHeight: 72)
              .overlay(alignment: .topTrailing) {
                if managing {
                  Image(systemName: "xmark.circle.fill")
                    .symbolRenderingMode(.palette).foregroundStyle(.white, .red)
                    .accessibilityHidden(true)
                }
              }
          }
          .buttonStyle(.plain)
          .accessibilityLabel(managing ? "删除这个表情" : sticker["animated"].bool ? "添加我的动图表情" : "添加我的表情")
          .accessibilityIdentifier((managing ? "board.stickers.remove." : "board.stickers.add.") + sticker.id)
          .disabled(busy)
          .contextMenu {
            Button("加到白板", systemImage: "plus") { onChoose(sticker) }
            Button("取消收藏", systemImage: "trash", role: .destructive) { remove(sticker) }
          }
        }
      }
      if let message {
        Text(message).font(.footnote).foregroundStyle(.secondary)
          .accessibilityIdentifier("board.stickers.message")
          .accessibilityAddTraits(.updatesFrequently)
      }
    }
    .padding(.horizontal)
    .task(id: journey.user.id) {
      busy = true
      defer { busy = false }
      do { try await BoardAccountStickers.refresh(journey: journey) }
      catch { if !Task.isCancelled { message = error.localizedDescription } }
    }
    .onChange(of: selectedPhotos) { _, photos in
      guard !photos.isEmpty else { return }
      busy = true
      selectedPhotos = []
      Task { await upload(photos) }
    }
  }

  private func upload(_ photos: [PhotosPickerItem]) async {
    defer { busy = false }
    message = nil
    let accountID = journey.user.id
    for photo in photos {
      do {
        guard let data = try await photo.loadTransferable(type: Data.self) else {
          throw APIError(message: "这张图片无法读取，换一张试试")
        }
        guard journey.user.id == accountID else {
          throw APIError(message: "账号已切换，请重新选择表情", code: "SESSION_CHANGED")
        }
        let sticker = try await BoardAccountStickers.upload(data, journey: journey)
        message = sticker["duplicate"].bool ? "已经在我的表情里了" : "已上传到我的表情"
      } catch {
        message = error.localizedDescription
        if journey.user.id != accountID { break }
      }
    }
  }

  private func remove(_ sticker: JSON) {
    busy = true
    Task {
      defer { busy = false }
      do {
        try await BoardAccountStickers.remove(sticker, journey: journey)
        message = nil
      } catch { message = error.localizedDescription }
    }
  }
}

private struct BoardAccountStickerThumbnail: View {
  @EnvironmentObject private var journey: JourneyStore
  @State private var image: CGImage?
  @State private var failed = false
  let sticker: JSON

  private struct Request: Equatable {
    let accountID: String
    let baseURL: String
    let stickerID: String
  }

  var body: some View {
    Group {
      if let image {
        Image(decorative: image, scale: 1).resizable().scaledToFit()
      } else if failed {
        Image(systemName: "photo.badge.exclamationmark").foregroundStyle(.secondary)
      } else {
        ProgressView()
      }
    }
    .accessibilityHidden(true)
    .task(id: Request(accountID: journey.user.id, baseURL: journey.baseURL, stickerID: sticker.id)) {
      image = nil
      failed = false
      do {
        let data = try await journey.raw("/api/me/stickers/" + sticker.id)
        let decoder = try BoardMediaDecoder(data: data, maxPixelSize: 240)
        let firstFrame = try await decoder.frame(0)
        try Task.checkCancellation()
        image = firstFrame
      } catch {
        if !Task.isCancelled { failed = true }
      }
    }
  }
}
