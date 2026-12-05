import Foundation
import ImageIO
import Observation

@MainActor @Observable final class BoardMediaImageModel {
  private(set) var image: CGImage?
  private(set) var failed = false
  private(set) var isPlaying = false
  private(set) var displayedPlayback: BoardGIFPlayback?
  private var animation: AnimationPosition?

  private struct AnimationPosition {
    let url: URL
    let playback: BoardGIFPlayback
    var frame = 0
    var loops = 0
  }

  func load(_ request: BoardMediaRequest, accountID: String) async {
    let assets = BoardMediaAssets.shared
    await load(request) { url in try await assets.data(from: url, accountID: accountID) }
  }

  func load(
    _ request: BoardMediaRequest,
    sleep: (Duration) async throws -> Void = { try await Task.sleep(for: $0) },
    download: (URL) async throws -> Data
  ) async {
    guard !Task.isCancelled else { return }
    failed = false
    isPlaying = false
    defer { if !Task.isCancelled { isPlaying = false } }
    do {
      guard let url = request.url else { throw URLError(.badURL) }
      if request.playback == .still {
        animation = nil
      } else if animation?.url != url || animation?.playback != request.playback {
        animation = AnimationPosition(url: url, playback: request.playback)
      }
      let data: Data
      do {
        data = try await download(url)
      } catch let error as URLError where error.code == .fileDoesNotExist {
        guard let fallback = request.fallbackURL else { throw error }
        data = try await download(fallback)
      }
      try Task.checkCancellation()
      let decoder = try BoardMediaDecoder(data: data, maxPixelSize: request.maxPixelSize)
      let current = try await decoder.frame(animation?.frame ?? 0)
      try Task.checkCancellation()
      image = current
      displayedPlayback = request.playback
      guard var position = animation, decoder.frameCount > 1 else { return }
      let loopLimit = request.playback == .once ? 1 : decoder.loopCount
      guard loopLimit == 0 || position.loops < loopLimit else { return }
      isPlaying = true
      while true {
        let delay = await decoder.delay(position.frame)
        try await sleep(.seconds(delay))
        position.frame += 1
        if position.frame == decoder.frameCount {
          position.loops += 1
          if position.loops == loopLimit {
            // Leave the final frame in place after a finite animation.
            position.frame -= 1
            animation = position
            return
          }
          position.frame = 0
        }
        let next = try await decoder.frame(position.frame)
        try Task.checkCancellation()
        animation = position
        image = next
      }
    } catch is CancellationError {
      // A replacement request owns the view state. Keep its previous frame until it loads.
    } catch {
      if !Task.isCancelled { failed = true }
    }
  }
}
