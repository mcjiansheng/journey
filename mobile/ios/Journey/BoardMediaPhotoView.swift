import SwiftUI

/// The image window, independent of its surrounding card or gallery frame.
struct BoardMediaPhotoView: View {
  @Environment(\.journeyPalette) private var palette
  @Environment(\.displayScale) private var displayScale
  @Environment(\.boardImageExportResources) private var exportResources
  @Environment(\.boardImageExportCapture) private var capture
  @State private var model = BoardMediaImageModel()
  @State private var attempt = 0
  var content: JSON
  var size: CGSize
  var imageZoom: CGFloat
  var tripID: String
  var accountID: String
  var baseURL: String
  var playback: BoardGIFPlayback
  var reduceMotion: Bool
  var canPlayGIF: Bool
  var playGIF: () -> Void
  var finishGIF: () -> Void
  var contain = false
  var cropped = false

  private var imageBox: CGRect {
    let width = content["width"].number > 0 ? content["width"].number : size.width
    let height = content["height"].number > 0 ? content["height"].number : size.height
    let scale = contain ? min(size.width / width, size.height / height)
      : max(size.width / width, size.height / height)
    let crop = content["crop"]
    let cropZoom = cropped && crop["zoom"].number > 0 ? crop["zoom"].number : 1
    let w = width * scale * cropZoom
    let h = height * scale * cropZoom
    return CGRect(
      x: (size.width - w) / 2 - (cropped ? crop["x"].number * (w - size.width) / 2 : 0),
      y: (size.height - h) / 2 - (cropped ? crop["y"].number * (h - size.height) / 2 : 0),
      width: w, height: h)
  }
  private var request: BoardMediaRequest {
    BoardMediaRequest(
      content: content, tripID: tripID, baseURL: baseURL,
      pixelEdge: max(imageBox.width, imageBox.height) * imageZoom * displayScale,
      playback: playback,
      attempt: attempt)
  }
  private var showsGIFControls: Bool {
    BoardMediaRequest.isGIF(content) && playback != .once && !model.isPlaying
      && (model.image != nil || !model.failed)
  }

  var body: some View {
    if let exportResources {
      exportBody(exportResources)
    } else {
      liveBody
    }
  }

  /// Export renders draw the picture loaded for the export; one that could not be read is
  /// left out, as board-export.js does.
  private func exportBody(_ resources: BoardImageExportResources) -> some View {
    let request = BoardMediaRequest(
      content: content, tripID: tripID, baseURL: baseURL,
      pixelEdge: max(imageBox.width, imageBox.height) * resources.scale,
      playback: BoardMediaRequest.isGIF(content) ? .automatic : .still, attempt: 0)
    resources.collector?.photo(request, content: content)
    let image = resources.photos[BoardImageExportResources.photoKey(request)]
    return ZStack(alignment: .topLeading) {
      if let image {
        Image(decorative: image, scale: 1)
          .resizable()
          .frame(width: imageBox.width, height: imageBox.height)
          .position(x: imageBox.midX, y: imageBox.midY)
      }
    }
    .frame(width: size.width, height: size.height)
    .clipped()
  }

  private var liveBody: some View {
    ZStack(alignment: .topLeading) {
      if let image = model.image {
        Image(decorative: image, scale: 1)
          .resizable()
          .frame(width: imageBox.width, height: imageBox.height)
          .position(x: imageBox.midX, y: imageBox.midY)
      } else if model.failed {
        VStack(spacing: 8) {
          Text("图片未能载入").font(.system(size: 13))
          Button("重试") { attempt += 1 }.font(.system(size: 13, weight: .semibold))
        }.foregroundStyle(palette.muted).frame(width: size.width, height: size.height)
      } else {
        palette.text.opacity(0.06)
      }
    }
    .frame(width: size.width, height: size.height)
    .clipped()
    .overlay(alignment: .topLeading) {
      if showsGIFControls {
        Text("GIF").font(.system(size: 10, weight: .bold)).foregroundStyle(.white)
          .padding(.horizontal, 6).padding(.vertical, 2)
          .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
          .padding(6).accessibilityHidden(true)
      }
    }
    .overlay {
      if showsGIFControls && reduceMotion && canPlayGIF && model.displayedPlayback == .still {
        Button(action: playGIF) {
          Image(systemName: "play.fill").font(.system(size: 16))
            .foregroundStyle(.white).frame(width: 36, height: 36)
            .background(.black.opacity(0.6), in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("播放动图")
        .accessibilityIdentifier("board.gif.play." + BoardMediaRequest.assetKey(content))
          .boardInputExcluded()
      }
    }
    .task(id: request) {
      await model.load(request, accountID: accountID)
      if playback == .once && !Task.isCancelled { finishGIF() }
    }
    .onChange(of: model.image.map(ObjectIdentifier.init)) {
      capture?.record(model.image, content: content)
    }
    .accessibilityElement(children: .contain)
    .accessibilityLabel(content["caption"].string.isEmpty ? "图片" : content["caption"].string)
    .accessibilityIdentifier(model.image == nil ? "" : "board.asset.ready." + BoardMediaRequest.assetKey(content))
  }
}
