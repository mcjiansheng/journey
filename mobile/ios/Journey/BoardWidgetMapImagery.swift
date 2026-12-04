import Network
import SwiftUI
import UIKit

@MainActor final class BoardWidgetMapConnectivity: ObservableObject {
  static let shared = BoardWidgetMapConnectivity()
  @Published private(set) var online = true
  private let monitor = NWPathMonitor()

  private init() {
    monitor.pathUpdateHandler = { [weak self] path in
      Task { @MainActor in self?.online = path.status == .satisfied }
    }
    monitor.start(queue: DispatchQueue(label: "Journey.WidgetMapConnectivity"))
  }
}

@MainActor final class BoardWidgetMapImagery: ObservableObject {
  struct Tile: Identifiable {
    let id: String
    let frame: CGRect
    let image: UIImage
  }
  enum ImageLayer {
    case sketch
    case image(UIImage)
    case tiles([Tile])
  }
  @Published private(set) var layer: ImageLayer = .sketch
  @Published private(set) var fallback = false

  func load(
    view: JSON, width: Double, height: Double, style: String, baseURL: String, enabled: Bool,
    session: URLSession = .shared
  ) async {
    layer = .sketch
    fallback = false
    guard enabled, !view.isNull, style != "sketch" else { return }
    let satellite = style == "satellite"
    if !satellite, let base = URL(string: baseURL) {
      do {
        let (config, answer) = try await session.data(
          from: base.appendingPathComponent("api/config"))
        if (answer as? HTTPURLResponse)?.statusCode == 200,
          try JSONDecoder().decode(JSON.self, from: config)["staticMap"].bool,
          let url = Self.staticURL(view, width: width, height: height, baseURL: baseURL)
        {
          let image = try await Self.download(url, session: session)
          try Task.checkCancellation()
          layer = .image(image)
          return
        }
      } catch is CancellationError { return } catch { if Task.isCancelled { return } }
    }
    do {
      let tiles = BoardWidgetGeometry.geoTiles(view, width: width, height: height)
      let images = try await withThrowingTaskGroup(of: Tile.self) { group in
        for tile in tiles {
          group.addTask {
            let url = satellite ? Self.satelliteURL(tile) : Self.tileURL(tile)
            let image = try await Self.download(url, session: session)
            return Tile(
              id: "\(tile["z"].number)/\(tile["x"].number)/\(tile["y"].number)",
              frame: CGRect(
                x: tile["left"].number, y: tile["top"].number, width: tile["size"].number,
                height: tile["size"].number), image: image)
          }
        }
        var result: [Tile] = []
        for try await tile in group { result.append(tile) }
        return result
      }
      try Task.checkCancellation()
      layer = .tiles(images)
      if satellite {
        // Labels are an optional satellite overlay. Their failure keeps the imagery.
        let labels = await withTaskGroup(of: Tile?.self) { group in
          for tile in tiles {
            group.addTask {
              guard
                let image = try? await Self.download(
                  Self.satelliteURL(tile, labels: true), session: session)
              else { return nil }
              return Tile(
                id: "labels/\(tile["x"].number)/\(tile["y"].number)",
                frame: CGRect(
                  x: tile["left"].number, y: tile["top"].number, width: tile["size"].number,
                  height: tile["size"].number), image: image)
            }
          }
          var result: [Tile] = []
          for await tile in group { if let tile { result.append(tile) } }
          return result
        }
        try Task.checkCancellation()
        layer = .tiles(images + labels)
      }
    } catch {
      if !Task.isCancelled {
        layer = .sketch
        fallback = true
      }
    }
  }

  nonisolated static func staticURL(_ view: JSON, width: Double, height: Double, baseURL: String)
    -> URL?
  {
    guard let base = URL(string: baseURL),
      var url = URLComponents(
        url: base.appendingPathComponent("_AMapService/v3/staticmap"),
        resolvingAgainstBaseURL: false)
    else { return nil }
    url.queryItems = [
      URLQueryItem(
        name: "location",
        value: BoardWidgetGeometry.fixed(view["lng"].number, digits: 6) + ","
          + BoardWidgetGeometry.fixed(view["lat"].number, digits: 6)),
      URLQueryItem(name: "zoom", value: BoardWidgetGeometry.fixed(view["zoom"].number)),
      URLQueryItem(
        name: "size",
        value: BoardWidgetGeometry.fixed(width) + "*" + BoardWidgetGeometry.fixed(height)),
      URLQueryItem(name: "scale", value: "2"),
    ]
    return url.url
  }

  nonisolated static func tileURL(_ tile: JSON) -> URL {
    let x = Int(tile["x"].number)
    let y = Int(tile["y"].number)
    let z = Int(tile["z"].number)
    let host = 1 + (x + y) % 4
    return URL(
      string:
        "https://webrd0\(host).is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=\(x)&y=\(y)&z=\(z)"
    )!
  }

  nonisolated static func satelliteURL(_ tile: JSON, labels: Bool = false) -> URL {
    let x = Int(tile["x"].number)
    let y = Int(tile["y"].number)
    let z = Int(tile["z"].number)
    let host = 1 + (x + y) % 4
    return URL(
      string:
        "https://webst0\(host).is.autonavi.com/appmaptile?style=\(labels ? 8:6)&x=\(x)&y=\(y)&z=\(z)"
    )!
  }

  nonisolated private static func download(_ url: URL, session: URLSession) async throws -> UIImage
  {
    var request = URLRequest(url: url)
    request.timeoutInterval = 15
    let (data, response) = try await session.data(for: request)
    guard (response as? HTTPURLResponse)?.statusCode == 200, let image = UIImage(data: data) else {
      throw URLError(.cannotDecodeContentData)
    }
    return image
  }
}
