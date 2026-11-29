import Combine
import Foundation
import ImageIO

@MainActor final class BoardMediaImageModel: ObservableObject {
  @Published private(set) var image: CGImage?
  @Published private(set) var failed = false

  func load(_ request: BoardMediaRequest) async {
    image = nil
    failed = false
    do {
      guard let url = request.url else { throw URLError(.badURL) }
      let data: Data
      do {
        data = try await download(url)
      } catch let error as URLError where error.code == .fileDoesNotExist {
        guard let fallback = request.fallbackURL else { throw error }
        data = try await download(fallback)
      }
      try Task.checkCancellation()
      let decoder = try BoardMediaDecoder(data: data, maxPixelSize: request.maxPixelSize)
      let first = try await decoder.frame(0)
      try Task.checkCancellation()
      image = first
      guard request.animate, decoder.frameCount > 1 else { return }
      var index = 0
      var loops = 0
      while !Task.isCancelled {
        let delay = await decoder.delay(index)
        try await Task.sleep(for: .seconds(delay))
        index += 1
        if index == decoder.frameCount {
          loops += 1
          if decoder.loopCount > 0 && loops >= decoder.loopCount { return }
          index = 0
        }
        let next = try await decoder.frame(index)
        try Task.checkCancellation()
        image = next
      }
    } catch is CancellationError {
      // The view disappeared, changed its asset, or paused playback.
    } catch {
      if !Task.isCancelled { failed = true }
    }
  }

  private func download(_ url: URL) async throws -> Data {
    let (data, response) = try await URLSession.shared.data(from: url)
    guard let response = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
    if response.statusCode == 404 { throw URLError(.fileDoesNotExist) }
    guard (200..<300).contains(response.statusCode) else { throw URLError(.badServerResponse) }
    return data
  }
}
