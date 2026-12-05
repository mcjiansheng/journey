import SwiftUI

struct BoardGalleryEditor: View {
  @Environment(\.dismiss) private var dismiss
  @Environment(\.journeyPalette) private var palette
  @GestureState private var gesture = CropGesture()
  @State private var index: Int
  let item: JSON
  let tripID: String
  let accountID: String
  let baseURL: String
  let onChange: (JSON) -> Void
  let onAdd: () -> Void

  private struct CropGesture {
    var translation: CGSize = .zero
    var magnification: CGFloat = 1
  }

  init(item: JSON, tripID: String, accountID: String, baseURL: String, initialIndex: Int,
       onChange: @escaping (JSON) -> Void, onAdd: @escaping () -> Void) {
    self.item = item
    self.tripID = tripID
    self.accountID = accountID
    self.baseURL = baseURL
    self.onChange = onChange
    self.onAdd = onAdd
    _index = State(initialValue: initialIndex)
  }

  private var images: [JSON] { item["content"]["images"].array }
  private var currentIndex: Int { images.isEmpty ? 0 : ((index % images.count) + images.count) % images.count }
  private var current: JSON { images.isEmpty ? .null : images[currentIndex] }
  private var crop: JSON { current["crop"].isNull ? BoardGalleryCrop.centered : current["crop"] }
  private var window: CGSize {
    let padding = BoardDisplay.galleryPadding(item["style"]["frameStyle"].string)
    return CGSize(width: max(1, item["frame"]["w"].number - padding.leading - padding.trailing),
                  height: max(1, item["frame"]["h"].number - padding.top - padding.bottom))
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(spacing: 20) {
          if current.isNull {
            Button("添加图片", systemImage: "photo.badge.plus", action: onAdd)
              .frame(maxWidth: .infinity, minHeight: 180)
              .accessibilityIdentifier("board.gallery.add")
          } else {
            preview
            navigationControls
            cropControls
            HStack {
              Button("重置") { commit(BoardGalleryCrop.centered) }
                .accessibilityIdentifier("board.gallery.reset")
              Spacer()
              Button("移除这张", role: .destructive, action: removeCurrent)
                .accessibilityIdentifier("board.gallery.remove")
            }
          }
          if !current.isNull {
            Button("添加图片", systemImage: "photo.badge.plus", action: onAdd)
              .disabled(images.count >= 30)
              .accessibilityIdentifier("board.gallery.add")
          }
        }.padding(20)
      }
      .background(palette.background)
      .navigationTitle("调整显示")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("完成") { dismiss() }.accessibilityIdentifier("board.gallery.done")
        }
      }
    }
    .presentationDetents([.large])
    .onChange(of: images.count) { _, count in if index >= count { index = max(0, count - 1) } }
  }

  private var preview: some View {
    GeometryReader { proxy in
      let scale = min(proxy.size.width / window.width, proxy.size.height / window.height)
      let size = CGSize(width: window.width * scale, height: window.height * scale)
      BoardMediaPhotoView(
        content: previewPhoto(window: size), size: size, imageZoom: 1, tripID: tripID, accountID: accountID, baseURL: baseURL,
        playback: .still, reduceMotion: true, canPlayGIF: false, playGIF: {}, finishGIF: {}, cropped: true)
        .id(BoardMediaRequest.assetKey(current))
        .contentShape(Rectangle())
        .gesture(cropGesture(window: size))
        .frame(width: proxy.size.width, height: proxy.size.height)
        .accessibilityLabel("图库，第 \(currentIndex + 1) 张，共 \(images.count) 张")
        .accessibilityIdentifier("board.gallery.preview")
    }
    .frame(height: min(340, max(180, 300 * window.height / window.width)))
    .background(palette.elevated, in: RoundedRectangle(cornerRadius: 12))
    .clipShape(RoundedRectangle(cornerRadius: 12))
  }

  private func previewPhoto(window: CGSize) -> JSON {
    var photo = current
    photo["crop"] = BoardGalleryCrop.moving(current, window: window,
      translation: gesture.translation, magnification: gesture.magnification)
    return photo
  }

  private var navigationControls: some View {
    HStack {
      Button("上一张", systemImage: "chevron.left") { index = (currentIndex - 1 + images.count) % images.count }
        .labelStyle(.iconOnly).frame(width: 44, height: 44)
        .accessibilityIdentifier("board.gallery.previous")
      Spacer()
      Text("第 \(currentIndex + 1) 张，共 \(images.count) 张").monospacedDigit()
        .accessibilityIdentifier("board.gallery.position")
      Spacer()
      Button("下一张", systemImage: "chevron.right") { index = (currentIndex + 1) % images.count }
        .labelStyle(.iconOnly).frame(width: 44, height: 44)
        .accessibilityIdentifier("board.gallery.next")
    }.disabled(images.count < 2)
  }

  private var cropControls: some View {
    VStack(spacing: 12) {
      HStack {
        cropButton("缩小", symbol: "minus.magnifyingglass", id: "zoomOut", disabled: crop["zoom"].number <= 1) {
          change("zoom", value: crop["zoom"].number / 1.2)
        }
        Text("\(Int((crop["zoom"].number * 100).rounded()))%").monospacedDigit()
          .frame(minWidth: 70).accessibilityIdentifier("board.gallery.zoom")
        cropButton("放大", symbol: "plus.magnifyingglass", id: "zoomIn", disabled: crop["zoom"].number >= 4) {
          change("zoom", value: crop["zoom"].number * 1.2)
        }
      }
      HStack {
        cropButton("向左移动图片", symbol: "arrow.left", id: "left") { change("x", value: crop["x"].number + 0.1) }
        cropButton("向右移动图片", symbol: "arrow.right", id: "right") { change("x", value: crop["x"].number - 0.1) }
        cropButton("向上移动图片", symbol: "arrow.up", id: "up") { change("y", value: crop["y"].number + 0.1) }
        cropButton("向下移动图片", symbol: "arrow.down", id: "down") { change("y", value: crop["y"].number - 0.1) }
      }
    }
  }

  private func cropButton(_ title: String, symbol: String, id: String, disabled: Bool = false,
                          action: @escaping () -> Void) -> some View {
    Button(title, systemImage: symbol, action: action)
      .labelStyle(.iconOnly).frame(width: 44, height: 44).disabled(disabled)
      .accessibilityIdentifier("board.gallery." + id)
  }

  private func cropGesture(window: CGSize) -> some Gesture {
    DragGesture(minimumDistance: 1)
      .simultaneously(with: MagnificationGesture())
      .updating($gesture) { value, state, _ in
        state.translation = value.first?.translation ?? .zero
        state.magnification = value.second ?? 1
      }
      .onEnded { value in
        commit(BoardGalleryCrop.moving(current, window: window,
          translation: value.first?.translation ?? .zero, magnification: value.second ?? 1))
      }
  }

  private func change(_ key: String, value: Double) {
    var next = crop
    next[key] = .number(value)
    commit(next)
  }

  private func commit(_ crop: JSON) {
    onChange(BoardGalleryCrop.replacingCrop(item["content"], at: currentIndex, with: crop))
  }

  private func removeCurrent() {
    var content = item["content"]
    var remaining = images
    remaining.remove(at: currentIndex)
    content["images"] = .array(remaining)
    onChange(content)
    index = max(0, min(currentIndex, remaining.count - 1))
  }
}
